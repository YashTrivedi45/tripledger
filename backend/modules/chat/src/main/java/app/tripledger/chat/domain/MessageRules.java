package app.tripledger.chat.domain;

import java.util.regex.Pattern;

/** Validation for message content and client-generated ids. */
public final class MessageRules {

    public static final int MAX_TEXT = 4_000;
    public static final int PREVIEW_LENGTH = 120;
    private static final Pattern CLIENT_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private MessageRules() {}

    /** Trims surrounding blank lines and spaces; returns {@code null} if empty or too long. */
    public static String cleanText(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > MAX_TEXT) {
            return null;
        }
        return text;
    }

    public static boolean isValidClientMessageId(String id) {
        return id != null && CLIENT_ID.matcher(id).matches();
    }

    /** Single-line preview for the inbox, cut on a code-point boundary. */
    public static String preview(String text) {
        if (text == null) {
            return null;
        }
        String oneLine = text.replaceAll("\\s+", " ").strip();
        if (oneLine.codePointCount(0, oneLine.length()) <= PREVIEW_LENGTH) {
            return oneLine;
        }
        int end = oneLine.offsetByCodePoints(0, PREVIEW_LENGTH - 1);
        return oneLine.substring(0, end) + "…";
    }
}
