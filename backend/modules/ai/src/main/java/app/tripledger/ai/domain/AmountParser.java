package app.tripledger.ai.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the amounts a message actually states, so a model's amount can be checked against the text (§6.3): "5000",
 * "5,000", "₹1,50,000", "5k", "1.5 lakh", "2 hazaar", "do hazaar", "dedh sau", "five thousand". Amounts the text
 * does not support are never proposed; the member is asked instead.
 */
public final class AmountParser {

    private static final Pattern NUMBER = Pattern.compile(
            "(?<!\\d)(?<!\\d\\.)(\\d{1,3}(?:,\\d{2,3})+|\\d+)(?:\\.(\\d+))?\\s*(k|K|lakhs?|lacs?|lakh|l|L|cr|crores?|hazaa?r|hajaa?r|thousand|sau|hundred)?(?![\\p{L}\\d])",
            Pattern.UNICODE_CHARACTER_CLASS);

    private static final Map<String, BigDecimal> MULTIPLIERS = Map.ofEntries(
            Map.entry("k", BigDecimal.valueOf(1_000)),
            Map.entry("thousand", BigDecimal.valueOf(1_000)),
            Map.entry("hazar", BigDecimal.valueOf(1_000)),
            Map.entry("hazaar", BigDecimal.valueOf(1_000)),
            Map.entry("hajar", BigDecimal.valueOf(1_000)),
            Map.entry("hajaar", BigDecimal.valueOf(1_000)),
            Map.entry("sau", BigDecimal.valueOf(100)),
            Map.entry("hundred", BigDecimal.valueOf(100)),
            Map.entry("l", BigDecimal.valueOf(100_000)),
            Map.entry("lakh", BigDecimal.valueOf(100_000)),
            Map.entry("lakhs", BigDecimal.valueOf(100_000)),
            Map.entry("lac", BigDecimal.valueOf(100_000)),
            Map.entry("lacs", BigDecimal.valueOf(100_000)),
            Map.entry("cr", BigDecimal.valueOf(10_000_000)),
            Map.entry("crore", BigDecimal.valueOf(10_000_000)),
            Map.entry("crores", BigDecimal.valueOf(10_000_000)));

    private static final Map<String, BigDecimal> WORDS = Map.ofEntries(
            Map.entry("one", BigDecimal.ONE),
            Map.entry("two", BigDecimal.valueOf(2)),
            Map.entry("three", BigDecimal.valueOf(3)),
            Map.entry("four", BigDecimal.valueOf(4)),
            Map.entry("five", BigDecimal.valueOf(5)),
            Map.entry("six", BigDecimal.valueOf(6)),
            Map.entry("seven", BigDecimal.valueOf(7)),
            Map.entry("eight", BigDecimal.valueOf(8)),
            Map.entry("nine", BigDecimal.valueOf(9)),
            Map.entry("ten", BigDecimal.TEN),
            Map.entry("twenty", BigDecimal.valueOf(20)),
            Map.entry("fifty", BigDecimal.valueOf(50)),
            Map.entry("ek", BigDecimal.ONE),
            Map.entry("do", BigDecimal.valueOf(2)),
            Map.entry("teen", BigDecimal.valueOf(3)),
            Map.entry("char", BigDecimal.valueOf(4)),
            Map.entry("chaar", BigDecimal.valueOf(4)),
            Map.entry("paanch", BigDecimal.valueOf(5)),
            Map.entry("panch", BigDecimal.valueOf(5)),
            Map.entry("chhe", BigDecimal.valueOf(6)),
            Map.entry("che", BigDecimal.valueOf(6)),
            Map.entry("saat", BigDecimal.valueOf(7)),
            Map.entry("aath", BigDecimal.valueOf(8)),
            Map.entry("nau", BigDecimal.valueOf(9)),
            Map.entry("das", BigDecimal.TEN),
            Map.entry("bees", BigDecimal.valueOf(20)),
            Map.entry("pachas", BigDecimal.valueOf(50)),
            Map.entry("dedh", new BigDecimal("1.5")),
            Map.entry("dhai", new BigDecimal("2.5")),
            Map.entry("adhai", new BigDecimal("2.5")));

    private static final Set<String> WORD_MULTIPLIERS =
            Set.of("thousand", "hundred", "hazar", "hazaar", "hajar", "hajaar", "sau", "lakh", "lakhs", "lac");

    private AmountParser() {}

    /** "hazaar", "lakh", "thousand"...: words that make a nearby number an amount. */
    static boolean isNumberWord(String token) {
        return WORD_MULTIPLIERS.contains(token);
    }

    /** Every amount stated in the text, in order of appearance, without duplicates. Scale 2. */
    public static List<BigDecimal> amounts(String text) {
        Set<BigDecimal> out = new LinkedHashSet<>();
        if (text == null) {
            return List.of();
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            BigDecimal v = new BigDecimal(m.group(1).replace(",", "") + (m.group(2) == null ? "" : "." + m.group(2)));
            String suffix = m.group(3);
            if (suffix != null) {
                v = v.multiply(MULTIPLIERS.getOrDefault(suffix.toLowerCase(), BigDecimal.ONE));
            }
            add(out, v);
        }
        // Spelled-out amounts: "do hazaar", "dedh sau", "five thousand", "sadhe teen hazaar".
        List<String> t = Text.tokens(text);
        for (int i = 0; i < t.size(); i++) {
            String w = t.get(i);
            if (!WORD_MULTIPLIERS.contains(w) || i == 0) {
                continue;
            }
            BigDecimal mult = MULTIPLIERS.get(w.equals("lakhs") ? "lakh" : w);
            String prev = t.get(i - 1);
            BigDecimal base = WORDS.get(prev);
            if (base == null) {
                continue;
            }
            if (i >= 2 && t.get(i - 2).equals("sadhe")) {
                base = base.add(new BigDecimal("0.5"));
            }
            add(out, base.multiply(mult));
        }
        return List.copyOf(out);
    }

    private static void add(Set<BigDecimal> out, BigDecimal v) {
        if (v.signum() > 0 && v.stripTrailingZeros().scale() <= 2) {
            out.add(v.setScale(2, RoundingMode.UNNECESSARY));
        }
    }

    /**
     * True if the text states this amount: one of its numbers, or the sum of all of them ("1000 + 500 = 1500" style
     * messages, or "500 for petrol and 300 for toll" summarised as one expense).
     */
    public static boolean supports(String text, BigDecimal amount) {
        if (amount == null) {
            return false;
        }
        List<BigDecimal> found = amounts(text);
        for (BigDecimal v : found) {
            if (v.compareTo(amount) == 0) {
                return true;
            }
        }
        if (found.size() > 1) {
            BigDecimal sum = found.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            return sum.compareTo(amount) == 0;
        }
        return false;
    }

    /** Candidate amounts to offer when the model's amount is missing or unsupported. */
    public static List<BigDecimal> candidates(String text) {
        List<BigDecimal> found = new ArrayList<>(amounts(text));
        return found.size() > 6 ? found.subList(0, 6) : found;
    }
}
