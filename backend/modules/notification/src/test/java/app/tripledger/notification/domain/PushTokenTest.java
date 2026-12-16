package app.tripledger.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PushTokenTest {

    @Test
    void acceptsOnlyExpoTokens() {
        assertThat(PushToken.normalize(" ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx] "))
                .isEqualTo("ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx]");
        assertThat(PushToken.normalize("ExpoPushToken[abc_DEF-1234567]")).isEqualTo("ExpoPushToken[abc_DEF-1234567]");
        assertThat(PushToken.normalize("ExponentPushToken[short]")).isNull();
        assertThat(PushToken.normalize("fcm:abcdefabcdefabcdef")).isNull();
        assertThat(PushToken.normalize("ExponentPushToken[abc<script>defghijk]"))
                .isNull();
        assertThat(PushToken.normalize(null)).isNull();
    }
}
