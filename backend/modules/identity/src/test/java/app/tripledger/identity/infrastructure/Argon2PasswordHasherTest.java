package app.tripledger.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class Argon2PasswordHasherTest {

    private final Argon2PasswordHasher hasher = new Argon2PasswordHasher();

    @Test
    void hashesInPhcFormatWithRandomSalt() {
        String a = hasher.hash("correct horse battery");
        String b = hasher.hash("correct horse battery");
        assertThat(a).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
        assertThat(a).isNotEqualTo(b);
        assertThat(a).doesNotContain("correct horse battery");
    }

    @Test
    void verifiesCorrectPasswordOnly() {
        String hash = hasher.hash("correct horse battery");
        assertThat(hasher.verify("correct horse battery", hash)).isTrue();
        assertThat(hasher.verify("correct horse batterY", hash)).isFalse();
        assertThat(hasher.verify("", hash)).isFalse();
    }

    @Test
    void handlesUnicodePasswords() {
        String hash = hasher.hash("पासवर्ड-सुरक्षित-123");
        assertThat(hasher.verify("पासवर्ड-सुरक्षित-123", hash)).isTrue();
    }

    @Test
    void rejectsMalformedHashesWithoutThrowing() {
        assertThat(hasher.verify("x", "not-a-hash")).isFalse();
        assertThat(hasher.verify("x", "$argon2i$v=19$m=19456,t=2,p=1$abc$def")).isFalse();
        assertThat(hasher.verify("x", "$argon2id$v=19$m=0,t=2,p=1$abc$def")).isFalse();
    }

    @Test
    void flagsWeakerParametersForRehash() {
        assertThat(hasher.needsRehash(hasher.hash("whatever-password"))).isFalse();
        assertThat(hasher.needsRehash(
                        "$argon2id$v=19$m=4096,t=1,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g"))
                .isTrue();
        assertThat(hasher.needsRehash("garbage")).isTrue();
    }
}
