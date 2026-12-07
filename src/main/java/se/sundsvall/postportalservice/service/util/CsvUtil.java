package se.sundsvall.postportalservice.service.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.web.multipart.MultipartFile;
import se.sundsvall.dept44.problem.Problem;
import se.sundsvall.postportalservice.util.LegalIdUtil;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;

public final class CsvUtil {

	private static final String COULD_NOT_READ_CSV_FILE = "Could not read CSV file: %s";
	private static final Set<String> VALID_HEADERS = Set.of("Phonenumber", "Telefonnummer", "Mobilnummer");
	private static final Set<String> VALID_LETTER_HEADERS = Set.of("Personnummer", "Identitetsnummer");
	private static final String VALID_PHONE_NUMBER_REGEX = "^\\+46\\d{9}$";
	private static final String DEFAULT_COUNTRY_CODE = "+46";
	// Accepts either 12-digit personal identity number (with optional hyphen between digits 8 and 9) or 10-digit
	// personal identity or organization number (with optional hyphen or plus between digits 6 and 7, plus is rejected for
	// organization numbers in parseLetterCsv)
	private static final String VALID_LETTER_ID_REGEX = "^(\\d{8}-?\\d{4}|\\d{6}[-+]?\\d{4})$";
	private static final char CENTENARIAN_SEPARATOR = '+';
	private static final char BYTE_ORDER_MARK = '\uFEFF';

	private CsvUtil() {}

	public static SmsCsvValidationResult validateSmsCsv(final MultipartFile csvFile) {
		final Map<String, Integer> validEntries = new LinkedHashMap<>();
		final Set<String> invalidEntries = new HashSet<>();
		boolean headerRead = false;

		try (final var reader = createReader(csvFile)) {
			String line;
			while ((line = reader.readLine()) != null) {
				final var trimmed = line.trim();

				var isHeader = false;
				if (!headerRead) {
					headerRead = true;
					isHeader = VALID_HEADERS.contains(trimmed);
				}

				if (isHeader || trimmed.isEmpty()) {
					continue;
				}

				final var normalized = normalizeToMsisdn(trimmed);
				if (!normalized.matches(VALID_PHONE_NUMBER_REGEX)) {
					invalidEntries.add(trimmed);
				} else {
					validEntries.merge(normalized, 1, Integer::sum);
				}
			}
			return new SmsCsvValidationResult(validEntries, invalidEntries);

		} catch (final IOException e) {
			throw Problem.valueOf(INTERNAL_SERVER_ERROR, COULD_NOT_READ_CSV_FILE.formatted(e.getMessage()));
		}
	}

	private static String normalizeToMsisdn(final String input) {
		// Strip all whitespace and hyphens
		var stripped = input.replaceAll("[\\s-]", "");

		// Replace the leading 0 with country code (e.g., 0701740605 -> +46701740605)
		if (stripped.startsWith("0")) {
			stripped = DEFAULT_COUNTRY_CODE + stripped.substring(1);
		}

		return stripped;
	}

	/**
	 * Validates a letter CSV file and classifies each row as a personal identity number or a 10-digit organization number
	 * (the 3rd digit >= 2). The header line ("Personnummer" or "Identitetsnummer") is optional. Hyphens and plus signs are
	 * accepted and stripped, plus only in 10-digit personal identity numbers. 10-digit IDs with the 3rd digit < 2 are
	 * personal identity numbers (sole proprietors included) and are expanded to 12 digits, see
	 * {@link LegalIdUtil#toPersonalIdentityNumber(String)}.
	 *
	 * @param  csvFile the CSV file to validate
	 * @return         a {@link LetterCsvParseResult} with counts of each unique number, bucketed by type
	 */
	public static LetterCsvParseResult parseLetterCsv(final MultipartFile csvFile) {
		final Map<String, Integer> privateIds = new LinkedHashMap<>();
		final Map<String, Integer> enterpriseIds = new LinkedHashMap<>();
		boolean headerRead = false;

		try (final var reader = createReader(csvFile)) {
			String line;
			while ((line = reader.readLine()) != null) {
				final var trimmed = line.trim();

				var isHeader = false;
				if (!headerRead) {
					headerRead = true;
					isHeader = VALID_LETTER_HEADERS.contains(trimmed);
				}

				if (isHeader || trimmed.isEmpty()) {
					continue;
				}

				final var normalized = trimmed.replaceAll("[-+]", "");
				final var isOrgNumberWithPlus = trimmed.indexOf(CENTENARIAN_SEPARATOR) >= 0 && LegalIdUtil.isOrgNumber(normalized);
				if (!trimmed.matches(VALID_LETTER_ID_REGEX) || isOrgNumberWithPlus) {
					throw Problem.valueOf(BAD_REQUEST,
						"Invalid CSV format. CSV may contain an optional 'Personnummer' or 'Identitetsnummer' header. Each data row must contain either a 12-digit personal identity number (optional hyphen between digit 8 and 9), a 10-digit personal identity number (optional hyphen or plus between digit 6 and 7) or a 10-digit organisation number (optional hyphen between digit 6 and 7). Invalid entry: "
							+ toVisibleValue(trimmed));
				}

				if (LegalIdUtil.isPrivateLegalId(normalized)) {
					privateIds.merge(normalized, 1, Integer::sum);
				} else if (LegalIdUtil.isOrgNumber(normalized)) {
					enterpriseIds.merge(LegalIdUtil.toOrgNumber(normalized), 1, Integer::sum);
				} else {
					privateIds.merge(LegalIdUtil.toPersonalIdentityNumber(trimmed), 1, Integer::sum);
				}
			}
			return new LetterCsvParseResult(privateIds, enterpriseIds);

		} catch (final IOException e) {
			throw Problem.valueOf(INTERNAL_SERVER_ERROR, COULD_NOT_READ_CSV_FILE.formatted(e.getMessage()));
		}
	}

	public record SmsCsvValidationResult(
		Map<String, Integer> validEntries,
		Set<String> invalidEntries) {
	}

	public record LetterCsvParseResult(
		Map<String, Integer> privateIds,
		Map<String, Integer> enterpriseIds) {
	}

	/**
	 * Creates a UTF-8 reader for the CSV file, skipping a leading byte order mark (BOM) if present.
	 */
	private static BufferedReader createReader(final MultipartFile csvFile) throws IOException {
		final var reader = new BufferedReader(new InputStreamReader(csvFile.getInputStream(), StandardCharsets.UTF_8));
		try {
			reader.mark(1);
			if (reader.read() != BYTE_ORDER_MARK) {
				reader.reset();
			}
			return reader;
		} catch (final IOException e) {
			reader.close();
			throw e;
		}
	}

	private static String toVisibleValue(final String value) {
		return value.codePoints()
			.mapToObj(codePoint -> Optional.of(codePoint)
				.filter(CsvUtil::isInvisible)
				.map("\\u%04X"::formatted)
				.orElseGet(() -> Character.toString(codePoint)))
			.collect(Collectors.joining());
	}

	private static boolean isInvisible(final int codePoint) {
		return codePoint != ' '
			&& (Character.isISOControl(codePoint)
				|| Character.isSpaceChar(codePoint)
				|| Character.getType(codePoint) == Character.FORMAT);
	}

}
