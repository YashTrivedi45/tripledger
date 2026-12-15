package app.tripledger.ai.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.ai.domain.AmountParser;
import app.tripledger.ai.domain.Prefilter;
import app.tripledger.ai.domain.TxType;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Keeps the eval set honest without calling the model: size, coverage and amounts that are really in the text. */
class EvalSetShapeTest {

    @Test
    void evalSetIsLargeVariedAndConsistent() throws Exception {
        List<ExtractionEvalTest.Case> cases = ExtractionEvalTest.load();
        assertThat(cases).hasSizeGreaterThanOrEqualTo(200);
        assertThat(cases.stream().flatMap(c -> c.expect().stream()).map(ExtractionEvalTest.Expected::type))
                .contains(
                        TxType.PERSONAL_EXPENSE,
                        TxType.COMMON_FUND_CONTRIBUTION,
                        TxType.COMMON_FUND_EXPENSE,
                        TxType.CONTRIBUTION_TARGET,
                        TxType.NOT_FINANCIAL);
        for (ExtractionEvalTest.Case c : cases) {
            for (ExtractionEvalTest.Expected e : c.expect()) {
                if (e.amount() != null) {
                    // Every labelled amount is one the app would accept from this text.
                    assertThat(AmountParser.supports(c.text(), e.amount()))
                            .as(c.id() + ": " + c.text())
                            .isTrue();
                    assertThat(Prefilter.isCandidate(c.text())).as(c.id()).isTrue();
                }
            }
        }
    }
}
