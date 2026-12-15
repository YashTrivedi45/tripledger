package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Divides an amount between participants. Shares always add up to the total exactly, every share is ≥ 0, and the
 * result depends only on the inputs (never on time or randomness).
 */
public final class SplitCalculator {

    static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int MAX_PARTICIPANTS = 200;

    private SplitCalculator() {}

    /**
     * @param participants member ids in a stable order (join order)
     * @param inputs per-participant value for EXACT (amount), PERCENTAGE (percent) or SHARES (weight); ignored for
     *     EQUAL
     * @param seed rotates who receives leftover paise in EQUAL splits, so the same people do not always pay them
     * @return share per participant, in the order of {@code participants}
     */
    public static Map<String, BigDecimal> split(
            BigDecimal total, SplitType type, List<String> participants, Map<String, BigDecimal> inputs, long seed) {
        BigDecimal amount = Amounts.positive(total, "amount");
        validateParticipants(participants);
        return switch (type) {
            case EQUAL -> equal(amount, participants, seed);
            case EXACT -> exact(amount, participants, requireInputs(participants, inputs));
            case PERCENTAGE -> percentage(amount, participants, requireInputs(participants, inputs));
            case SHARES -> weighted(amount, participants, requireInputs(participants, inputs));
        };
    }

    private static void validateParticipants(List<String> participants) {
        if (participants == null || participants.isEmpty()) {
            throw new FinanceRuleException(
                    "no-participants", "participants", "Choose at least one person to split with");
        }
        if (participants.size() > MAX_PARTICIPANTS) {
            throw new FinanceRuleException("too-many-participants", "participants", "Too many participants");
        }
        Set<String> seen = new HashSet<>();
        for (String p : participants) {
            if (p == null || !seen.add(p)) {
                throw new FinanceRuleException(
                        "duplicate-participant", "participants", "Each person can be in a split only once");
            }
        }
    }

    private static Map<String, BigDecimal> requireInputs(List<String> participants, Map<String, BigDecimal> inputs) {
        if (inputs == null) {
            throw new FinanceRuleException("split-values-required", "splits", "Enter a value for every participant");
        }
        if (!participants.containsAll(inputs.keySet())) {
            throw new FinanceRuleException(
                    "split-value-for-non-participant",
                    "splits",
                    "A split value was given for someone not in the split");
        }
        for (String p : participants) {
            BigDecimal v = inputs.get(p);
            if (v == null) {
                throw new FinanceRuleException(
                        "split-values-required", "splits", "Enter a value for every participant");
            }
            if (v.signum() < 0) {
                throw new FinanceRuleException("split-value-negative", "splits", "Split values cannot be negative");
            }
        }
        return inputs;
    }

    static Map<String, BigDecimal> equal(BigDecimal total, List<String> participants, long seed) {
        int n = participants.size();
        long minor = Amounts.toMinor(total);
        long base = minor / n;
        long leftover = minor - base * n; // 0 ≤ leftover < n
        int start = (int) Math.floorMod(seed, (long) n);
        Map<String, BigDecimal> shares = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            int distance = Math.floorMod(i - start, n); // position in the rotation starting at `start`
            shares.put(participants.get(i), Amounts.ofMinor(base + (distance < leftover ? 1 : 0)));
        }
        return shares;
    }

    static Map<String, BigDecimal> exact(BigDecimal total, List<String> participants, Map<String, BigDecimal> inputs) {
        Map<String, BigDecimal> shares = new LinkedHashMap<>();
        for (String p : participants) {
            BigDecimal v;
            try {
                v = Amounts.of(inputs.get(p));
            } catch (FinanceRuleException e) {
                throw new FinanceRuleException(e.code(), "splits", e.getMessage());
            }
            shares.put(p, v);
        }
        BigDecimal sum = Amounts.sum(shares.values());
        if (sum.compareTo(total) != 0) {
            throw new FinanceRuleException(
                    "split-sum-mismatch",
                    "splits",
                    "Amounts add up to " + sum.toPlainString() + ", not " + total.toPlainString());
        }
        return shares;
    }

    static Map<String, BigDecimal> percentage(
            BigDecimal total, List<String> participants, Map<String, BigDecimal> inputs) {
        BigDecimal sum = participants.stream().map(inputs::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(HUNDRED) != 0) {
            throw new FinanceRuleException(
                    "split-percent-mismatch", "splits", "Percentages add up to " + sum.toPlainString() + ", not 100");
        }
        return proportional(total, participants, inputs, HUNDRED);
    }

    static Map<String, BigDecimal> weighted(
            BigDecimal total, List<String> participants, Map<String, BigDecimal> inputs) {
        BigDecimal sum = participants.stream().map(inputs::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.signum() <= 0) {
            throw new FinanceRuleException("split-weights-zero", "splits", "At least one person needs a share");
        }
        return proportional(total, participants, inputs, sum);
    }

    /**
     * Largest-remainder method on paise: each share is rounded down, then the leftover paise go to the largest
     * fractional remainders (ties: participant order).
     */
    private static Map<String, BigDecimal> proportional(
            BigDecimal total, List<String> participants, Map<String, BigDecimal> weights, BigDecimal weightSum) {
        BigDecimal totalMinor = BigDecimal.valueOf(Amounts.toMinor(total));
        long allocated = 0;
        long[] floors = new long[participants.size()];
        BigDecimal[] remainders = new BigDecimal[participants.size()];
        for (int i = 0; i < participants.size(); i++) {
            BigDecimal exact = totalMinor.multiply(weights.get(participants.get(i)));
            BigDecimal[] qr = exact.divideAndRemainder(weightSum);
            floors[i] = qr[0].longValueExact();
            remainders[i] = qr[1];
            allocated += floors[i];
        }
        long leftover = Amounts.toMinor(total) - allocated;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < participants.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing((Integer i) -> remainders[i]).reversed().thenComparing(i -> i));
        for (int k = 0; k < leftover; k++) {
            floors[order.get(k)]++;
        }
        Map<String, BigDecimal> shares = new LinkedHashMap<>();
        for (int i = 0; i < participants.size(); i++) {
            shares.put(participants.get(i), Amounts.ofMinor(floors[i]));
        }
        return shares;
    }
}
