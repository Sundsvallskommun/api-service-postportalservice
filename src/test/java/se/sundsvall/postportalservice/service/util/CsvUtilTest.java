package se.sundsvall.postportalservice.service.util;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.multipart.MultipartFile;
import se.sundsvall.dept44.problem.Problem;
import se.sundsvall.dept44.test.annotation.resource.Load;
import se.sundsvall.dept44.test.extension.ResourceLoaderExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(ResourceLoaderExtension.class)
class CsvUtilTest {

	@ParameterizedTest
	@ValueSource(strings = {
		"/testfile/legalIds-without-header.csv", "/testfile/legalIds.csv"
	})
	void parseLetterCsvToPersonnummer(final String resourcePath) throws IOException {
		var csv = new String(getClass().getResourceAsStream(resourcePath).readAllBytes(), StandardCharsets.UTF_8);
		var multipartFileMock = mock(MultipartFile.class);

		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
		when(multipartFileMock.getContentType()).thenReturn("text/csv");
		when(multipartFileMock.getOriginalFilename()).thenReturn("legalIds.csv");

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertCsvContent(result.privateIds());
		assertThat(result.enterpriseIds()).isEmpty();
	}

	private void assertCsvContent(final Map<String, Integer> values) {
		assertThat(values).containsExactlyInAnyOrderEntriesOf(
			Map.of(
				"201901012391", 1,
				"201901022382", 1,
				"201901032399", 1,
				"201901042380", 1,
				"201901052397", 1,
				"201901062388", 1));
	}

	@Test
	void parseLetterCsvWithDuplicates(@Load(value = "/testfile/legalIds-duplicates.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);

		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
		when(multipartFileMock.getContentType()).thenReturn("text/csv");
		when(multipartFileMock.getOriginalFilename()).thenReturn("legalIds.csv");

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsExactlyInAnyOrderEntriesOf(
			Map.of(
				"201901012391", 2,
				"201901012392", 2));
		assertThat(result.enterpriseIds()).isEmpty();
	}

	@Test
	void parseLetterCsvWithMixedTypes() throws IOException {
		final var csv = "Identitetsnummer\n201901012391\n5523456789\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsExactlyInAnyOrderEntriesOf(Map.of("201901012391", 1));
		assertThat(result.enterpriseIds()).containsExactlyInAnyOrderEntriesOf(Map.of("5523456789", 1));
	}

	@Test
	void parseLetterCsvAcceptsLegacyPersonnummerHeader() throws IOException {
		final var csv = "Personnummer\n201901012391\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsKey("201901012391");
	}

	@Test
	void parseLetterCsvExpandsTenDigitEnskildFirma() throws IOException {
		final var csv = "Identitetsnummer\n5503456789\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsExactlyInAnyOrderEntriesOf(Map.of("195503456789", 1));
		assertThat(result.enterpriseIds()).isEmpty();
	}

	@Test
	void parseLetterCsvExpandsTenDigitPersonalIdentityNumbers() throws IOException {
		final var csv = "Personnummer\n800101-2391\n8001022382\n150101+2399\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"198001012391", 1,
			"198001022382", 1,
			"191501012399", 1));
		assertThat(result.enterpriseIds()).isEmpty();
	}

	@Test
	void parseLetterCsvMergesTenAndTwelveDigitDuplicates() throws IOException {
		final var csv = "Personnummer\n198001012391\n800101-2391\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsExactlyInAnyOrderEntriesOf(Map.of("198001012391", 2));
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"552345+6789", "19800101+2391"
	})
	void parseLetterCsvRejectsPlusSeparatorOutsideTenDigitPersonalIdentityNumber(final String value) throws IOException {
		final var csv = "Identitetsnummer\n" + value + "\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		assertThatThrownBy(() -> CsvUtil.parseLetterCsv(multipartFileMock))
			.isInstanceOf(Problem.class)
			.hasMessageContaining("Invalid CSV format")
			.hasMessageEndingWith("Invalid entry: " + value);
	}

	@Test
	void parseLetterCsvRejectsMalformedRow() throws IOException {
		final var csv = "Identitetsnummer\nABC\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		assertThatThrownBy(() -> CsvUtil.parseLetterCsv(multipartFileMock))
			.isInstanceOf(Problem.class)
			.hasMessageContaining("Invalid CSV format");
	}

	@Test
	void parseLetterCsvAcceptsHyphenatedNumbers() throws IOException {
		final var csv = "Identitetsnummer\n20190101-2391\n552345-6789\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).containsKey("201901012391");
		assertThat(result.enterpriseIds()).containsKey("5523456789");
	}

	@Test
	void parseLetterCsvStripsSixteenPrefixFromOrgNumbers() throws IOException {
		final var csv = "Identitetsnummer\n165523456789\n16552345-6789\n5523456789\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(result.privateIds()).isEmpty();
		assertThat(result.enterpriseIds()).containsExactlyInAnyOrderEntriesOf(Map.of("5523456789", 3));
	}

	@Test
	void parseLetterCsv_throws() throws IOException {
		var multipartFileMock = mock(MultipartFile.class);

		var customExceptionMessage = "Test exception";
		when(multipartFileMock.getInputStream()).thenThrow(new IOException(customExceptionMessage));

		assertThatThrownBy(() -> CsvUtil.parseLetterCsv(multipartFileMock))
			.isInstanceOf(Problem.class)
			.hasMessageContaining("Internal Server Error: Could not read CSV file: %s".formatted(customExceptionMessage));
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/testfile/phoneNumbers.csv", "/testfile/phoneNumbers-without-header.csv"
	})
	void validateSmsCsv(final String resourcePath) throws IOException {
		var csv = new String(getClass().getResourceAsStream(resourcePath).readAllBytes(), StandardCharsets.UTF_8);
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"+46701740610", 1,
			"+46701740620", 1,
			"+46701740630", 1));
		assertThat(result.invalidEntries()).isEmpty();
	}

	@Test
	void validateSmsCsvWithDuplicates(@Load(value = "/testfile/phoneNumbers-duplicates.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"+46701740610", 2,
			"+46701740620", 3));
		assertThat(result.invalidEntries()).isEmpty();
	}

	@Test
	void validateSmsCsvWithMixedValidAndInvalid(@Load(value = "/testfile/phoneNumbers-mixed.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"+46701740610", 1,
			"+46701740620", 1));
		assertThat(result.invalidEntries()).containsExactlyInAnyOrder("notanumber", "abc123");
	}

	@Test
	void validateSmsCsvAllInvalid(@Load(value = "/testfile/phoneNumbers-all-invalid.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).isEmpty();
		assertThat(result.invalidEntries()).containsExactlyInAnyOrder("notanumber", "abc123", "12345");
	}

	@Test
	void validateSmsCsvRejectsInternationalNumbers(@Load(value = "/testfile/phoneNumbers-international-rejected.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).isEmpty();
		assertThat(result.invalidEntries()).containsExactlyInAnyOrder("+4712345678", "+12025551234", "+47701740610");
	}

	@Test
	void validateSmsCsvSwedishBoundaryLengths(@Load(value = "/testfile/phoneNumbers-swedish-boundary.csv") final String csv) throws IOException {
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(result.validEntries()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"+46701740650", 1));
		assertThat(result.invalidEntries()).containsExactlyInAnyOrder("+4670174061", "+467017406100", "0046701740610");
	}

	@Test
	void validateSmsCsvIOException() throws IOException {
		var multipartFileMock = mock(MultipartFile.class);

		var customExceptionMessage = "Test exception";
		when(multipartFileMock.getInputStream()).thenThrow(new IOException(customExceptionMessage));

		assertThatThrownBy(() -> CsvUtil.validateSmsCsv(multipartFileMock))
			.isInstanceOf(Problem.class)
			.hasMessageContaining("Internal Server Error: Could not read CSV file: %s".formatted(customExceptionMessage));
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/testfile/legalIds-bom.csv", "/testfile/legalIds-bom-without-header.csv"
	})
	void parseLetterCsvIgnoresBom(final String resourcePath) throws IOException {
		final var csv = new String(getClass().getResourceAsStream(resourcePath).readAllBytes(), StandardCharsets.UTF_8);
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.parseLetterCsv(multipartFileMock);

		assertThat(csv).startsWith("\uFEFF");
		assertCsvContent(result.privateIds());
		assertThat(result.enterpriseIds()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/testfile/phoneNumbers-bom.csv", "/testfile/phoneNumbers-bom-without-header.csv"
	})
	void validateSmsCsvIgnoresBom(final String resourcePath) throws IOException {
		final var csv = new String(getClass().getResourceAsStream(resourcePath).readAllBytes(), StandardCharsets.UTF_8);
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		var result = CsvUtil.validateSmsCsv(multipartFileMock);

		assertThat(csv).startsWith("\uFEFF");
		assertThat(result.validEntries()).containsExactlyInAnyOrderEntriesOf(Map.of(
			"+46701740610", 1,
			"+46701740620", 1,
			"+46701740630", 1));
		assertThat(result.invalidEntries()).isEmpty();
	}

	@Test
	void parseLetterCsvShowsInvisibleCharactersInErrorMessage() throws IOException {
		final var csv = "Personnummer\n\u200B196806107832\n";
		var multipartFileMock = mock(MultipartFile.class);
		when(multipartFileMock.getInputStream()).thenReturn(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));

		assertThatThrownBy(() -> CsvUtil.parseLetterCsv(multipartFileMock))
			.isInstanceOf(Problem.class)
			.hasMessageContaining("Invalid entry: \\u200B196806107832");
	}
}
