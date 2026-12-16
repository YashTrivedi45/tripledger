package app.tripledger.file.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/**
 * Identifies a file by its first bytes, never by what the uploader claims. Only the receipt formats are recognised:
 * JPEG, PNG, HEIC/HEIF and PDF.
 */
public final class MimeSniffer {

    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";
    public static final String HEIC = "image/heic";
    public static final String PDF = "application/pdf";

    /** How many leading bytes {@link #sniff} needs. */
    public static final int HEADER_BYTES = 32;

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final Set<String> HEIF_BRANDS =
            Set.of("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1");

    private MimeSniffer() {}

    public static Optional<String> sniff(byte[] head) {
        if (head == null || head.length < 4) {
            return Optional.empty();
        }
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return Optional.of(JPEG);
        }
        if (head.length >= 8 && Arrays.equals(Arrays.copyOf(head, 8), PNG_MAGIC)) {
            return Optional.of(PNG);
        }
        if (head.length >= 5 && "%PDF-".equals(new String(head, 0, 5, StandardCharsets.US_ASCII))) {
            return Optional.of(PDF);
        }
        // ISO base media file: [size:4]["ftyp"][major brand:4]
        if (head.length >= 12 && "ftyp".equals(new String(head, 4, 4, StandardCharsets.US_ASCII))) {
            String brand = new String(head, 8, 4, StandardCharsets.US_ASCII);
            if (HEIF_BRANDS.contains(brand)) {
                return Optional.of(HEIC);
            }
        }
        return Optional.empty();
    }
}
