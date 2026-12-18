package dk.digitalidentity.medcommailbox.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class YdernummerUtilTest {

	@Test
	void padsShortNumbersToSixDigits() {
		assertThat(YdernummerUtil.normalize("12345")).isEqualTo("012345");
		assertThat(YdernummerUtil.normalize("1")).isEqualTo("000001");
	}

	@Test
	void keepsAlreadyCanonicalNumbersUnchanged() {
		assertThat(YdernummerUtil.normalize("012345")).isEqualTo("012345");
		assertThat(YdernummerUtil.normalize("123456")).isEqualTo("123456");
	}

	@Test
	void bothFormsNormalizeToSameValue() {
		assertThat(YdernummerUtil.normalize("12345"))
				.isEqualTo(YdernummerUtil.normalize("012345"));
	}

	@Test
	void trimsWhitespace() {
		assertThat(YdernummerUtil.normalize("  12345  ")).isEqualTo("012345");
	}

	@Test
	void leavesNonNumericValuesUntouchedExceptTrim() {
		assertThat(YdernummerUtil.normalize("abc")).isEqualTo("abc");
		assertThat(YdernummerUtil.normalize("  12-34  ")).isEqualTo("12-34");
	}

	@Test
	void normalizesAllZerosToCanonicalLength() {
		assertThat(YdernummerUtil.normalize("0")).isEqualTo("000000");
		assertThat(YdernummerUtil.normalize("000000")).isEqualTo("000000");
	}

	@Test
	void handlesNullAndEmpty() {
		assertThat(YdernummerUtil.normalize(null)).isNull();
		assertThat(YdernummerUtil.normalize("")).isEmpty();
	}

	@Test
	void doesNotTruncateLongerNumbers() {
		assertThat(YdernummerUtil.normalize("1234567")).isEqualTo("1234567");
	}
}
