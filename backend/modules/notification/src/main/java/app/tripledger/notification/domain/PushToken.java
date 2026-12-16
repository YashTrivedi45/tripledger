package app.tripledger.notification.domain;

import java.util.regex.Pattern;

/** Expo push tokens: {@code ExponentPushToken[…]} or {@code ExpoPushToken[…]}. Nothing else is accepted. */
public final class PushToken {

    private static final Pattern EXPO = Pattern.compile("^Expo(nent)?PushToken\\[[A-Za-z0-9_\\-]{10,200}]$");

    private PushToken() {}

    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return EXPO.matcher(t).matches() ? t : null;
    }
}
