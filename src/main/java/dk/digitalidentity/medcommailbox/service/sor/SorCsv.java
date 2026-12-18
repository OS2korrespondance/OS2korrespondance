package dk.digitalidentity.medcommailbox.service.sor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** SOR's CSV-filer: semikolon, UTF-8 med BOM, felter i anførselstegn og id'er skrevet som ="123". */
final class SorCsv {

	private SorCsv() {
	}

	static final class Row {
		private final Map<String, Integer> index;
		private final String[] values;

		private Row(Map<String, Integer> index, String[] values) {
			this.index = index;
			this.values = values;
		}

		/** Tom streng bliver til null. */
		String get(String column) {
			String value = values[index.get(column)];
			return value == null || value.isEmpty() ? null : value;
		}
	}

	/** Læser kun de navngivne kolonner; SOREntity.csv har over hundrede, og vi bruger en håndfuld. */
	static void read(InputStream in, List<String> columns, Consumer<Row> handler) throws IOException {
		// Lukkes ikke: strømmen er en indgang i zip-filen, og den næste skal læses bagefter.
		BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
		String headerLine = reader.readLine();
		if (headerLine == null) {
			throw new IOException("Tom fil");
		}
		if (headerLine.startsWith("\uFEFF")) {
			headerLine = headerLine.substring(1);
		}
		List<String> header = Arrays.asList(split(reader, headerLine, null));

		Map<String, Integer> index = new HashMap<>();
		int[] slotByPosition = new int[header.size()];
		Arrays.fill(slotByPosition, -1);
		for (int slot = 0; slot < columns.size(); slot++) {
			int position = header.indexOf(columns.get(slot));
			if (position < 0) {
				throw new IOException("Kolonnen " + columns.get(slot) + " mangler");
			}
			slotByPosition[position] = slot;
			index.put(columns.get(slot), slot);
		}

		String line;
		while ((line = reader.readLine()) != null) {
			if (!line.isEmpty()) {
				handler.accept(new Row(index, split(reader, line, slotByPosition)));
			}
		}
	}

	private static String[] split(BufferedReader reader, String line, int[] slotByPosition) throws IOException {
		List<String> all = new ArrayList<>();
		String[] wanted = slotByPosition == null ? null : new String[slotByPosition.length];
		StringBuilder field = new StringBuilder();
		int position = 0;
		boolean quoted = false;
		int i = 0;
		while (true) {
			if (i >= line.length()) {
				if (!quoted) {
					store(field, position, slotByPosition, all, wanted);
					break;
				}
				String next = reader.readLine();
				if (next == null) {
					throw new IOException("Afkortet felt i sidste linje");
				}
				field.append('\n');
				line = next;
				i = 0;
				continue;
			}
			char c = line.charAt(i);
			if (quoted) {
				if (c != '"') {
					field.append(c);
				} else if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
					field.append('"');
					i++;
				} else {
					quoted = false;
				}
			} else if (c == '"' && field.isEmpty()) {
				quoted = true;
			} else if (c == ';') {
				store(field, position, slotByPosition, all, wanted);
				field.setLength(0);
				position++;
			} else {
				field.append(c);
			}
			i++;
		}
		return wanted == null ? all.toArray(new String[0]) : wanted;
	}

	private static void store(StringBuilder field, int position, int[] slotByPosition, List<String> all, String[] wanted) {
		if (slotByPosition == null) {
			all.add(clean(field.toString()));
		} else if (position < slotByPosition.length && slotByPosition[position] >= 0) {
			wanted[slotByPosition[position]] = clean(field.toString());
		}
	}

	// ="123" holder Excel fra at vise lange id'er i videnskabelig notation.
	private static String clean(String value) {
		if (value.length() >= 3 && value.startsWith("=\"") && value.endsWith("\"")) {
			return value.substring(2, value.length() - 1);
		}
		return value;
	}
}
