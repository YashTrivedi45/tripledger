package app.tripledger.file.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ReceiptRulesTest {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) {
            b[i] = (byte) v[i];
        }
        return b;
    }

    @Test
    void sniffsByContentNotByName() {
        assertThat(MimeSniffer.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10))).contains(MimeSniffer.JPEG);
        assertThat(MimeSniffer.sniff(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0)))
                .contains(MimeSniffer.PNG);
        assertThat(MimeSniffer.sniff("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)))
                .contains(MimeSniffer.PDF);
        assertThat(MimeSniffer.sniff(bytes(0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0)))
                .contains(MimeSniffer.HEIC);
        // MP4 shares the container but is not a photo.
        assertThat(MimeSniffer.sniff(bytes(0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0)))
                .isEmpty();
        assertThat(MimeSniffer.sniff("<html>".getBytes(StandardCharsets.US_ASCII)))
                .isEmpty();
        assertThat(MimeSniffer.sniff(new byte[2])).isEmpty();
        assertThat(MimeSniffer.sniff(null)).isEmpty();
    }

    @Test
    void acceptsOnlyReceiptFormatsSizesAndChecksums() {
        assertThat(ReceiptRules.normalizeMime(" IMAGE/JPG ")).isEqualTo(MimeSniffer.JPEG);
        assertThat(ReceiptRules.normalizeMime("image/heif")).isEqualTo(MimeSniffer.HEIC);
        assertThat(ReceiptRules.normalizeMime("image/svg+xml")).isNull();
        assertThat(ReceiptRules.normalizeMime("text/html")).isNull();
        assertThat(ReceiptRules.sizeAllowed(0, 10)).isFalse();
        assertThat(ReceiptRules.sizeAllowed(10, 10)).isTrue();
        assertThat(ReceiptRules.sizeAllowed(11, 10)).isFalse();
        assertThat(ReceiptRules.normalizeSha256("A".repeat(64))).isEqualTo("a".repeat(64));
        assertThat(ReceiptRules.normalizeSha256("g".repeat(64))).isNull();
        assertThat(ReceiptRules.normalizeSha256("a".repeat(63))).isNull();
    }
}
