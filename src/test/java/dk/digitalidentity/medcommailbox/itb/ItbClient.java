package dk.digitalidentity.medcommailbox.itb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal client for MedCom's ITB automation API.
 * <p>
 * A test session runs in two halves. {@code /api/rest/tests/start} creates the session, and its
 * log output — retrieved via {@code /api/rest/tests/status} — names the endpoints the session is
 * waiting on: a GET that hands out the test's input data, and a POST where the system under test
 * supplies its answer. Both are per-session, so they cannot be hardcoded.
 */
final class ItbClient {

	/** Matches e.g. {@code Waiting to receive GET at [https://…/instructions/<session>] for step […]}. */
	private static final Pattern WAITING_ENDPOINT =
			Pattern.compile("Waiting to receive (GET|POST) at \\[([^]]+)]");

	/** An {@code <error>} or {@code <warning>} element's description in a GITB TRL report. */
	private static final Pattern REPORT_PROBLEM = Pattern.compile(
			"<(error|warning)\\b[^>]*>\\s*<description>(.*?)</description>", Pattern.DOTALL);

	private final ObjectMapper objectMapper = new ObjectMapper();
	private final HttpClient httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(20))
			.build();

	private final String baseUrl;
	private final String apiKey;

	ItbClient(String baseUrl, String apiKey) {
		this.baseUrl = baseUrl;
		this.apiKey = apiKey;
	}

	record Session(String testSuite, String testCase, String sessionId) {}

	/**
	 * @param report the GITB Test Reporting Language document, or {@code null} while the session is
	 *        still running. The session log only says a step failed; this is where the individual
	 *        assertions and profile-validation errors are.
	 */
	record SessionStatus(String result, List<String> logs, String report) {

		boolean isFinished() {
			return !"UNDEFINED".equals(result);
		}

		/** The {@code <description>} of every error and warning the report contains, in order. */
		List<String> reportedProblems() {
			if (report == null) {
				return List.of();
			}
			List<String> problems = new ArrayList<>();
			Matcher matcher = REPORT_PROBLEM.matcher(report);
			while (matcher.find()) {
				problems.add(matcher.group(1).toUpperCase() + ": " + matcher.group(2).replaceAll("\\s+", " ").trim());
			}
			return problems;
		}

		/** The endpoint the session is waiting to receive the given method on, if announced yet. */
		Optional<String> waitingEndpoint(String method) {
			List<String> endpoints = waitingEndpoints(method);
			return endpoints.isEmpty() ? Optional.empty() : Optional.of(endpoints.getFirst());
		}

		/**
		 * Every endpoint announced for the given method, oldest first.
		 * <p>
		 * A test case that has the system act more than once announces a further pair each time the
		 * previous answer is in, and the log keeps them all — so the count is what says which exchange
		 * the session is on.
		 */
		List<String> waitingEndpoints(String method) {
			List<String> endpoints = new ArrayList<>();
			for (String line : logs) {
				Matcher matcher = WAITING_ENDPOINT.matcher(line);
				if (matcher.find() && matcher.group(1).equals(method)) {
					endpoints.add(matcher.group(2));
				}
			}
			return endpoints;
		}
	}

	/**
	 * Starts a test session.
	 * <p>
	 * The request body's {@code system} field is deliberately omitted: ITB resolves the system
	 * from the organisation API key, and supplying our key there is rejected outright.
	 */
	Session startSession(String testCase) {
		String body = """
				{
				  "testCase": ["%s"],
				  "inputMapping": [{"input": {"name": "isAPITestExecution", "value": "true"}}]
				}""".formatted(testCase);

		JsonNode response = postJson(baseUrl + "/api/rest/tests/start", body);
		JsonNode created = response.path("createdSessions");
		if (!created.isArray() || created.isEmpty()) {
			throw new IllegalStateException("ITB did not create a session for " + testCase + ": " + response);
		}
		JsonNode session = created.get(0);
		return new Session(
				session.path("testSuite").asText(),
				session.path("testCase").asText(),
				session.path("session").asText());
	}

	/**
	 * Reads a session's status and log output.
	 * <p>
	 * Returns empty while ITB has not registered the session yet — {@code /tests/start} returns
	 * the id before {@code /tests/status} will report on it, so a caller polling immediately gets
	 * an empty {@code sessions} array rather than an error.
	 */
	Optional<SessionStatus> status(String sessionId) {
		String body = """
				{"session": ["%s"], "withLogs": true, "withReports": true}""".formatted(sessionId);

		JsonNode sessions = postJson(baseUrl + "/api/rest/tests/status", body).path("sessions");
		if (!sessions.isArray() || sessions.isEmpty()) {
			return Optional.empty();
		}
		JsonNode session = sessions.get(0);
		List<String> logs = new ArrayList<>();
		session.path("logs").forEach(line -> logs.add(line.asText()));
		String report = session.hasNonNull("report") ? session.get("report").asText() : null;
		return Optional.of(new SessionStatus(session.path("result").asText(), logs, report));
	}

	/**
	 * Fetches the session's test data from the announced GET endpoint.
	 * <p>
	 * The response is a JSON object of numbered instructions. Each carries a {@code description}
	 * and either inline {@code contents} or {@code base64Contents}; the message to act on comes
	 * base64-encoded.
	 */
	List<Instruction> fetchInstructions(String url) {
		HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url)).GET());
		requireSuccess(response, "fetching instructions");

		JsonNode root = readJson(response.body());
		List<Instruction> instructions = new ArrayList<>();
		root.fields().forEachRemaining(entry -> {
			JsonNode value = entry.getValue();
			String contents = value.hasNonNull("base64Contents")
					? new String(Base64.getDecoder().decode(value.get("base64Contents").asText()), StandardCharsets.UTF_8)
					: value.path("contents").asText();
			instructions.add(new Instruction(entry.getKey(), value.path("description").asText(), contents));
		});
		return instructions;
	}

	record Instruction(String name, String description, String contents) {}

	/** Supplies the system under test's answer at the announced POST endpoint. */
	void submitInput(String url, String xml) {
		HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url))
				.header("Content-Type", "application/xml")
				.POST(HttpRequest.BodyPublishers.ofString(xml, StandardCharsets.UTF_8)));
		requireSuccess(response, "submitting input");
	}

	// ── Plumbing ────────────────────────────────────────────────────────────

	private JsonNode postJson(String url, String body) {
		HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url))
				.header("ITB-API-KEY", apiKey)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)));
		requireSuccess(response, "calling " + url);
		return readJson(response.body());
	}

	private HttpResponse<String> send(HttpRequest.Builder request) {
		try {
			return httpClient.send(request.timeout(Duration.ofSeconds(60)).build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (IOException e) {
			throw new IllegalStateException("ITB request failed", e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while calling ITB", e);
		}
	}

	private JsonNode readJson(String body) {
		try {
			return objectMapper.readTree(body);
		}
		catch (IOException e) {
			throw new IllegalStateException("ITB returned a non-JSON response: " + abbreviate(body), e);
		}
	}

	private static void requireSuccess(HttpResponse<String> response, String what) {
		if (response.statusCode() / 100 != 2) {
			throw new IllegalStateException(
					"ITB returned HTTP " + response.statusCode() + " while " + what + ": " + abbreviate(response.body()));
		}
	}

	private static String abbreviate(String body) {
		if (body == null) {
			return "(empty)";
		}
		return body.length() <= 500 ? body : body.substring(0, 500) + "… (" + body.length() + " chars)";
	}

}
