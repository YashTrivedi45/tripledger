package app.tripledger.file.domain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** What may be uploaded as a receipt (docs/ARCHITECTURE.md §12: 10 MB, JPEG/PNG/HEIC/PDF). */
public final class ReceiptRules {

    public static final Set<String> ALLOWED =
            Set.of(MimeSniffer.JPEG, MimeSniffer.PNG, MimeSniffer.HEIC, MimeSniffer.PDF);

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private ReceiptRules() {}

    /** The canonical MIME type, or null if not accepted ({@code image/jpg} and {@code image/heif} are aliases). */
    public static String normalizeMime(String mime) {
        if (mime == null) {
            return null;
        }
        String m = mime.trim().toLowerCase(Locale.ROOT);
        m = switch (m) {
            case "image/jpg", "image/pjpeg" -> MimeSniffer.JPEG;
            case "image/heif" -> MimeSniffer.HEIC;
            default -> m;
        };
        return ALLOWED.contains(m) ? m : null;
    }

    public static String normalizeSha256(String hex) {
        if (hex == null) {
            return null;
        }
        String h = hex.trim().toLowerCase(Locale.ROOT);
        return SHA256.matcher(h).matches() ? h : null;
    }

    public static boolean sizeAllowed(long sizeBytes, long maxBytes) {
        return sizeBytes > 0 && sizeBytes <= maxBytes;
    }
}
