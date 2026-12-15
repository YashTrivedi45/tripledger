package app.tripledger.chat.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MessageRulesTest {

    @Test
    void cleanTextTrimsAndRejectsBlankOrTooLong() {
        assertThat(MessageRules.cleanText("  hi \n")).isEqualTo("hi");
        assertThat(MessageRules.cleanText(" \n\t ")).isNull();
        assertThat(MessageRules.cleanText(null)).isNull();
        assertThat(MessageRules.cleanText("x".repeat(MessageRules.MAX_TEXT))).hasSize(MessageRules.MAX_TEXT);
        assertThat(MessageRules.cleanText("x".repeat(MessageRules.MAX_TEXT + 1)))
                .isNull();
        // Emoji count as one character each, not two UTF-16 units.
        assertThat(MessageRules.cleanText("🎉".repeat(MessageRules.MAX_TEXT))).isNotNull();
    }

    @Test
    void clientMessageIds() {
        assertThat(MessageRules.isValidClientMessageId("c-0123456789abcdef")).isTrue();
        assertThat(MessageRules.isValidClientMessageId("short")).isFalse();
        assertThat(MessageRules.isValidClientMessageId("has space 12345")).isFalse();
        assertThat(MessageRules.isValidClientMessageId("x".repeat(65))).isFalse();
    }

    @Test
    void previewIsOneLineAndCutsOnCodePoints() {
        assertThat(MessageRules.preview("Dinner\n\nat  9")).isEqualTo("Dinner at 9");
        String p = MessageRules.preview("🎉".repeat(200));
        assertThat(p.codePointCount(0, p.length())).isEqualTo(MessageRules.PREVIEW_LENGTH);
        assertThat(p).endsWith("…");
    }
}
