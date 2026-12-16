package app.tripledger.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class UpiAndRulesTest {

    @Test
    void buildsAStandardUpiLink() {
        String link =
                Upi.payLink("ravi.bhai@ybl", "Ravi bhai", new BigDecimal("242.86"), "TripLedger Udaipur", "TLABC");
        assertThat(link)
                .isEqualTo(
                        "upi://pay?pa=ravi.bhai%40ybl&pn=Ravi%20bhai&am=242.86&cu=INR&tn=TripLedger%20Udaipur&tr=TLABC");
        // Characters some UPI apps reject are dropped; long notes are cut.
        assertThat(Upi.payLink("a@b", "Ravi <&> \"bhai\"", new BigDecimal("1"), "x".repeat(80), "T"))
                .contains("pn=Ravi%20bhai")
                .contains("am=1.00")
                .contains("tn=" + "x".repeat(50) + "&");
    }

    @Test
    void validatesUpiIdsAndUtrs() {
        assertThat(Upi.normalizeVpa(" Kedar.P@OkAxis ")).isEqualTo("kedar.p@okaxis");
        assertThat(Upi.normalizeVpa("kedar")).isNull();
        assertThat(Upi.normalizeVpa("kedar@1bank")).isNull();
        assertThat(Upi.normalizeVpa("upi://pay?pa=x@y")).isNull();
        assertThat(Upi.normalizeUtr("4123 5678 9012")).isEqualTo("412356789012");
        assertThat(Upi.normalizeUtr("41235678901")).isNull();
        assertThat(Upi.normalizeUtr("41235678901A")).isNull();
    }

    @Test
    void thePayerCanNeverConfirmTheirOwnPayment() {
        for (PaymentStatus s : PaymentStatus.values()) {
            assertThat(PaymentRules.mayConfirm(s, false, false)).isFalse();
        }
        assertThat(PaymentRules.mayConfirm(PaymentStatus.CLAIMED, true, false)).isTrue();
        assertThat(PaymentRules.mayConfirm(PaymentStatus.DISPUTED, true, false)).isFalse();
        assertThat(PaymentRules.mayConfirm(PaymentStatus.DISPUTED, false, true)).isTrue();
        assertThat(PaymentRules.mayConfirm(PaymentStatus.CONFIRMED, true, true)).isFalse();
        assertThat(PaymentRules.mayDispute(PaymentStatus.CLAIMED, true)).isTrue();
        assertThat(PaymentRules.mayDispute(PaymentStatus.CONFIRMED, true)).isFalse();
        assertThat(PaymentRules.mayCancel(PaymentStatus.DISPUTED, false, true, false, false))
                .isFalse();
        assertThat(PaymentRules.mayCancel(PaymentStatus.EXPIRED, true, true, true, true))
                .isFalse();
        assertThat(PaymentStatus.DISPUTED.isOpen()).isTrue();
        assertThat(PaymentStatus.EXPIRED.isOpen()).isFalse();
    }
}
