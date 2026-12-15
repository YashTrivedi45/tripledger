package app.tripledger.ai.application;

import app.tripledger.ai.domain.Plan;
import app.tripledger.ai.domain.Rupees;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The chat text of assistant cards. The buttons come from the extraction itself (see the API). */
final class Cards {

    private Cards() {}

    /** One member's share of a proposed expense. */
    record Share(String memberId, BigDecimal amount) {}

    static String expense(
            Plan.ExpenseDraft d, List<Share> shares, Map<String, String> names, String currency, boolean check) {
        StringBuilder s = new StringBuilder();
        s.append(payers(d.sources(), names, currency))
                .append(" ")
                .append(Rupees.format(d.amount(), currency))
                .append(" for ")
                .append(d.description())
                .append(" (")
                .append(d.category().charAt(0))
                .append(d.category().substring(1).toLowerCase(java.util.Locale.ROOT))
                .append(")");
        s.append(", ").append(d.expenseDate()).append(".\n");
        boolean equal = shares.stream().map(Share::amount).distinct().count() == 1;
        if (equal && !shares.isEmpty()) {
            s.append("Split equally between ")
                    .append(join(
                            shares.stream().map(x -> name(names, x.memberId())).toList()))
                    .append(" (")
                    .append(Rupees.format(shares.get(0).amount(), currency))
                    .append(" each).");
        } else {
            s.append("Split: ")
                    .append(shares.stream()
                            .map(x -> name(names, x.memberId()) + " " + Rupees.format(x.amount(), currency))
                            .collect(Collectors.joining(", ")))
                    .append(".");
        }
        return finish(s, check);
    }

    static String contribution(Plan.ContributionDraft d, Map<String, String> names, String currency, boolean check) {
        StringBuilder s = new StringBuilder()
                .append(name(names, d.memberId()))
                .append(" put ")
                .append(Rupees.format(d.amount(), currency))
                .append(" into the common fund");
        if (!"OTHER".equals(d.method())) {
            s.append(" by ").append(d.method());
        }
        if (d.reference() != null) {
            s.append(" (ref ").append(d.reference()).append(")");
        }
        s.append(".");
        return finish(s, check);
    }

    static String cancelled(boolean openForm) {
        return openForm ? "Okay — opening the form so you can enter it yourself." : "Okay, I won't record that.";
    }

    static String rejected() {
        return "Okay, that proposal was not recorded.";
    }

    private static String finish(StringBuilder s, boolean check) {
        if (check) {
            s.append("\nI wasn't fully sure about this one — please check the details.");
        }
        return s.append("\nConfirm to record it, or edit or reject it.").toString();
    }

    private static String payers(List<Plan.Source> sources, Map<String, String> names, String currency) {
        if (sources.size() == 1) {
            Plan.Source only = sources.get(0);
            return only.memberId() == null ? "Paid from the common fund:" : name(names, only.memberId()) + " paid";
        }
        return join(sources.stream()
                        .map(x -> (x.memberId() == null ? "the fund" : name(names, x.memberId())) + " "
                                + Rupees.format(x.amount(), currency))
                        .toList())
                + " paid";
    }

    private static String name(Map<String, String> names, String id) {
        return names.getOrDefault(id, "someone");
    }

    private static String join(List<String> parts) {
        if (parts.size() <= 1) {
            return String.join("", parts);
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
    }
}
