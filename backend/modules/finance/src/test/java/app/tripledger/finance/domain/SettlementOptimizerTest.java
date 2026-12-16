package app.tripledger.finance.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.tripledger.finance.domain.SettlementOptimizer.InFlight;
import app.tripledger.finance.domain.SettlementOptimizer.Instruction;
import app.tripledger.finance.domain.SettlementOptimizer.Plan;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class SettlementOptimizerTest {

    private static final List<String> PEOPLE = ScenarioUdaipurTest.PEOPLE;

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** The §4.8 ledger (Scenarios B–E). */
    static List<Journal> udaipur() {
        List<Journal> ledger = new ArrayList<>();
        ledger.add(PostingRules.expense(
                List.of(FundingSource.member("Kedar", d("5000"))),
                SplitCalculator.split(d("5000"), SplitType.EQUAL, PEOPLE, null, 0)));
        for (String p :
                List.of("Yash", "Ankit", "Mayur", "Bhargav", "Kishan", "Dhruv", "Dhaval", "Smit", "Urvil", "Parth")) {
            ledger.add(PostingRules.contribution(p, d("1000")));
        }
        ledger.add(PostingRules.contribution("Pruthvi", d("1000")));
        ledger.add(PostingRules.expense(
                List.of(FundingSource.fund(d("800"))),
                SplitCalculator.split(d("800"), SplitType.EQUAL, PEOPLE, null, 0)));
        return ledger;
    }

    private static Plan plan(List<Journal> ledger, List<InFlight> inFlight) {
        Balances b = Balances.of(ledger);
        return SettlementOptimizer.plan(b.members(), b.fund(), "Yash", PEOPLE, inFlight);
    }

    private static String line(Instruction i) {
        return (i.fromFund() ? "FUND" : i.fromMemberId()) + "->" + i.toMemberId() + " " + i.amount();
    }

    @Test
    void scenarioF_matchesTheWorkedExampleExactly() {
        Plan plan = plan(udaipur(), List.of());

        assertThat(plan.retained()).containsExactly(new SettlementOptimizer.Retained("Yash", d("585.70")));
        assertThat(plan.instructions().stream().map(SettlementOptimizerTest::line))
                .containsExactly(
                        "FUND->Kedar 4585.70",
                        "FUND->Bhargav 585.72",
                        "FUND->Kishan 585.72",
                        "FUND->Dhruv 585.72",
                        "FUND->Dhaval 585.72",
                        "FUND->Smit 585.72",
                        "FUND->Urvil 585.72",
                        "FUND->Parth 585.72",
                        "FUND->Pruthvi 585.72",
                        "FUND->Ankit 342.84",
                        "Harsh->Mayur 414.28",
                        "Ravi bhai->Ankit 242.86",
                        "Ravi bhai->Mayur 171.42");
        BigDecimal fundOut = plan.instructions().stream()
                .filter(Instruction::fromFund)
                .map(Instruction::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(plan.retained().get(0).amount());
        assertThat(fundOut).isEqualByComparingTo("10200.00");
        // Deterministic: the same ledger always gives the same plan.
        assertThat(plan(udaipur(), List.of())).isEqualTo(plan);
    }

    @Test
    void scenarioF_partialPaymentsShrinkThePlanAndFinishIt() {
        List<Journal> ledger = udaipur();
        // Ravi bhai pays Ankit part of what he owes; the plan is regenerated from the new ledger.
        ledger.add(PostingRules.settlementPayment("Ravi bhai", "Ankit", d("100.00")));
        Plan after = plan(ledger, List.of());
        BigDecimal ravi = after.instructions().stream()
                .filter(i -> "Ravi bhai".equals(i.fromMemberId()))
                .map(Instruction::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(ravi).isEqualByComparingTo("314.28");
        BigDecimal harsh = after.instructions().stream()
                .filter(i -> "Harsh".equals(i.fromMemberId()))
                .map(Instruction::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(harsh).isEqualByComparingTo("414.28");

        // Every instruction carried out → nothing left to settle.
        Plan p = after;
        for (int round = 0; round < 3 && !p.isSettled(); round++) {
            for (Instruction i : p.instructions()) {
                ledger.add(
                        i.fromFund()
                                ? PostingRules.fundPayout(i.toMemberId(), i.amount())
                                : PostingRules.settlementPayment(i.fromMemberId(), i.toMemberId(), i.amount()));
            }
            p = plan(ledger, List.of());
        }
        Balances end = Balances.of(ledger);
        assertThat(end.fund()).isEqualByComparingTo("585.70"); // what Yash retained is still in his hands
        assertThat(end.net("Yash")).isEqualByComparingTo("585.70");
        PEOPLE.stream()
                .filter(x -> !x.equals("Yash"))
                .forEach(x -> assertThat(end.net(x)).as(x).isEqualByComparingTo("0"));
        assertThat(p.instructions()).isEmpty();
    }

    @Test
    void paymentsUnderWayAreNotAskedForTwice() {
        Plan base = plan(udaipur(), List.of());
        Plan reserved = plan(udaipur(), List.of(new InFlight("Harsh", "Mayur", d("414.28"))));
        assertThat(reserved.instructions().stream().map(SettlementOptimizerTest::line))
                .doesNotContain("Harsh->Mayur 414.28")
                .hasSize(base.instructions().size() - 1);
        assertThat(reserved.outstanding().get("Harsh")).isEqualByComparingTo("0");

        Plan payout = plan(udaipur(), List.of(new InFlight(null, "Kedar", d("4585.70"))));
        assertThat(payout.fundRemaining()).isEqualByComparingTo("5614.30");
        assertThat(payout.instructions()).noneMatch(i -> i.toMemberId().equals("Kedar"));
    }

    @Test
    void refusesALedgerThatDoesNotReconcile() {
        assertThatThrownBy(() -> SettlementOptimizer.plan(Map.of("a", d("10")), d("0"), null, List.of("a"), List.of()))
                .isInstanceOf(FinanceRuleException.class);
    }

    // ---- properties ----------------------------------------------------------------------------------------------

    record Case(Map<String, BigDecimal> nets, BigDecimal fund) {}

    @Provide
    Arbitrary<Case> balances() {
        return Arbitraries.longs()
                .between(-2_000_000, 2_000_000)
                .list()
                .ofMinSize(1)
                .ofMaxSize(25)
                .flatMap(raw -> Arbitraries.longs().between(0, 3_000_000).map(fundPaise -> {
                    // Make the nets add up to the fund: the last member absorbs the difference.
                    Map<String, BigDecimal> nets = new LinkedHashMap<>();
                    long sum = 0;
                    for (int i = 0; i < raw.size() - 1; i++) {
                        nets.put("m" + i, Amounts.ofMinor(raw.get(i)));
                        sum += raw.get(i);
                    }
                    nets.put("m" + (raw.size() - 1), Amounts.ofMinor(fundPaise - sum));
                    return new Case(nets, Amounts.ofMinor(fundPaise));
                }));
    }

    @Property(tries = 1000)
    void planAlwaysClearsEveryBalanceWithFewTransfers(@ForAll("balances") Case c) {
        List<String> order = new ArrayList<>(c.nets().keySet());
        String custodian = order.get(0);
        Plan p = SettlementOptimizer.plan(c.nets(), c.fund(), custodian, order, List.of());

        Map<String, BigDecimal> bal = new HashMap<>(c.nets());
        BigDecimal fund = c.fund();
        for (SettlementOptimizer.Retained r : p.retained()) {
            bal.merge(r.memberId(), r.amount().negate(), BigDecimal::add);
            fund = fund.subtract(r.amount());
        }
        for (Instruction i : p.instructions()) {
            assertThat(i.amount().signum()).isPositive();
            assertThat(i.amount().scale()).isEqualTo(2);
            if (i.fromFund()) {
                fund = fund.subtract(i.amount());
            } else {
                bal.merge(i.fromMemberId(), i.amount(), BigDecimal::add);
            }
            bal.merge(i.toMemberId(), i.amount().negate(), BigDecimal::add);
        }
        assertThat(fund).isEqualByComparingTo("0");
        assertThat(bal.values()).allMatch(v -> v.signum() == 0);
        long nonZero = c.nets().values().stream().filter(v -> v.signum() != 0).count()
                + (c.fund().signum() != 0 ? 1 : 0);
        assertThat((long) p.instructions().size()).isLessThanOrEqualTo(Math.max(0, nonZero - 1));
        assertThat(SettlementOptimizer.plan(c.nets(), c.fund(), custodian, order, List.of()))
                .isEqualTo(p);
    }
}
