package app.tripledger.finance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The worked example of docs/ARCHITECTURE.md §4.8 (Scenarios B–E), number for number. */
class ScenarioUdaipurTest {

    static final List<String> PEOPLE = List.of(
            "Yash",
            "Ankit",
            "Kedar",
            "Mayur",
            "Bhargav",
            "Kishan",
            "Dhruv",
            "Dhaval",
            "Smit",
            "Urvil",
            "Parth",
            "Harsh",
            "Ravi bhai",
            "Pruthvi");

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void scenariosBThroughE() {
        List<Journal> ledger = new ArrayList<>();

        // B: Kedar pays the 5,000 villa advance, split equally between all 14.
        var villa = SplitCalculator.split(d("5000"), SplitType.EQUAL, PEOPLE, null, 0);
        assertThat(villa.values().stream().filter(v -> v.equals(d("357.15")))).hasSize(4);
        assertThat(villa.values().stream().filter(v -> v.equals(d("357.14")))).hasSize(10);
        ledger.add(PostingRules.expense(List.of(FundingSource.member("Kedar", d("5000"))), villa));

        // C: ten members contribute 1,000 each to the fund.
        for (String p :
                List.of("Yash", "Ankit", "Mayur", "Bhargav", "Kishan", "Dhruv", "Dhaval", "Smit", "Urvil", "Parth")) {
            ledger.add(PostingRules.contribution(p, d("1000")));
        }
        // D: Pruthvi contributes 1,000.
        ledger.add(PostingRules.contribution("Pruthvi", d("1000")));
        assertThat(Balances.of(ledger).fund()).isEqualByComparingTo("11000.00");

        // E: 800 breakfast from the fund, split equally.
        var breakfast = SplitCalculator.split(d("800"), SplitType.EQUAL, PEOPLE, null, 0);
        Journal e = PostingRules.expense(List.of(FundingSource.fund(d("800"))), breakfast);
        assertThat(e.type()).isEqualTo(JournalType.FUND_EXPENSE);
        ledger.add(e);

        Balances b = Balances.of(ledger);
        assertThat(b.fund()).isEqualByComparingTo("10200.00");
        Map<String, String> expected = Map.ofEntries(
                Map.entry("Yash", "585.70"),
                Map.entry("Ankit", "585.70"),
                Map.entry("Kedar", "4585.70"),
                Map.entry("Mayur", "585.70"),
                Map.entry("Bhargav", "585.72"),
                Map.entry("Kishan", "585.72"),
                Map.entry("Dhruv", "585.72"),
                Map.entry("Dhaval", "585.72"),
                Map.entry("Smit", "585.72"),
                Map.entry("Urvil", "585.72"),
                Map.entry("Parth", "585.72"),
                Map.entry("Harsh", "-414.28"),
                Map.entry("Ravi bhai", "-414.28"),
                Map.entry("Pruthvi", "585.72"));
        expected.forEach((who, net) -> assertThat(b.net(who)).as(who).isEqualByComparingTo(net));
        assertThat(b.reconciles()).isTrue();

        Reconciliation r = Reconciliation.of(ledger);
        assertThat(r.ok()).isTrue();
        assertThat(r.totalExpenses()).isEqualByComparingTo("5800.00");
        assertThat(r.totalShares()).isEqualByComparingTo("5800.00");
        assertThat(r.totalPaidPersonally()).isEqualByComparingTo("5000.00");
        assertThat(r.fundCollected()).isEqualByComparingTo("11000.00");
        assertThat(r.fundSpent()).isEqualByComparingTo("800.00");
        assertThat(r.fundBalance()).isEqualByComparingTo("10200.00");
        assertThat(r.totalReceivable()).isEqualByComparingTo("11028.56");
        assertThat(r.totalPayable()).isEqualByComparingTo("828.56");
    }

    @Test
    void reversingAnExpenseRestoresBalancesExactly() {
        List<Journal> ledger = new ArrayList<>();
        ledger.add(PostingRules.contribution("Yash", d("1000")));
        Journal dinner = PostingRules.expense(
                List.of(FundingSource.fund(d("600")), FundingSource.member("Yash", d("200"))),
                SplitCalculator.split(d("800"), SplitType.EQUAL, List.of("Yash", "Ankit", "Kedar"), null, 7));
        ledger.add(dinner);
        Balances before = Balances.of(List.of(ledger.get(0)));
        ledger.add(dinner.reversal());
        Balances after = Balances.of(ledger);
        assertThat(after.fund()).isEqualByComparingTo(before.fund());
        for (String p : List.of("Yash", "Ankit", "Kedar")) {
            assertThat(after.net(p)).isEqualByComparingTo(before.net(p));
        }
        Reconciliation r = Reconciliation.of(ledger);
        assertThat(r.ok()).isTrue();
        assertThat(r.totalExpenses()).isEqualByComparingTo("0.00");
        assertThat(r.fundSpent()).isEqualByComparingTo("0.00");
    }
}
