package app.tripledger.ai.domain;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Text normalisation shared by the prefilter, the amount parser and member resolution. */
public final class Text {

    /** Words that address or describe a person without being part of their name ("Ravi bhai", "Kedar ji"). */
    static final Set<String> HONORIFICS =
            Set.of("bhai", "bhaiya", "bhaya", "bro", "ji", "sir", "da", "anna", "dada", "didi", "ben", "bhabhi");

    private Text() {}

    /** Lower case, accents removed, anything but letters, digits and spaces turned into spaces, spaces collapsed. */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{Nd} ]+", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    static List<String> tokens(String s) {
        String n = normalize(s);
        return n.isEmpty() ? List.of() : Arrays.asList(n.split(" "));
    }

    /** Name tokens without honorifics: "Ravi bhai" → [ravi]. */
    static List<String> nameTokens(String s) {
        List<String> t = tokens(s).stream().filter(x -> !HONORIFICS.contains(x)).toList();
        return t.isEmpty() ? tokens(s) : t;
    }

    /** Jaro-Winkler similarity in [0, 1]. */
    static double jaroWinkler(String a, String b) {
        if (a.equals(b)) {
            return 1.0;
        }
        int la = a.length();
        int lb = b.length();
        if (la == 0 || lb == 0) {
            return 0.0;
        }
        int range = Math.max(0, Math.max(la, lb) / 2 - 1);
        boolean[] ma = new boolean[la];
        boolean[] mb = new boolean[lb];
        int matches = 0;
        for (int i = 0; i < la; i++) {
            int lo = Math.max(0, i - range);
            int hi = Math.min(lb - 1, i + range);
            for (int j = lo; j <= hi; j++) {
                if (!mb[j] && a.charAt(i) == b.charAt(j)) {
                    ma[i] = true;
                    mb[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0.0;
        }
        int t = 0;
        int k = 0;
        for (int i = 0; i < la; i++) {
            if (ma[i]) {
                while (!mb[k]) {
                    k++;
                }
                if (a.charAt(i) != b.charAt(k)) {
                    t++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / la + m / lb + (m - t / 2.0) / m) / 3.0;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(la, lb)) && a.charAt(i) == b.charAt(i); i++) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
