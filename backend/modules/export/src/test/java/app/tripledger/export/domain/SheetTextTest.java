package app.tripledger.export.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SheetTextTest {

    @Test
    void criteriaMatchExactlyEvenWithWildcardsAndOperators() {
        assertThat(SheetText.exact("Ravi*bhai")).isEqualTo("=Ravi~*bhai");
        assertThat(SheetText.exact("~Kedar?")).isEqualTo("=~~Kedar~?");
        assertThat(SheetText.exact(">5")).isEqualTo("=>5");
    }

    @Test
    void labelsAreUniqueIgnoringCaseAndNeverTheFund() {
        assertThat(SheetText.uniqueLabels(List.of("Yash", "yash", "[common fund]", " ", "Yash (2)")))
                .containsExactly("Yash", "yash (2)", "[common fund] (2)", "Member", "Yash (2) (2)");
    }

    @Test
    void fileNamesAreSafe() {
        assertThat(SheetText.fileName("Goa '26 / Trip!", "2026-12-20"))
                .isEqualTo("TripLedger-Goa-26-Trip-2026-12-20.xlsx");
        assertThat(SheetText.fileName("गोवा", "2026-12-20")).isEqualTo("TripLedger-trip-2026-12-20.xlsx");
    }
}
