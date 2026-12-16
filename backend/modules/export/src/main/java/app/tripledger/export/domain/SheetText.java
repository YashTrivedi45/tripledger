package app.tripledger.export.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Text rules for the workbook: unique member labels, exact-match criteria for SUMIFS, Excel limits. */
public final class SheetText {

    /** Excel's limit for one cell's text. */
    public static final int MAX_CELL = 32_767;

    /** The label used where money comes from the common fund rather than a member. */
    public static final String FUND = "[Common fund]";

    private SheetText() {}

    /**
     * A SUMIFS criterion that matches {@code value} exactly: a leading "=" so text like ">5" is not read as a
     * comparison, and ~ * ? escaped so they are not wildcards. (Matching is case-insensitive, as in Excel.)
     */
    public static String exact(String value) {
        return "=" + value.replace("~", "~~").replace("*", "~*").replace("?", "~?");
    }

    /**
     * Labels for members, in order, unique ignoring case (as Excel compares) and never equal to {@link #FUND}: a
     * repeated name gets " (2)", " (3)"…
     */
    public static List<String> uniqueLabels(List<String> names) {
        Set<String> taken = new HashSet<>();
        taken.add(FUND.toLowerCase(Locale.ROOT));
        List<String> out = new ArrayList<>(names.size());
        for (String raw : names) {
            String base = raw == null || raw.isBlank() ? "Member" : raw.strip();
            String label = base;
            for (int i = 2; taken.contains(label.toLowerCase(Locale.ROOT)); i++) {
                label = base + " (" + i + ")";
            }
            taken.add(label.toLowerCase(Locale.ROOT));
            out.add(label);
        }
        return out;
    }

    /** Text that fits in one cell. */
    public static String cell(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= MAX_CELL ? s : s.substring(0, MAX_CELL - 1) + "…";
    }

    /** A file name for the download: the group's name in safe ASCII, and the date. */
    public static String fileName(String groupName, String date) {
        String safe = groupName == null
                ? ""
                : groupName.replaceAll("[^A-Za-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (safe.isEmpty()) {
            safe = "trip";
        }
        if (safe.length() > 40) {
            safe = safe.substring(0, 40);
        }
        return "TripLedger-" + safe + "-" + date + ".xlsx";
    }
}
