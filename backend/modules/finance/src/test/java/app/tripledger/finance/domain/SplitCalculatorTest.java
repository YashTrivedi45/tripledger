package app.tripledger.finance.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SplitCalculatorTest {

    private static final List<String> FOUR = List.of("a", "b", "c", "d");

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void equalSplitGivesLeftoverPaiseByRotation() {
        // 100.03 / 4 = 25.0075 → 25.00 each and 3 leftover paise.
        assertThat(SplitCalculator.split(d("100.03"), SplitType.EQUAL, FOUR, null, 0))
                .containsExactly(
                        Map.entry("a", d("25.01")),
                        Map.entry("b", d("25.01")),
                        Map.entry("c", d("25.01")),
                        Map.entry("d", d("25.00")));
        // A different seed moves the extra paise; the total never changes.
        assertThat(SplitCalculator.split(d("100.03"), SplitType.EQUAL, FOUR, null, 2))
                .containsExactly(
                        Map.entry("a", d("25.01")),
                        Map.entry("b", d("25.00")),
                        Map.entry("c", d("25.01")),
                        Map.entry("d", d("25.01")));
    }

    @Test
    void exactSplitMustAddUp() {
        var shares = SplitCalculator.split(
                d("1000"), SplitType.EXACT, List.of("a", "b"), Map.of("a", d("600"), "b", d("400")), 0);
        assertThat(shares).containsEntry("a", d("600.00")).containsEntry("b", d("400.00"));
        assertThatThrownBy(() -> SplitCalculator.split(
                        d("1000"), SplitType.EXACT, List.of("a", "b"), Map.of("a", d("600"), "b", d("300")), 0))
                .isInstanceOf(FinanceRuleException.class)
                .hasMessageContaining("900.00");
        assertThatThrownBy(() -> SplitCalculator.split(
                        d("1000"), SplitType.EXACT, List.of("a", "b"), Map.of("a", d("999.999"), "b", d("0.001")), 0))
                .isInstanceOf(FinanceRuleException.class);
    }

    @Test
    void percentageSplitUsesLargestRemainder() {
        // 100 at 33.33/33.33/33.34 → 33.33, 33.33, 33.34
        var shares = SplitCalculator.split(
                d("100"),
                SplitType.PERCENTAGE,
                List.of("a", "b", "c"),
                Map.of("a", d("33.33"), "b", d("33.33"), "c", d("33.34")),
                0);
        assertThat(shares.values()).containsExactly(d("33.33"), d("33.33"), d("33.34"));
        assertThatThrownBy(() -> SplitCalculator.split(
                        d("100"), SplitType.PERCENTAGE, List.of("a", "b"), Map.of("a", d("50"), "b", d("40")), 0))
                .isInstanceOf(FinanceRuleException.class)
                .extracting(e -> ((FinanceRuleException) e).code())
                .isEqualTo("split-percent-mismatch");
    }

    @Test
    void sharesSplitIsProportional() {
        // A couple counts as 2: 1000 over weights 2,1,1,1 → 400, 150, 150, 150 ... 1000/5 = 200 per weight.
        var shares = SplitCalculator.split(
                d("1000"), SplitType.SHARES, FOUR, Map.of("a", d("2"), "b", d("1"), "c", d("1"), "d", d("1")), 0);
        assertThat(shares.values()).containsExactly(d("400.00"), d("200.00"), d("200.00"), d("200.00"));
        // 100 / 3 weights: 33.34, 33.33, 33.33 (ties go to the earliest participant)
        var thirds = SplitCalculator.split(
                d("100"), SplitType.SHARES, List.of("x", "y", "z"), Map.of("x", d("1"), "y", d("1"), "z", d("1")), 0);
        assertThat(thirds.values()).containsExactly(d("33.34"), d("33.33"), d("33.33"));
    }

    @Test
    void rejectsBadInput() {
        assertThatThrownBy(() -> SplitCalculator.split(d("0"), SplitType.EQUAL, FOUR, null, 0))
                .isInstanceOf(FinanceRuleException.class);
        assertThatThrownBy(() -> SplitCalculator.split(d("10"), SplitType.EQUAL, List.of(), null, 0))
                .isInstanceOf(FinanceRuleException.class);
        assertThatThrownBy(() -> SplitCalculator.split(d("10"), SplitType.EQUAL, List.of("a", "a"), null, 0))
                .isInstanceOf(FinanceRuleException.class);
        assertThatThrownBy(() -> SplitCalculator.split(
                        d("10"), SplitType.SHARES, List.of("a"), Map.of("a", d("1"), "zz", d("1")), 0))
                .isInstanceOf(FinanceRuleException.class);
        assertThatThrownBy(() -> SplitCalculator.split(
                        d("10"), SplitType.SHARES, List.of("a", "b"), Map.of("a", d("-1"), "b", d("2")), 0))
                .isInstanceOf(FinanceRuleException.class);
    }
}
