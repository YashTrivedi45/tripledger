package app.tripledger.group.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Member display names and aliases. Names must be unique within a group, compared case- and accent-insensitively,
 * because the AI resolves chat mentions ("Ravi bhai paid...") against them.
 */
public final class MemberNames {

    public static final int MAX_LENGTH = 40;
    public static final int MAX_ALIASES = 10;

    private MemberNames() {}

    /** Collapses whitespace; returns {@code null} if empty or too long. */
    public static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.strip().replaceAll("\\s+", " ");
        return name.isEmpty() || name.length() > MAX_LENGTH ? null : name;
    }

    /** A member name derived from a profile name (which may be longer): cleaned and cut to fit. */
    public static String fromProfile(String profileName) {
        if (profileName == null) {
            return null;
        }
        String name = profileName.strip().replaceAll("\\s+", " ");
        return clean(name.length() > MAX_LENGTH ? name.substring(0, MAX_LENGTH) : name);
    }

    /** Comparison key: lower-case, accents removed, single spaces. */
    public static String key(String name) {
        String cleaned = clean(name);
        if (cleaned == null) {
            return null;
        }
        return Normalizer.normalize(cleaned, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }

    /** Cleans aliases, drops blanks and duplicates (and the display name itself); null if any alias is invalid. */
    public static List<String> cleanAliases(List<String> aliases, String displayName) {
        if (aliases == null) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        String nameKey = key(displayName);
        List<String> result = new ArrayList<>();
        for (String a : aliases) {
            if (a == null || a.isBlank()) {
                continue;
            }
            String cleaned = clean(a);
            if (cleaned == null) {
                return null;
            }
            String k = key(cleaned);
            if (!k.equals(nameKey) && seen.add(k)) {
                result.add(cleaned);
            }
        }
        return result.size() > MAX_ALIASES ? null : List.copyOf(result);
    }
}
