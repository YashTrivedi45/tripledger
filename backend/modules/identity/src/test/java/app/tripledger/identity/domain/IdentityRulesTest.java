package app.tripledger.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IdentityRulesTest {

    @Test
    void emailIsTrimmedAndLowerCased() {
        assertThat(EmailAddress.normalize("  Yash@Example.COM ")).isEqualTo("yash@example.com");
        assertThat(EmailAddress.normalize("no-at-sign")).isNull();
        assertThat(EmailAddress.normalize("a@b")).isNull();
        assertThat(EmailAddress.normalize(null)).isNull();
    }

    @Test
    void passwordPolicy() {
        assertThat(PasswordPolicy.violation("short", "a@b.co")).isPresent();
        assertThat(PasswordPolicy.violation("          ", "a@b.co")).isPresent();
        assertThat(PasswordPolicy.violation("yash@example.com", "yash@example.com"))
                .isPresent();
        assertThat(PasswordPolicy.violation("x".repeat(129), "a@b.co")).isPresent();
        assertThat(PasswordPolicy.violation("udaipur-trip-2026", "a@b.co")).isEmpty();
    }

    @Test
    void displayNameIsNormalized() {
        assertThat(ProfileRules.normalizeDisplayName("  Ravi   bhai ")).isEqualTo("Ravi bhai");
        assertThat(ProfileRules.normalizeDisplayName("   ")).isNull();
        assertThat(ProfileRules.normalizeDisplayName("x".repeat(61))).isNull();
    }

    @Test
    void phoneAndUpiFormats() {
        assertThat(ProfileRules.PHONE.matcher("+919876543210").matches()).isTrue();
        assertThat(ProfileRules.PHONE.matcher("9876543210").matches()).isFalse();
        assertThat(ProfileRules.UPI_VPA.matcher("kedar.shah@okaxis").matches()).isTrue();
        assertThat(ProfileRules.UPI_VPA.matcher("kedar@").matches()).isFalse();
        assertThat(ProfileRules.UPI_VPA.matcher("no-at").matches()).isFalse();
    }
}
