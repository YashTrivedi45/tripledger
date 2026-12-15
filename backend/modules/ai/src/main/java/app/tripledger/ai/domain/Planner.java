package app.tripledger.ai.domain;

import app.tripledger.ai.domain.Intent.Ambiguity;
import app.tripledger.ai.domain.Intent.Funding;
import app.tripledger.ai.domain.MemberResolver.Resolution;
import app.tripledger.ai.domain.Plan.Ask;
import app.tripledger.ai.domain.Plan.Option;
import app.tripledger.ai.domain.Plan.Question;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides, deterministically, what to do with one intent (§6.1 steps 4–6 and the clarification rules of §6.5): which
 * members it means, whether the text supports the amount, whether the custodian paid from the fund or their own
 * pocket (Q1), whether the fund can cover it (Q3), whom it is split between, and whether it looks like a duplicate.
 * Whenever something is unclear it asks; it never guesses money facts.
 *
 * <p>Answers to earlier questions come in {@code answers}, keyed by {@link Question#key()}. Answering is repeated
 * planning with more facts, so it needs no further AI call.
 */
public final class Planner {

    public static final String CANCEL = "cancel";
    public static final String FORM = "form";
    public static final String KEY_AMOUNT = "amount";
    public static final String KEY_TYPE = "type";
    public static final String KEY_PAYER = "payer";
    public static final String KEY_FUNDING = "funding";
    public static final String KEY_FUND_SHORT = "fundShort";
    public static final String KEY_PARTICIPANTS = "participants";
    public static final String KEY_DUPLICATE = "duplicate";
    /** Prefix for "who is X?" answers: {@code member:<normalised mention>}. */
    public static final String KEY_MEMBER_PREFIX = "member:";

    private static final Set<TxType> RECORDABLE =
            Set.of(TxType.PERSONAL_EXPENSE, TxType.COMMON_FUND_CONTRIBUTION, TxType.COMMON_FUND_EXPENSE);
    private static final Set<String> CATEGORIES =
            Set.of("ACCOMMODATION", "FOOD", "TRANSPORT", "ACTIVITY", "SHOPPING", "FUEL", "TICKETS", "MISC");
    private static final Set<String> SPLIT_TYPES = Set.of("EQUAL", "EXACT", "PERCENTAGE", "SHARES");
    private static final Pattern REFERENCE = Pattern.compile("^[A-Za-z0-9 /_-]{4,40}$");
    private static final Duration DUPLICATE_WINDOW = Duration.ofHours(24);

    private final PlanContext ctx;
    private final MemberResolver resolver;
    private final Map<String, RosterEntry> byId = new LinkedHashMap<>();

    public Planner(PlanContext ctx) {
        this.ctx = ctx;
        this.resolver = new MemberResolver(ctx.roster(), ctx.speakerId());
        ctx.roster().forEach(r -> byId.put(r.id(), r));
    }

    /** Thrown internally to stop planning at the first open question. */
    private static final class NeedAnswer extends RuntimeException {

        final transient Plan plan;

        NeedAnswer(Plan plan) {
            super(null, null, false, false);
            this.plan = plan;
        }
    }

    public Plan plan(Intent intent, Map<String, String> answers) {
        Map<String, String> a = answers == null ? Map.of() : answers;
        if (a.containsValue(FORM)) {
            return new Plan.Cancelled(true);
        }
        if (a.containsValue(CANCEL)) {
            return new Plan.Cancelled(false);
        }
        try {
            return doPlan(intent, a);
        } catch (NeedAnswer n) {
            return n.plan;
        }
    }

    private Plan doPlan(Intent in, Map<String, String> a) {
        TxType type = type(in, a);
        if (type == TxType.NOT_FINANCIAL) {
            return new Plan.Unsupported("not-financial", null);
        }
        if (!RECORDABLE.contains(type)) {
            return unsupported(type);
        }
        if (type != TxType.PERSONAL_EXPENSE && !ctx.fundEnabled()) {
            return new Plan.Unsupported(
                    "fund-disabled",
                    "This group has no common fund, so nothing was recorded. An admin can turn it on.");
        }
        BigDecimal amount = amount(in, a);
        if (amount.compareTo(ctx.maxAmount()) > 0) {
            return new Plan.Unsupported(
                    "amount-too-large",
                    Rupees.format(amount, ctx.currency()) + " is above the limit for one entry. Use the form if it is"
                            + " right.");
        }
        boolean check = in.confidence() < ctx.confidenceThreshold();

        if (type == TxType.COMMON_FUND_CONTRIBUTION) {
            String member = payer(in, a);
            duplicateCheck(member, amount, null, true, a);
            return new Plan.Propose(
                    new Plan.ContributionDraft(member, amount, method(in.paymentMethod()), reference(in.reference())),
                    check);
        }

        String payer = null;
        if (type == TxType.PERSONAL_EXPENSE) {
            payer = payer(in, a);
            type = funding(in, a, payer, amount);
        }
        List<Plan.Source> sources =
                type == TxType.COMMON_FUND_EXPENSE ? fundSources(amount, a) : List.of(new Plan.Source(payer, amount));

        String splitType = splitType(in.splitType());
        Map<String, BigDecimal> values = splitValues(in, splitType, a);
        List<String> participants = participants(in, a, values);
        String description = description(in.description());
        duplicateCheck(type == TxType.COMMON_FUND_EXPENSE ? null : payer, amount, description, false, a);
        return new Plan.Propose(
                new Plan.ExpenseDraft(
                        sources,
                        amount,
                        category(in.category()),
                        description,
                        date(in.expenseDate()),
                        splitType,
                        participants,
                        splitType.equals("EQUAL") ? Map.of() : values),
                check);
    }

    // ---- type --------------------------------------------------------------------------------------------------

    private TxType type(Intent in, Map<String, String> a) {
        String answer = a.get(KEY_TYPE);
        if (answer != null) {
            try {
                return TxType.valueOf(answer);
            } catch (IllegalArgumentException e) {
                // fall through and ask again
            }
        }
        if (in.type() == TxType.NOT_FINANCIAL) {
            return TxType.NOT_FINANCIAL;
        }
        if (in.ambiguities().contains(Ambiguity.TYPE_UNCLEAR)) {
            List<Option> options = new ArrayList<>();
            if (ctx.fundEnabled()) {
                options.add(new Option("Money into the common fund", TxType.COMMON_FUND_CONTRIBUTION.name()));
            }
            options.add(new Option("Paid for something for the group", TxType.PERSONAL_EXPENSE.name()));
            options.add(new Option("Paid someone back", TxType.REIMBURSEMENT.name()));
            options.add(new Option("Don't record", CANCEL));
            throw ask(KEY_TYPE, "What was this money for?", options, false);
        }
        return in.type();
    }

    private static Plan unsupported(TxType type) {
        return switch (type) {
            case REIMBURSEMENT, SETTLEMENT_PAYMENT, PAYMENT_CONFIRMATION ->
                new Plan.Unsupported(
                        "settlement-not-available",
                        "Paying people back is part of settle-up, which isn't available yet. Nothing was recorded.");
            case REFUND ->
                new Plan.Unsupported(
                        "refund-not-available",
                        "Refunds can't be recorded from chat yet. Ask an admin to correct the original expense.");
            case CONTRIBUTION_TARGET ->
                new Plan.Unsupported(
                        "target-not-recorded",
                        "Contribution targets are set in the group settings, not recorded as money.");
            default -> new Plan.Unsupported("not-recordable", null);
        };
    }

    // ---- amount ------------------------------------------------------------------------------------------------

    private BigDecimal amount(Intent in, Map<String, String> a) {
        String answer = a.get(KEY_AMOUNT);
        if (answer != null) {
            Optional<BigDecimal> v = money(answer);
            if (v.isPresent()) {
                return v.get();
            }
        }
        Optional<BigDecimal> v = money(in.amount());
        if (v.isPresent()
                && !in.ambiguities().contains(Ambiguity.AMOUNT_UNCLEAR)
                && AmountParser.supports(ctx.text(), v.get())) {
            return v.get();
        }
        List<Option> options = new ArrayList<>();
        for (BigDecimal c : AmountParser.candidates(ctx.text())) {
            options.add(new Option(Rupees.format(c, ctx.currency()), c.toPlainString()));
        }
        options.add(new Option("Don't record", CANCEL));
        throw ask(KEY_AMOUNT, "How much was it?", options, true);
    }

    /** A positive amount with at most two decimals ("1250", "1,250.50", "₹1250"); empty otherwise. */
    public static Optional<BigDecimal> money(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String s = raw.replaceAll("[,\\s₹]", "").replaceFirst("(?i)^rs\\.?", "");
        if (!s.matches("\\d+(\\.\\d{1,2})?")) {
            return Optional.empty();
        }
        BigDecimal v = new BigDecimal(s);
        return v.signum() > 0 ? Optional.of(v.setScale(2, RoundingMode.UNNECESSARY)) : Optional.empty();
    }

    // ---- people ------------------------------------------------------------------------------------------------

    private String payer(Intent in, Map<String, String> a) {
        String answered = a.get(KEY_PAYER);
        if (answered != null && byId.containsKey(answered)) {
            return answered;
        }
        String mention = in.payerMention();
        if (in.payerIsSpeaker() && (mention == null || MemberResolver.isSelf(mention))) {
            if (ctx.speakerId() != null && byId.containsKey(ctx.speakerId())) {
                return ctx.speakerId();
            }
        }
        if (mention != null && !mention.isBlank() && !in.ambiguities().contains(Ambiguity.PAYER_UNCLEAR)) {
            return member(mention, a, "Who is %s?");
        }
        throw ask(KEY_PAYER, "Who paid?", memberOptions(activeIds()), false);
    }

    /** Resolves a written name, or asks "Who is X?" with the likely members. */
    private String member(String mention, Map<String, String> a, String question) {
        String key = KEY_MEMBER_PREFIX + Text.normalize(mention);
        String answered = a.get(key);
        if (answered != null && byId.containsKey(answered)) {
            return answered;
        }
        Resolution r = resolver.resolve(mention);
        if (r instanceof Resolution.Found f) {
            return f.memberId();
        }
        List<String> candidates = r instanceof Resolution.Ambiguous amb ? amb.candidateIds() : activeIds();
        throw ask(key, String.format(Locale.ROOT, question, mention.strip()), memberOptions(candidates), false);
    }

    private List<String> activeIds() {
        return ctx.roster().stream()
                .filter(RosterEntry::active)
                .map(RosterEntry::id)
                .toList();
    }

    private List<Option> memberOptions(List<String> ids) {
        List<Option> out = new ArrayList<>();
        for (String id : ids) {
            RosterEntry e = byId.get(id);
            if (e != null) {
                out.add(new Option(e.displayName(), id));
            }
        }
        out.add(new Option("Don't record", CANCEL));
        return out;
    }

    private String name(String id) {
        RosterEntry e = byId.get(id);
        return e == null ? "someone" : e.displayName();
    }

    // ---- fund ----------------------------------------------------------------------------------------------------

    /** Q1: the fund holder paying could mean fund money or their own. Ask unless the message says which. */
    private TxType funding(Intent in, Map<String, String> a, String payer, BigDecimal amount) {
        String answer = a.get(KEY_FUNDING);
        Funding f = answer != null ? parseFunding(answer) : in.funding();
        if (in.ambiguities().contains(Ambiguity.FUNDING_UNCLEAR) && answer == null) {
            f = Funding.UNSPECIFIED;
        }
        if (f == Funding.FUND && ctx.fundEnabled()) {
            return TxType.COMMON_FUND_EXPENSE;
        }
        boolean custodianPaid = payer != null && payer.equals(ctx.custodianId());
        if (f == Funding.UNSPECIFIED
                && custodianPaid
                && ctx.fundEnabled()
                && ctx.fundBalance().compareTo(amount) >= 0) {
            String who = name(payer);
            throw ask(
                    KEY_FUNDING,
                    "Was this paid from the common fund or " + who + "'s own money?",
                    List.of(
                            new Option("Common fund", Funding.FUND.name()),
                            new Option(who + "'s own money", Funding.PERSONAL.name()),
                            new Option("Don't record", CANCEL)),
                    false);
        }
        return TxType.PERSONAL_EXPENSE;
    }

    private static Funding parseFunding(String s) {
        try {
            return Funding.valueOf(s);
        } catch (IllegalArgumentException e) {
            return Funding.UNSPECIFIED;
        }
    }

    /** Q3: the fund never goes negative. If it is short, offer that the fund holder pays the rest. */
    private List<Plan.Source> fundSources(BigDecimal amount, Map<String, String> a) {
        BigDecimal balance = ctx.fundBalance().setScale(2, RoundingMode.UNNECESSARY);
        if (balance.compareTo(amount) >= 0) {
            return List.of(new Plan.Source(null, amount));
        }
        String custodian = ctx.custodianId();
        if (custodian == null) {
            throw new NeedAnswer(new Plan.Unsupported(
                    "fund-insufficient",
                    "The fund has only " + Rupees.format(balance, ctx.currency()) + " and no one holds it."));
        }
        BigDecimal rest = amount.subtract(balance);
        if ("split".equals(a.get(KEY_FUND_SHORT))) {
            return balance.signum() > 0
                    ? List.of(new Plan.Source(null, balance), new Plan.Source(custodian, rest))
                    : List.of(new Plan.Source(custodian, amount));
        }
        String who = name(custodian);
        throw ask(
                KEY_FUND_SHORT,
                "The fund has only " + Rupees.format(balance, ctx.currency()) + ". Did " + who + " pay the other "
                        + Rupees.format(rest, ctx.currency()) + " personally?",
                List.of(new Option("Yes, " + who + " paid the rest", "split"), new Option("Don't record", CANCEL)),
                false);
    }

    // ---- split ---------------------------------------------------------------------------------------------------

    private static String splitType(String raw) {
        String s = raw == null ? "" : raw.toUpperCase(Locale.ROOT);
        return SPLIT_TYPES.contains(s) ? s : "EQUAL";
    }

    private Map<String, BigDecimal> splitValues(Intent in, String splitType, Map<String, String> a) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (splitType.equals("EQUAL")) {
            return out;
        }
        for (Intent.SplitValue v : in.splitValues()) {
            String id = member(v.mention(), a, "Who is %s?");
            BigDecimal value = decimal(v.value());
            if (value == null) {
                throw new NeedAnswer(new Plan.Unsupported(
                        "split-unclear", "I couldn't read how to split it. Please use the expense form."));
            }
            out.merge(id, value, BigDecimal::add);
        }
        if (out.isEmpty()) {
            throw new NeedAnswer(new Plan.Unsupported(
                    "split-unclear", "I couldn't read how to split it. Please use the expense form."));
        }
        return out;
    }

    private static BigDecimal decimal(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("[,\\s₹%]", "");
        return s.matches("\\d+(\\.\\d{1,2})?") ? new BigDecimal(s) : null;
    }

    private List<String> participants(Intent in, Map<String, String> a, Map<String, BigDecimal> values) {
        if (!values.isEmpty()) {
            // Exact amounts, percentages or shares name everyone involved.
            return List.copyOf(values.keySet());
        }
        List<String> active = activeIds();
        if ("ALL".equals(a.get(KEY_PARTICIPANTS))) {
            return active;
        }
        boolean unclear = in.ambiguities().contains(Ambiguity.PARTICIPANTS_UNCLEAR);
        Set<String> out = new LinkedHashSet<>();
        switch (unclear ? Intent.ParticipantsMode.UNSPECIFIED : in.participantsMode()) {
            case ALL_ACTIVE -> out.addAll(active);
            case LISTED -> {
                for (String m : in.participantMentions()) {
                    out.add(member(m, a, "Who is %s?"));
                }
            }
            case ALL_EXCEPT -> {
                out.addAll(active);
                for (String m : in.participantMentions()) {
                    out.remove(member(m, a, "Who is %s?"));
                }
            }
            case UNSPECIFIED -> {
                // asked below
            }
        }
        if (!out.isEmpty()) {
            return List.copyOf(out);
        }
        throw ask(
                KEY_PARTICIPANTS,
                "Split it equally between all " + active.size() + " members?",
                List.of(
                        new Option("Yes, all " + active.size(), "ALL"),
                        new Option("Choose people in the form", FORM),
                        new Option("Don't record", CANCEL)),
                false);
    }

    // ---- duplicates --------------------------------------------------------------------------------------------

    private void duplicateCheck(
            String payer, BigDecimal amount, String description, boolean contribution, Map<String, String> a) {
        if ("record".equals(a.get(KEY_DUPLICATE))) {
            return;
        }
        for (PlanContext.RecentItem r : ctx.recent()) {
            boolean samePayer = payer == null ? r.payerId() == null : payer.equals(r.payerId());
            boolean recent = Duration.between(r.createdAt(), ctx.now()).compareTo(DUPLICATE_WINDOW) <= 0;
            if (r.contribution() != contribution
                    || !samePayer
                    || !recent
                    || r.amount().compareTo(amount) != 0) {
                continue;
            }
            if (!contribution && !similar(description, r.description())) {
                continue;
            }
            String what = contribution
                    ? Rupees.format(amount, ctx.currency()) + " from " + name(payer)
                    : "\"" + r.description() + "\" (" + Rupees.format(amount, ctx.currency()) + ")";
            throw ask(
                    KEY_DUPLICATE,
                    "Looks like " + what + " was already recorded " + ago(r) + ". Record it again?",
                    List.of(new Option("Yes, it's a new one", "record"), new Option("No, it's the same", CANCEL)),
                    false);
        }
    }

    private static boolean similar(String a, String b) {
        String x = Text.normalize(a);
        String y = Text.normalize(b);
        if (x.isEmpty() || y.isEmpty() || x.equals("expense") || y.equals("expense")) {
            return true;
        }
        if (x.contains(y) || y.contains(x)) {
            return true;
        }
        return Text.jaroWinkler(x, y) >= 0.85;
    }

    private String ago(PlanContext.RecentItem r) {
        long minutes = Math.max(1, Duration.between(r.createdAt(), ctx.now()).toMinutes());
        if (minutes < 60) {
            return minutes + (minutes == 1 ? " minute ago" : " minutes ago");
        }
        long hours = minutes / 60;
        return hours + (hours == 1 ? " hour ago" : " hours ago");
    }

    // ---- details -------------------------------------------------------------------------------------------------

    private static String category(String raw) {
        String c = raw == null ? "" : raw.toUpperCase(Locale.ROOT);
        return CATEGORIES.contains(c) ? c : "MISC";
    }

    private static String description(String raw) {
        String d = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (d.isEmpty()) {
            return "Expense";
        }
        return d.length() > 200 ? d.substring(0, 200) : d;
    }

    private LocalDate date(String raw) {
        if (raw == null || raw.isBlank()) {
            return ctx.today();
        }
        try {
            LocalDate d = LocalDate.parse(raw.strip());
            // Out-of-range dates from the model are not trusted: today instead (the card shows the date).
            if (d.isAfter(ctx.today()) || d.isBefore(ctx.today().minusDays(60))) {
                return ctx.today();
            }
            return d;
        } catch (DateTimeParseException e) {
            return ctx.today();
        }
    }

    private static String method(String raw) {
        String m = raw == null ? "" : raw.toUpperCase(Locale.ROOT);
        return switch (m) {
            case "UPI", "CASH", "BANK" -> m;
            default -> "OTHER";
        };
    }

    private static String reference(String raw) {
        if (raw == null) {
            return null;
        }
        String r = raw.strip();
        return REFERENCE.matcher(r).matches() ? r : null;
    }

    private static NeedAnswer ask(String key, String text, List<Option> options, boolean freeText) {
        return new NeedAnswer(new Ask(new Question(key, text, options, freeText)));
    }
}
