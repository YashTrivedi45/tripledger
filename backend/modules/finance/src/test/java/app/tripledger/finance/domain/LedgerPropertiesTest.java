package app.tripledger.finance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;

/** Properties that must hold for every input, checked on thousands of random cases (docs/ARCHITECTURE.md §12). */
class LedgerPropertiesTest {

    private static List<String> people(int n) {
        List<String> p = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            p.add("m" + i);
        }
        return p;
    }

    @Property(tries = 2000)
    void equalSplitsAlwaysAddUpAndDifferByAtMostOnePaisa(
            @ForAll @LongRange(min = 1, max = 100_000_000) long paise,
            @ForAll @IntRange(min = 1, max = 60) int n,
            @ForAll long seed) {
        BigDecimal total = Amounts.ofMinor(paise);
        var shares = SplitCalculator.split(total, SplitType.EQUAL, people(n), null, seed);
        assertThat(Amounts.sum(shares.values())).isEqualByComparingTo(total);
        BigDecimal min = shares.values().stream().min(BigDecimal::compareTo).orElseThrow();
        BigDecimal max = shares.values().stream().max(BigDecimal::compareTo).orElseThrow();
        assertThat(max.subtract(min)).isLessThanOrEqualTo(Amounts.PAISA);
        assertThat(min.signum()).isGreaterThanOrEqualTo(0);
        // Deterministic: same input, same answer.
        assertThat(SplitCalculator.split(total, SplitType.EQUAL, people(n), null, seed))
                .isEqualTo(shares);
    }

    @Property(tries = 2000)
    void weightedSplitsAlwaysAddUp(
            @ForAll @LongRange(min = 1, max = 100_000_000) long paise,
            @ForAll @Size(min = 1, max = 30) List<@IntRange(min = 0, max = 10) Integer> weights) {
        if (weights.stream().mapToInt(Integer::intValue).sum() == 0) {
            return;
        }
        List<String> p = people(weights.size());
        Map<String, BigDecimal> w = new LinkedHashMap<>();
        for (int i = 0; i < p.size(); i++) {
            w.put(p.get(i), BigDecimal.valueOf(weights.get(i)));
        }
        BigDecimal total = Amounts.ofMinor(paise);
        var shares = SplitCalculator.split(total, SplitType.SHARES, p, w, 0);
        assertThat(Amounts.sum(shares.values())).isEqualByComparingTo(total);
        assertThat(shares.values()).allMatch(s -> s.signum() >= 0);
        // Nobody with weight 0 pays anything.
        for (int i = 0; i < p.size(); i++) {
            if (weights.get(i) == 0) {
                assertThat(shares.get(p.get(i))).isEqualByComparingTo("0");
            }
        }
    }

    /** One random financial event. */
    record Event(int kind, int payer, long paise, int participants, long seed) {}

    @Provide
    Arbitrary<List<Event>> events() {
        Arbitrary<Event> event = Combinators.combine(
                        Arbitraries.integers().between(0, 3),
                        Arbitraries.integers().between(0, 9),
                        Arbitraries.longs().between(1, 5_000_000),
                        Arbitraries.integers().between(1, 10),
                        Arbitraries.longs())
                .as(Event::new);
        return event.list().ofMinSize(1).ofMaxSize(60);
    }

    @Property(tries = 500)
    void ledgerAlwaysReconcilesAndReversalsUndoEverything(@ForAll("events") List<Event> events) {
        List<String> group = people(10);
        List<Journal> ledger = new ArrayList<>();
        Set<Journal> reversed = Collections.newSetFromMap(new IdentityHashMap<>());
        Balances running = new Balances();
        for (Event e : events) {
            BigDecimal amount = Amounts.ofMinor(e.paise());
            List<String> participants = group.subList(0, e.participants());
            Journal j = null;
            if (e.kind() == 0) {
                j = PostingRules.contribution(group.get(e.payer()), amount);
            } else if (e.kind() == 1) {
                j = PostingRules.expense(
                        List.of(FundingSource.member(group.get(e.payer()), amount)),
                        SplitCalculator.split(amount, SplitType.EQUAL, participants, null, e.seed()));
            } else if (e.kind() == 2 && running.fund().compareTo(amount) >= 0) {
                // A fund expense only when the fund can pay: it never goes negative.
                j = PostingRules.expense(
                        List.of(FundingSource.fund(amount)),
                        SplitCalculator.split(amount, SplitType.EQUAL, participants, null, e.seed()));
            } else if (e.kind() == 3) {
                // Reverse the first journal not yet reversed, unless that would overdraw the fund.
                Journal target = ledger.stream()
                        .filter(x -> x.type() != JournalType.REVERSAL && !reversed.contains(x))
                        .findFirst()
                        .orElse(null);
                if (target != null) {
                    Journal r = target.reversal();
                    if (running.fund().add(Balances.of(List.of(r)).fund()).signum() >= 0) {
                        reversed.add(target);
                        j = r;
                    }
                }
            }
            if (j == null) {
                continue;
            }
            ledger.add(j);
            running.apply(j);
            assertThat(running.reconciles()).isTrue();
            assertThat(running.fund().signum()).isGreaterThanOrEqualTo(0);
        }
        assertThat(Reconciliation.of(ledger).ok()).isTrue();

        // Reversing every journal still standing brings every account back to exactly zero.
        List<Journal> all = new ArrayList<>(ledger);
        for (Journal j : ledger) {
            if (j.type() != JournalType.REVERSAL && !reversed.contains(j)) {
                all.add(j.reversal());
            }
        }
        Balances end = Balances.of(all);
        assertThat(end.fund()).isEqualByComparingTo("0");
        assertThat(end.members().values()).allMatch(v -> v.signum() == 0);
        Reconciliation r = Reconciliation.of(all);
        assertThat(r.ok()).isTrue();
        assertThat(r.totalExpenses()).isEqualByComparingTo("0");
        assertThat(r.fundCollected()).isEqualByComparingTo("0");
    }
}
