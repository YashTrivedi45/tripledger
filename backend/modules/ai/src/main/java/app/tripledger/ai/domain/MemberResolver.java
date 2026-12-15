package app.tripledger.ai.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns a name as written ("Kedar", "ravi bhai", "me", "Ankitbhai") into a member id, deterministically (§6.4). Never
 * invents a member: no match or more than one close match is reported so the app can ask.
 */
public final class MemberResolver {

    static final Set<String> SELF = Set.of(
            "i", "me", "my", "mine", "myself", "maine", "mai", "main", "mein", "mera", "meri", "mere", "mujhe", "khud",
            "self", "hum", "humne");

    static final double MIN_SIMILARITY = 0.92;
    static final double MIN_GAP = 0.05;

    /** Outcome of resolving one mention. */
    public sealed interface Resolution {

        record Found(String memberId) implements Resolution {}

        record Unknown(String mention) implements Resolution {}

        record Ambiguous(String mention, List<String> candidateIds) implements Resolution {}
    }

    private final List<RosterEntry> roster;
    private final String speakerId;

    public MemberResolver(List<RosterEntry> roster, String speakerId) {
        this.roster = List.copyOf(roster);
        this.speakerId = speakerId;
    }

    public static boolean isSelf(String mention) {
        String n = Text.normalize(mention);
        return SELF.contains(n);
    }

    public Resolution resolve(String mention) {
        String n = Text.normalize(mention);
        if (n.isEmpty()) {
            return new Resolution.Unknown(mention == null ? "" : mention);
        }
        if (SELF.contains(n) && speakerId != null) {
            return new Resolution.Found(speakerId);
        }
        // 1. exact display name, 2. exact alias
        List<String> exact = ids(e -> Text.normalize(e.displayName()).equals(n));
        if (exact.size() == 1) {
            return new Resolution.Found(exact.get(0));
        }
        List<String> alias =
                ids(e -> e.aliases().stream().anyMatch(a -> Text.normalize(a).equals(n)));
        if (exact.isEmpty() && alias.size() == 1) {
            return new Resolution.Found(alias.get(0));
        }
        if (exact.size() + alias.size() > 1) {
            return new Resolution.Ambiguous(mention, union(exact, alias));
        }
        // 3. tokens without honorifics: "Ravi" ~ "Ravi bhai", "ravibhai" ~ "Ravi bhai"
        List<String> mt = Text.nameTokens(mention).stream()
                .map(MemberResolver::stripSuffix)
                .toList();
        String joined = String.join("", mt);
        List<String> token = ids(e -> names(e).stream().anyMatch(name -> {
            List<String> nt = Text.nameTokens(name);
            return nt.containsAll(mt)
                    || String.join("", nt).equals(joined)
                    || stripSuffix(joined).equals(String.join("", nt));
        }));
        if (token.size() == 1) {
            return new Resolution.Found(token.get(0));
        }
        if (token.size() > 1) {
            return new Resolution.Ambiguous(mention, token);
        }
        // 4. spelling variants: Jaro-Winkler ≥ 0.92 with a clear winner
        record Score(String id, double s) {}
        List<Score> scores = new ArrayList<>();
        for (RosterEntry e : roster) {
            double best = 0;
            for (String name : names(e)) {
                List<String> nt = Text.nameTokens(name);
                best = Math.max(best, Text.jaroWinkler(joined, String.join("", nt)));
                for (String tok : nt) {
                    best = Math.max(best, Text.jaroWinkler(joined, tok));
                }
            }
            scores.add(new Score(e.id(), best));
        }
        scores.sort(Comparator.comparingDouble(Score::s).reversed());
        if (scores.isEmpty() || scores.get(0).s() < MIN_SIMILARITY) {
            return new Resolution.Unknown(mention);
        }
        double top = scores.get(0).s();
        double second = scores.size() > 1 ? scores.get(1).s() : 0;
        if (top - second >= MIN_GAP) {
            return new Resolution.Found(scores.get(0).id());
        }
        return new Resolution.Ambiguous(
                mention,
                scores.stream()
                        .filter(s -> s.s() >= MIN_SIMILARITY && top - s.s() < MIN_GAP)
                        .map(Score::id)
                        .toList());
    }

    private static final List<String> JOINED_HONORIFICS = List.of("bhaiya", "bhai", "ji", "bro");

    /** "Ankitbhai" / "ankitji" → "ankit". Only unmistakable suffixes: "Sharda" stays "Sharda". */
    private static String stripSuffix(String s) {
        for (String h : JOINED_HONORIFICS) {
            if (s.length() > h.length() + 2 && s.endsWith(h)) {
                return s.substring(0, s.length() - h.length());
            }
        }
        return s;
    }

    private static List<String> names(RosterEntry e) {
        List<String> n = new ArrayList<>();
        n.add(e.displayName());
        n.addAll(e.aliases());
        return n;
    }

    private List<String> ids(java.util.function.Predicate<RosterEntry> p) {
        return roster.stream().filter(p).map(RosterEntry::id).toList();
    }

    private static List<String> union(List<String> a, List<String> b) {
        Set<String> s = new LinkedHashSet<>(a);
        s.addAll(b);
        return List.copyOf(s);
    }
}
