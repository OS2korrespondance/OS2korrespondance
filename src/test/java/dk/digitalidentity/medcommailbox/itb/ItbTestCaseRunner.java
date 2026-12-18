package dk.digitalidentity.medcommailbox.itb;

import dk.digitalidentity.medcommailbox.mapper.AbstractFhirMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs one ITB test case end to end.
 * <p>
 * Every test case in the suites we have been assigned works the same way: the session announces a
 * GET where the test's data can be fetched and a POST where the system under test supplies its
 * answer, both per-session and therefore only discoverable from the log output. What differs is only
 * what the answer is, which is why that is the caller's callback.
 */
final class ItbTestCaseRunner {

	private static final Logger log = LoggerFactory.getLogger(ItbTestCaseRunner.class);

	/** How long to wait for ITB to announce its endpoints, and later to reach a verdict. */
	private static final Duration TIMEOUT = Duration.ofMinutes(2);
	private static final Duration POLL_INTERVAL = Duration.ofSeconds(3);

	private final ItbClient itb;

	ItbTestCaseRunner(ItbClient itb) {
		this.itb = itb;
	}

	/**
	 * @param answer given whatever ITB handed out — often nothing at all — returns the XML to submit.
	 *        Assertions about the answer belong here, so that a wrong answer reads as such rather
	 *        than as a profile failure at the test bed.
	 */
	void run(String testCase, Function<Instructions, String> answer) {
		run(testCase, List.of(answer));
	}

	/**
	 * Runs a test case that has the system act more than once.
	 * <p>
	 * Most test cases are one exchange: fetch, answer, done. A few are not — {@code cc-usecase-s2-02}
	 * takes a new message and then announces a second endpoint pair to receive a reply to it. Nothing
	 * in the instructions says so; the session simply waits, and a one-exchange driver times out
	 * without a verdict. One answer per exchange, in order.
	 */
	void run(String testCase, List<Function<Instructions, String>> exchanges) {
		ItbClient.Session session = itb.startSession(testCase);
		log.info("ITB session {} started for {}/{}", session.sessionId(), session.testSuite(), session.testCase());
		Path evidence = evidenceDirectory(session);

		for (int exchange = 0; exchange < exchanges.size(); exchange++) {
			int announced = exchange + 1;
			String label = exchanges.size() > 1 ? (exchange + 1) + "-" : "";

			// Wait for both halves of this pair, and take this pair's, not the newest announced. The two
			// log lines arrive separately, so a GET picked by recency can belong to the wrong exchange
			// in either direction — one pair behind if the POST is logged first, one ahead if the next
			// pair is already up.
			ItbClient.SessionStatus waiting = await("ITB to announce endpoint pair " + announced,
					() -> itb.status(session.sessionId())
							.filter(status -> status.waitingEndpoints("POST").size() >= announced
									&& status.waitingEndpoints("GET").size() >= announced));

			List<ItbClient.Instruction> instructions =
					itb.fetchInstructions(waiting.waitingEndpoints("GET").get(exchange));
			instructions.forEach(i -> log.info("ITB instruction {}: {}", i.name(), i.description()));
			instructions.forEach(i -> write(evidence.resolve("received-" + label + i.name() + suffixFor(i)), i.contents()));

			String submitted = exchanges.get(exchange).apply(new Instructions(instructions, evidence));
			write(evidence.resolve("submitted-" + label + "message.xml"), submitted);
			itb.submitInput(waiting.waitingEndpoints("POST").get(exchange), submitted);
		}

		ItbClient.SessionStatus verdict = await("ITB to reach a verdict",
				() -> itb.status(session.sessionId()).filter(ItbClient.SessionStatus::isFinished));
		write(evidence.resolve("itb-log.txt"), String.join("\n", verdict.logs()));
		if (verdict.report() != null) {
			write(evidence.resolve("itb-report.xml"), verdict.report());
		}
		log.info("ITB exchange written to {}", evidence.toAbsolutePath());

		// The session log only reports that a step failed; the report holds the actual assertions.
		List<String> problems = verdict.reportedProblems();
		assertThat(verdict.result())
				.describedAs("ITB session %s (%s) — exchange in %s%n%s",
						session.sessionId(), testCase, evidence.toAbsolutePath(),
						problems.isEmpty() ? String.join("\n", verdict.logs()) : String.join("\n", problems))
				.isEqualTo("SUCCESS");
	}

	/**
	 * What ITB handed out, plus where the exchange is being kept so a callback can add its own
	 * evidence.
	 */
	record Instructions(List<ItbClient.Instruction> all, Path evidenceDirectory) {

		/**
		 * The FHIR message among the instructions, for the test cases that hand one out.
		 * <p>
		 * Either serialisation: {@code cc-technical-04} hands its message out as JSON where the rest
		 * use XML, and nothing announces which.
		 */
		Optional<String> message() {
			return all.stream()
					.map(ItbClient.Instruction::contents)
					.filter(ItbTestCaseRunner::isFhirMessage)
					.findFirst();
		}
	}

	// ── Plumbing ────────────────────────────────────────────────────────────

	/**
	 * A test case's instructions can carry things other than the message, so recognising any JSON at
	 * all would hand the first brace-opening blob to the parser and fail there instead of on the
	 * assertion under test.
	 */
	private static boolean isFhirMessage(String contents) {
		return contents.contains("<Bundle") || AbstractFhirMapper.isFhirJson(contents);
	}

	private static String suffixFor(ItbClient.Instruction instruction) {
		String contents = instruction.contents();
		if (AbstractFhirMapper.isFhirJson(contents)) {
			return ".json";
		}
		return contents.contains("<Bundle") ? ".xml" : ".txt";
	}

	/**
	 * Where the exchange is kept. ITB truncates submitted payloads in its own log, so keeping both
	 * sides locally is the only way to diagnose a failed session — and the test protocols require the
	 * messages as documentation anyway.
	 */
	private static Path evidenceDirectory(ItbClient.Session session) {
		Path directory = Paths.get("target", "itb", session.testCase() + "-" + session.sessionId());
		try {
			Files.createDirectories(directory);
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot create ITB evidence directory " + directory, e);
		}
		return directory;
	}

	static void write(Path path, String contents) {
		try {
			Files.writeString(path, contents, StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot write " + path, e);
		}
	}

	private static ItbClient.SessionStatus await(String what, Supplier<Optional<ItbClient.SessionStatus>> poll) {
		Instant deadline = Instant.now().plus(TIMEOUT);
		while (true) {
			Optional<ItbClient.SessionStatus> result = poll.get();
			if (result.isPresent()) {
				return result.get();
			}
			if (Instant.now().isAfter(deadline)) {
				throw new AssertionError("Timed out after " + TIMEOUT + " waiting for " + what);
			}
			try {
				Thread.sleep(POLL_INTERVAL.toMillis());
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Interrupted while waiting for " + what, e);
			}
		}
	}

}
