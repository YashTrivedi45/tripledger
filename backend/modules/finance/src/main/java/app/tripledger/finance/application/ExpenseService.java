package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ExpenseCategory;
import app.tripledger.finance.domain.ExpenseStatus;
import app.tripledger.finance.domain.FinanceRuleException;
import app.tripledger.finance.domain.FundingSource;
import app.tripledger.finance.domain.Journal;
import app.tripledger.finance.domain.PostingRules;
import app.tripledger.finance.domain.SplitCalculator;
import app.tripledger.finance.domain.SplitType;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import app.tripledger.platform.outbox.Recipients;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Expenses entered by hand (and, from Phase 6, proposed by the AI through the same methods). Only confirmation posts
 * a journal; a proposal never touches balances.
 */
@ApplicationScoped
public class ExpenseService {

    public static final int DESCRIPTION_MAX = 200;
    public static final int REASON_MAX = 300;

    /**
     * clientRef prefix of expenses created from an assistant proposal a person confirmed in chat; they are stored with
     * channel {@code AI_CHAT} so the record shows where it came from.
     */
    public static final String ASSISTANT_REF_PREFIX = "ai-";

    private final ExpenseRepository expenses;
    private final LedgerPoster poster;
    private final LedgerRepository ledger;
    private final MemberService members;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;
    private final BigDecimal maxAmount;

    ExpenseService(
            ExpenseRepository expenses,
            LedgerPoster poster,
            LedgerRepository ledger,
            MemberService members,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock,
            @ConfigProperty(name = "tripledger.finance.max-amount", defaultValue = "1000000") BigDecimal maxAmount) {
        this.expenses = expenses;
        this.poster = poster;
        this.ledger = ledger;
        this.members = members;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
        this.maxAmount = maxAmount;
    }

    /** A payer as entered: {@code type} MEMBER (with memberId) or FUND. */
    public record SourceInput(String type, String memberId, BigDecimal amount) {}

    public record ExpenseInput(
            String clientRef,
            List<SourceInput> fundingSources,
            BigDecimal amount,
            String category,
            String description,
            LocalDate expenseDate,
            String splitType,
            /** null: everyone currently active (or the members in splitValues). */
            List<String> participantIds,
            Map<String, BigDecimal> splitValues) {}

    /** The validated, computed expense before it is stored. */
    public record Draft(
            List<Expense.Source> sources,
            BigDecimal amount,
            ExpenseCategory category,
            String description,
            LocalDate expenseDate,
            SplitType splitType,
            Map<String, BigDecimal> splitValues,
            List<Expense.Share> splits) {}

    /** What the caller can do next with this expense: CONFIRM, REJECT, CORRECT, REVERSE. */
    public record Outcome(Expense expense, Roster roster, List<ObjectId> awaiting, List<String> actions) {}

    // ---- queries -------------------------------------------------------------------------------------------------

    public Roster roster(MemberContext ctx) {
        return new Roster(members.roster(ctx));
    }

    public Outcome get(MemberContext ctx, String rawId) {
        Expense e = find(ctx, rawId);
        return outcome(ctx, roster(ctx), e);
    }

    public List<Expense> list(MemberContext ctx, ExpenseRepository.Filter filter) {
        return expenses.list(ctx.groupId(), filter, 500);
    }

    /** Every expense in every status (for the export and dashboards), newest first. */
    public List<Expense> all(MemberContext ctx) {
        return expenses.list(ctx.groupId(), new ExpenseRepository.Filter(null, null, null, null, null), 100_000);
    }

    public Outcome describe(MemberContext ctx, Roster roster, Expense e) {
        return outcome(ctx, roster, e);
    }

    /** Computes the split without saving anything (the form shows it live). */
    public Draft preview(MemberContext ctx, ExpenseInput in) {
        return draft(ctx, roster(ctx), in, seed(in.clientRef(), null));
    }

    // ---- commands ------------------------------------------------------------------------------------------------

    @MongoTransactional
    public Outcome create(MemberContext ctx, ExpenseInput in) {
        FinancePolicy.requireWritable(ctx);
        Roster roster = roster(ctx);
        String clientRef = cleanClientRef(in.clientRef());
        if (clientRef != null) {
            Optional<Expense> existing = expenses.findByClientRef(ctx.groupId(), clientRef);
            if (existing.isPresent()) {
                return replay(ctx, roster, existing.get());
            }
        }
        return insertNew(ctx, roster, in, clientRef, null);
    }

    @MongoTransactional
    public Outcome confirm(MemberContext ctx, String rawId) {
        FinancePolicy.requireWritable(ctx);
        Roster roster = roster(ctx);
        Expense e = find(ctx, rawId);
        if (e.status() == ExpenseStatus.CONFIRMED) {
            return outcome(ctx, roster, e); // already done (e.g. a retried tap)
        }
        requireStatus(e, ExpenseStatus.PROPOSED);
        if (!FinancePolicy.canConfirmExpense(ctx, e.fundingSources())) {
            throw ApiException.forbidden(confirmHint(ctx, roster, e));
        }
        requireFundEnabled(ctx, e.fundingSources());
        Expense confirmed = post(ctx, e, null);
        auditAndPublish(ctx, roster, confirmed, "EXPENSE_CONFIRMED", FinanceEvents.EXPENSE_CONFIRMED, null);
        return outcome(ctx, roster, confirmed);
    }

    @MongoTransactional
    public Outcome reject(MemberContext ctx, String rawId, String reason) {
        FinancePolicy.requireWritable(ctx);
        Roster roster = roster(ctx);
        Expense e = find(ctx, rawId);
        if (e.status() == ExpenseStatus.REJECTED) {
            return outcome(ctx, roster, e);
        }
        requireStatus(e, ExpenseStatus.PROPOSED);
        boolean author = ctx.memberId().equals(e.proposedByMemberId());
        if (!author && !FinancePolicy.canConfirmExpense(ctx, e.fundingSources())) {
            throw ApiException.forbidden("Only the payer, an admin or the person who added it can reject this");
        }
        Expense rejected = save(close(e, ExpenseStatus.REJECTED, ctx, optionalReason(reason), null));
        auditAndPublish(ctx, roster, rejected, "EXPENSE_REJECTED", FinanceEvents.EXPENSE_REJECTED, null);
        return outcome(ctx, roster, rejected);
    }

    /** Voids a confirmed expense (admin): a reversal journal cancels it exactly. */
    @MongoTransactional
    public Outcome reverse(MemberContext ctx, String rawId, String reason) {
        FinancePolicy.requireWritable(ctx);
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can cancel a confirmed expense");
        }
        Roster roster = roster(ctx);
        Expense e = find(ctx, rawId);
        if (e.status() == ExpenseStatus.REVERSED) {
            return outcome(ctx, roster, e);
        }
        requireStatus(e, ExpenseStatus.CONFIRMED);
        String why = requiredReason(reason);
        postReversal(ctx, e, "Cancelled: " + e.description());
        Expense reversed = save(close(e, ExpenseStatus.REVERSED, ctx, why, null));
        auditAndPublish(ctx, roster, reversed, "EXPENSE_REVERSED", FinanceEvents.EXPENSE_REVERSED, null);
        return outcome(ctx, roster, reversed);
    }

    /**
     * Replaces an expense with a corrected version (Q9). A confirmed expense is reversed and the new version posted in
     * the same transaction, so balances never show both or neither.
     */
    @MongoTransactional
    public Outcome correct(MemberContext ctx, String rawId, ExpenseInput in, String reason) {
        FinancePolicy.requireWritable(ctx);
        Roster roster = roster(ctx);
        Expense old = find(ctx, rawId);
        String why = requiredReason(reason);
        if (old.status() == ExpenseStatus.SUPERSEDED && old.supersededByExpenseId() != null) {
            throw FinanceErrors.conflict(
                    "already-corrected", "This expense was already corrected; edit the new version");
        }
        if (old.status() != ExpenseStatus.PROPOSED && old.status() != ExpenseStatus.CONFIRMED) {
            throw FinanceErrors.conflict("not-editable", "Only pending or confirmed expenses can be corrected");
        }
        String clientRef = cleanClientRef(in.clientRef());
        Draft draft = draft(ctx, roster, in, seed(clientRef, null));

        if (old.status() == ExpenseStatus.PROPOSED) {
            boolean author = ctx.memberId().equals(old.proposedByMemberId());
            if (!author && !FinancePolicy.canConfirmExpense(ctx, old.fundingSources())) {
                throw ApiException.forbidden("Only the person who added it, the payer or an admin can change this");
            }
            Outcome created = insertNew(ctx, roster, in, clientRef, old.id());
            save(close(
                    old, ExpenseStatus.SUPERSEDED, ctx, why, created.expense().id()));
            return created;
        }

        // Confirmed: whoever corrects must be able to confirm both the old and the new version.
        if (!FinancePolicy.canConfirmExpense(ctx, old.fundingSources())
                || !FinancePolicy.canConfirmExpense(ctx, draft.sources())) {
            throw ApiException.forbidden("Only an admin or the payer can correct a confirmed expense");
        }
        requireFundEnabled(ctx, draft.sources());
        postReversal(ctx, old, "Corrected: " + old.description());
        ObjectId newId = new ObjectId();
        Expense replacement = toExpense(ctx, newId, clientRef, draft, ExpenseStatus.PROPOSED, old.id());
        try {
            replacement = expenses.insert(replacement);
        } catch (ExpenseRepository.DuplicateClientRefException e) {
            throw FinanceErrors.conflict("client-ref-used", "This correction was already submitted");
        }
        Expense confirmed = post(ctx, replacement, null);
        save(close(old, ExpenseStatus.SUPERSEDED, ctx, why, confirmed.id()));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("supersedes", old.id().toHexString());
        details.put("oldAmount", old.amount().toPlainString());
        details.put("newAmount", confirmed.amount().toPlainString());
        details.put("reason", why);
        audit.record(entry(ctx, "EXPENSE_CORRECTED", confirmed.id(), details));
        publish(
                ctx,
                roster,
                FinanceEvents.EXPENSE_CORRECTED,
                confirmed,
                correctedText(roster, ctx, old, confirmed, why));
        return outcome(ctx, roster, confirmed);
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private Outcome insertNew(
            MemberContext ctx, Roster roster, ExpenseInput in, String clientRef, ObjectId supersedes) {
        ObjectId id = new ObjectId();
        Draft draft = draft(ctx, roster, in, seed(clientRef, id));
        requireFundEnabled(ctx, draft.sources());
        boolean confirmNow = FinancePolicy.canConfirmExpense(ctx, draft.sources());
        Expense e = toExpense(ctx, id, clientRef, draft, ExpenseStatus.PROPOSED, supersedes);
        try {
            e = expenses.insert(e);
        } catch (ExpenseRepository.DuplicateClientRefException dup) {
            // The same request is being saved concurrently; a retry finds and returns it.
            throw FinanceErrors.conflict(
                    "client-ref-in-progress", "This expense is already being saved; retry shortly");
        }
        if (confirmNow) {
            e = post(ctx, e, null);
            auditAndPublish(ctx, roster, e, "EXPENSE_CONFIRMED", FinanceEvents.EXPENSE_CONFIRMED, null);
        } else {
            auditAndPublish(ctx, roster, e, "EXPENSE_PROPOSED", FinanceEvents.EXPENSE_PROPOSED, null);
        }
        return outcome(ctx, roster, e);
    }

    private Outcome replay(MemberContext ctx, Roster roster, Expense existing) {
        if (!ctx.memberId().equals(existing.proposedByMemberId())) {
            throw FinanceErrors.conflict("client-ref-used", "This clientRef was already used by someone else");
        }
        return outcome(ctx, roster, existing);
    }

    /** Posts the expense's journal and marks it confirmed. */
    private Expense post(MemberContext ctx, Expense e, String description) {
        Journal journal = journalOf(e);
        PostedJournal posted = poster.post(
                ctx,
                journal,
                new PostedJournal.SourceRef(PostedJournal.SourceRef.EXPENSE, e.id()),
                e.expenseDate(),
                null,
                description != null ? description : e.description());
        Instant now = Instant.now(clock);
        return save(new Expense(
                e.id(),
                e.groupId(),
                e.clientRef(),
                ExpenseStatus.CONFIRMED,
                e.fundingSources(),
                e.amount(),
                e.currency(),
                e.category(),
                e.description(),
                e.expenseDate(),
                e.splitType(),
                e.splitValues(),
                e.splits(),
                e.channel(),
                posted.id(),
                e.supersedesExpenseId(),
                e.supersededByExpenseId(),
                e.proposedByMemberId(),
                ctx.memberId(),
                now,
                null,
                null,
                null,
                e.createdAt(),
                now,
                e.version()));
    }

    private void postReversal(MemberContext ctx, Expense e, String description) {
        PostedJournal original = ledger.findById(ctx.groupId(), e.journalId())
                .orElseThrow(() -> new IllegalStateException("Confirmed expense without journal: " + e.id()));
        if (original.reversedByJournalId() != null) {
            throw FinanceErrors.conflict("already-reversed", "This expense was already cancelled");
        }
        poster.post(
                ctx,
                original.journal().reversal(),
                new PostedJournal.SourceRef(PostedJournal.SourceRef.EXPENSE, e.id()),
                LocalDate.now(clock.withZone(ZoneOffset.UTC)),
                original.id(),
                description);
    }

    static Journal journalOf(Expense e) {
        List<FundingSource> sources = e.fundingSources().stream()
                .map(s -> s.isFund()
                        ? FundingSource.fund(s.amount())
                        : FundingSource.member(s.memberId().toHexString(), s.amount()))
                .toList();
        Map<String, BigDecimal> shares = new LinkedHashMap<>();
        e.splits().forEach(s -> shares.put(s.memberId().toHexString(), s.amount()));
        return PostingRules.expense(sources, shares);
    }

    private Expense save(Expense e) {
        Expense next = withVersion(e, e.version() + 1);
        return expenses.updateIfVersion(next).orElseThrow(FinanceErrors::stale);
    }

    private Expense close(Expense e, ExpenseStatus status, MemberContext ctx, String reason, ObjectId supersededBy) {
        Instant now = Instant.now(clock);
        return new Expense(
                e.id(),
                e.groupId(),
                e.clientRef(),
                status,
                e.fundingSources(),
                e.amount(),
                e.currency(),
                e.category(),
                e.description(),
                e.expenseDate(),
                e.splitType(),
                e.splitValues(),
                e.splits(),
                e.channel(),
                e.journalId(),
                e.supersedesExpenseId(),
                supersededBy,
                e.proposedByMemberId(),
                e.confirmedByMemberId(),
                e.confirmedAt(),
                ctx.memberId(),
                now,
                reason,
                e.createdAt(),
                now,
                e.version());
    }

    private static Expense withVersion(Expense e, long version) {
        return new Expense(
                e.id(),
                e.groupId(),
                e.clientRef(),
                e.status(),
                e.fundingSources(),
                e.amount(),
                e.currency(),
                e.category(),
                e.description(),
                e.expenseDate(),
                e.splitType(),
                e.splitValues(),
                e.splits(),
                e.channel(),
                e.journalId(),
                e.supersedesExpenseId(),
                e.supersededByExpenseId(),
                e.proposedByMemberId(),
                e.confirmedByMemberId(),
                e.confirmedAt(),
                e.closedByMemberId(),
                e.closedAt(),
                e.closeReason(),
                e.createdAt(),
                e.updatedAt(),
                version);
    }

    private Expense toExpense(
            MemberContext ctx, ObjectId id, String clientRef, Draft d, ExpenseStatus status, ObjectId supersedes) {
        Instant now = Instant.now(clock);
        return new Expense(
                id,
                ctx.groupId(),
                clientRef,
                status,
                d.sources(),
                d.amount(),
                ctx.group().currency(),
                d.category(),
                d.description(),
                d.expenseDate(),
                d.splitType(),
                d.splitValues(),
                d.splits(),
                clientRef != null && clientRef.startsWith(ASSISTANT_REF_PREFIX) ? "AI_CHAT" : "FORM",
                null,
                supersedes,
                null,
                ctx.memberId(),
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                1);
    }

    /** Validates the input and computes the split. */
    Draft draft(MemberContext ctx, Roster roster, ExpenseInput in, long seed) {
        try {
            BigDecimal amount = Amounts.positive(in.amount(), "amount");
            if (amount.compareTo(maxAmount) > 0) {
                throw new FinanceRuleException(
                        "amount-too-large",
                        "amount",
                        "Amounts above " + maxAmount.toPlainString() + " are not allowed");
            }
            ExpenseCategory category =
                    parseEnum(ExpenseCategory.class, in.category(), ExpenseCategory.MISC, "category");
            SplitType splitType = parseEnum(SplitType.class, in.splitType(), SplitType.EQUAL, "splitType");
            String description =
                    in.description() == null ? "" : in.description().strip();
            if (description.isEmpty() || description.length() > DESCRIPTION_MAX) {
                throw new FinanceRuleException(
                        "description-invalid",
                        "description",
                        "Describe the expense in 1–" + DESCRIPTION_MAX + " characters");
            }
            LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
            LocalDate date = in.expenseDate() == null ? today : in.expenseDate();
            if (date.isAfter(today.plusDays(1))) {
                throw new FinanceRuleException("date-in-future", "expenseDate", "The date cannot be in the future");
            }
            List<Expense.Source> sources = sources(ctx, roster, in.fundingSources(), amount);

            Map<String, BigDecimal> values = new LinkedHashMap<>();
            if (splitType != SplitType.EQUAL) {
                if (in.splitValues() == null || in.splitValues().isEmpty()) {
                    throw new FinanceRuleException(
                            "split-values-required", "splits", "Enter a value for every participant");
                }
                in.splitValues()
                        .forEach((k, v) -> values.put(memberId(k, "splits").toHexString(), v));
            }
            List<String> participantKeys = participants(roster, in.participantIds(), values, splitType);
            Map<String, BigDecimal> shares = SplitCalculator.split(
                    amount, splitType, participantKeys, splitType == SplitType.EQUAL ? null : values, seed);
            List<Expense.Share> splits = new ArrayList<>();
            shares.forEach((k, v) -> splits.add(new Expense.Share(new ObjectId(k), v)));
            Draft d = new Draft(sources, amount, category, description, date, splitType, values, splits);
            journalOf(toExpense(ctx, new ObjectId(), null, d, ExpenseStatus.PROPOSED, null)); // full validation
            return d;
        } catch (FinanceRuleException e) {
            throw FinanceErrors.invalid(e);
        }
    }

    private List<Expense.Source> sources(MemberContext ctx, Roster roster, List<SourceInput> in, BigDecimal amount) {
        if (in == null || in.isEmpty()) {
            throw new FinanceRuleException("payer-required", "fundingSources", "Say who paid");
        }
        List<Expense.Source> out = new ArrayList<>();
        for (SourceInput s : in) {
            if (s == null) {
                throw new FinanceRuleException("invalid-source", "fundingSources", "A payer is either MEMBER or FUND");
            }
            String type = s.type() == null ? "MEMBER" : s.type().toUpperCase(Locale.ROOT);
            // A single payer may leave out the amount: they paid all of it.
            BigDecimal paid = s.amount() == null && in.size() == 1 ? amount : s.amount();
            switch (type) {
                case "FUND" -> out.add(new Expense.Source(null, Amounts.positive(paid, "fundingSources")));
                case "MEMBER" -> {
                    ObjectId id = memberId(s.memberId(), "fundingSources");
                    Member m = roster.find(id)
                            .filter(x -> !x.isRemoved())
                            .orElseThrow(() -> new FinanceRuleException(
                                    "unknown-member", "fundingSources", "The payer is not a member of this group"));
                    out.add(new Expense.Source(m.id(), Amounts.positive(paid, "fundingSources")));
                }
                default ->
                    throw new FinanceRuleException(
                            "invalid-source", "fundingSources", "A payer is either MEMBER or FUND");
            }
        }
        // Stable order: fund first, then members by join order.
        out.sort(java.util.Comparator.comparingInt(
                (Expense.Source s) -> s.isFund() ? Integer.MIN_VALUE : roster.order(s.memberId())));
        BigDecimal paid = Amounts.sum(out.stream().map(Expense.Source::amount).toList());
        if (paid.compareTo(amount) != 0) {
            throw new FinanceRuleException(
                    "funding-mismatch",
                    "fundingSources",
                    "Payments add up to " + paid.toPlainString() + " but the expense is " + amount.toPlainString());
        }
        return out;
    }

    private static List<String> participants(
            Roster roster, List<String> requested, Map<String, BigDecimal> values, SplitType type) {
        List<Member> chosen;
        if (requested != null && !requested.isEmpty()) {
            chosen = new ArrayList<>();
            for (String raw : requested) {
                ObjectId id = memberId(raw, "participantIds");
                chosen.add(roster.find(id)
                        .filter(Member::isActive)
                        .orElseThrow(() -> new FinanceRuleException(
                                "inactive-participant",
                                "participantIds",
                                "Only current members of the group can share an expense")));
            }
        } else if (type != SplitType.EQUAL) {
            chosen = new ArrayList<>();
            for (String key : values.keySet()) {
                chosen.add(roster.find(new ObjectId(key))
                        .filter(Member::isActive)
                        .orElseThrow(() -> new FinanceRuleException(
                                "inactive-participant",
                                "splits",
                                "Only current members of the group can share an expense")));
            }
        } else {
            chosen = roster.active();
        }
        return chosen.stream()
                .sorted(java.util.Comparator.comparingInt(Member::joinOrder))
                .map(m -> m.id().toHexString())
                .distinct()
                .toList();
    }

    private static ObjectId memberId(String raw, String field) {
        if (raw == null || !ObjectId.isValid(raw)) {
            throw new FinanceRuleException("unknown-member", field, "Unknown member");
        }
        return new ObjectId(raw);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback, String field) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new FinanceRuleException("invalid-" + field, field, "Unknown " + field + ": " + raw);
        }
    }

    private void requireFundEnabled(MemberContext ctx, List<Expense.Source> sources) {
        if (sources.stream().anyMatch(Expense.Source::isFund)
                && !ctx.group().fund().enabled()) {
            throw FinanceErrors.invalid("fundingSources", "fund-disabled", "This group has no common fund");
        }
    }

    private static void requireStatus(Expense e, ExpenseStatus expected) {
        if (e.status() != expected) {
            throw FinanceErrors.conflict(
                    "status-" + e.status().name().toLowerCase(Locale.ROOT),
                    "This expense is " + e.status().name().toLowerCase(Locale.ROOT));
        }
    }

    private static String cleanClientRef(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.strip();
        if (!s.matches("^[A-Za-z0-9_-]{8,64}$")) {
            throw ApiException.invalid("clientRef", "clientRef must be 8-64 letters, digits, '-' or '_'");
        }
        return s;
    }

    /** Which person receives leftover paise in an equal split; stable for a given clientRef so preview == result. */
    static long seed(String clientRef, ObjectId id) {
        if (clientRef != null) {
            return clientRef.hashCode();
        }
        return id == null ? 0 : id.toHexString().hashCode();
    }

    private static String requiredReason(String reason) {
        String r = optionalReason(reason);
        if (r == null) {
            throw ApiException.invalid("reason", "Say why (this is kept in the audit log)");
        }
        return r;
    }

    private static String optionalReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String r = reason.strip();
        if (r.length() > REASON_MAX) {
            throw ApiException.invalid("reason", "Keep the reason under " + REASON_MAX + " characters");
        }
        return r;
    }

    private Expense find(MemberContext ctx, String rawId) {
        return expenses.findById(ctx.groupId(), Ids.parse(rawId, "Expense"))
                .orElseThrow(() -> ApiException.notFound("Expense"));
    }

    private Outcome outcome(MemberContext ctx, Roster roster, Expense e) {
        boolean pending = e.status() == ExpenseStatus.PROPOSED;
        List<String> actions = new ArrayList<>();
        if (ctx.group().acceptsFinancialChanges()) {
            boolean confirmer = FinancePolicy.canConfirmExpense(ctx, e.fundingSources());
            boolean author = ctx.memberId().equals(e.proposedByMemberId());
            if (pending && confirmer) {
                actions.add("CONFIRM");
            }
            if (pending && (confirmer || author)) {
                actions.add("REJECT");
                actions.add("CORRECT");
            }
            if (e.status() == ExpenseStatus.CONFIRMED && confirmer) {
                actions.add("CORRECT");
            }
            if (e.status() == ExpenseStatus.CONFIRMED && ctx.isAdmin()) {
                actions.add("REVERSE");
            }
        }
        return new Outcome(
                e,
                roster,
                pending ? FinancePolicy.awaitingExpense(ctx, roster, e.fundingSources()) : List.of(),
                List.copyOf(actions));
    }

    private String confirmHint(MemberContext ctx, Roster roster, Expense e) {
        List<ObjectId> who = FinancePolicy.awaitingExpense(ctx, roster, e.fundingSources());
        return "Waiting for "
                + String.join(" or ", who.stream().map(roster::name).toList()) + " (or an admin) to confirm";
    }

    // ---- audit, events, chat text --------------------------------------------------------------------------------

    private void auditAndPublish(
            MemberContext ctx, Roster roster, Expense e, String action, String event, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("amount", e.amount().toPlainString());
        details.put("currency", e.currency());
        details.put("status", e.status().name());
        details.put(
                "fundingSources",
                e.fundingSources().stream()
                        .map(s -> Map.of(
                                "payer",
                                s.isFund() ? "FUND" : s.memberId().toHexString(),
                                "amount",
                                s.amount().toPlainString()))
                        .toList());
        details.put("participants", e.splits().size());
        if (e.journalId() != null && e.status() == ExpenseStatus.CONFIRMED) {
            details.put("journalId", e.journalId().toHexString());
        }
        if (e.closeReason() != null) {
            details.put("reason", e.closeReason());
        }
        if (extra != null) {
            details.putAll(extra);
        }
        audit.record(entry(ctx, action, e.id(), details));
        publish(ctx, roster, event, e, text(ctx, roster, e, event));
    }

    private static AuditWriter.Entry entry(MemberContext ctx, String action, ObjectId id, Map<String, Object> details) {
        return new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "expense", id, details);
    }

    private void publish(MemberContext ctx, Roster roster, String event, Expense e, String text) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("expenseId", e.id().toHexString());
        payload.put("text", text);
        // Notify: whoever must confirm a proposal; the proposer when someone else decided on it.
        List<ObjectId> notify = switch (event) {
            case FinanceEvents.EXPENSE_PROPOSED -> FinancePolicy.awaitingExpense(ctx, roster, e.fundingSources());
            case FinanceEvents.EXPENSE_CONFIRMED, FinanceEvents.EXPENSE_REJECTED, FinanceEvents.EXPENSE_REVERSED ->
                e.proposedByMemberId() == null ? List.of() : List.of(e.proposedByMemberId());
            default -> List.of();
        };
        Recipients.add(payload, ctx.memberId(), notify);
        outbox.publish(ctx.groupId(), event, payload);
    }

    static String payerText(Roster roster, Expense e) {
        if (e.fundingSources().size() == 1) {
            Expense.Source s = e.fundingSources().get(0);
            return s.isFund() ? "The common fund" : roster.name(s.memberId());
        }
        return String.join(
                " and ",
                e.fundingSources().stream()
                        .map(s -> (s.isFund() ? "the fund" : roster.name(s.memberId())) + " ("
                                + MoneyText.format(s.amount(), e.currency()) + ")")
                        .toList());
    }

    private String text(MemberContext ctx, Roster roster, Expense e, String event) {
        String money = MoneyText.format(e.amount(), e.currency());
        String split = e.splits().size() == 1
                ? "for " + roster.name(e.splits().get(0).memberId())
                : "split between " + e.splits().size();
        String base = capitalize(payerText(roster, e)) + " paid " + money + " for " + e.description() + " · " + split;
        String actor = roster.name(ctx.memberId());
        return switch (event) {
            case FinanceEvents.EXPENSE_PROPOSED ->
                actor + " added: " + base + " — waiting for "
                        + String.join(
                                " or ",
                                FinancePolicy.awaitingExpense(ctx, roster, e.fundingSources()).stream()
                                        .map(roster::name)
                                        .toList())
                        + " to confirm";
            case FinanceEvents.EXPENSE_CONFIRMED -> {
                boolean self =
                        e.fundingSources().stream().anyMatch(s -> ctx.memberId().equals(s.memberId()));
                yield base + (self ? "" : " (confirmed by " + actor + ")");
            }
            case FinanceEvents.EXPENSE_REJECTED -> actor + " rejected: " + e.description() + " (" + money + ")";
            case FinanceEvents.EXPENSE_REVERSED ->
                actor + " cancelled " + e.description() + " (" + money + ")"
                        + (e.closeReason() == null ? "" : ": " + e.closeReason());
            default -> base;
        };
    }

    private static String correctedText(Roster roster, MemberContext ctx, Expense old, Expense now, String why) {
        String change = old.amount().compareTo(now.amount()) == 0
                ? MoneyText.format(now.amount(), now.currency())
                : MoneyText.format(old.amount(), old.currency()) + " → "
                        + MoneyText.format(now.amount(), now.currency());
        return roster.name(ctx.memberId()) + " corrected " + old.description() + ": " + change + " (" + why + ")";
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
