package app.tripledger.ai.application;

import app.tripledger.ai.domain.Plan;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.Roster;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoTransactional;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * What members do with assistant cards: answer a question, confirm a proposal (optionally edited) or reject it.
 * Confirming hands the draft to the finance module exactly as if the member had filled in the form; nothing else in
 * this module writes financial records.
 */
@ApplicationScoped
public class ExtractionService {

    public static final int REASON_MAX = 300;
    public static final int FREE_TEXT_MAX = 100;

    private final ExtractionRepository repo;
    private final ExtractionEngine engine;
    private final ExtractionWriter writer;
    private final AssistantContext context;
    private final GroupAccessService access;
    private final ExpenseService expenses;
    private final ContributionService contributions;
    private final AuditWriter audit;
    private final Clock clock;

    ExtractionService(
            ExtractionRepository repo,
            ExtractionEngine engine,
            ExtractionWriter writer,
            AssistantContext context,
            GroupAccessService access,
            ExpenseService expenses,
            ContributionService contributions,
            AuditWriter audit,
            Clock clock) {
        this.repo = repo;
        this.engine = engine;
        this.writer = writer;
        this.context = context;
        this.access = access;
        this.expenses = expenses;
        this.contributions = contributions;
        this.audit = audit;
        this.clock = clock;
    }

    /** Changes a member may make to a proposal before confirming it; null fields stay as proposed. */
    public record Edits(
            BigDecimal amount,
            String description,
            String category,
            LocalDate expenseDate,
            List<String> participantIds) {

        boolean isEmpty() {
            return amount == null
                    && description == null
                    && category == null
                    && expenseDate == null
                    && participantIds == null;
        }
    }

    /** An extraction with what the caller may do with it and members' names. */
    public record View(Extraction extraction, Map<String, String> names, Actions actions) {}

    public record Actions(boolean answer, boolean confirm, boolean reject) {}

    /** {@code recorded}: a journal was posted (the confirmer could confirm); otherwise it awaits the payer. */
    public record Confirmed(View view, String resultType, ObjectId resultId, boolean recorded) {}

    // ---- queries -------------------------------------------------------------------------------------------------

    public List<View> list(MemberContext ctx, List<ExtractionStatus> statuses) {
        Roster roster = context.roster(ctx);
        Map<String, String> names = AssistantContext.names(roster);
        return repo.list(ctx.groupId(), statuses, 200).stream()
                .map(x -> new View(x, names, actions(ctx, x)))
                .toList();
    }

    public View get(MemberContext ctx, String rawId) {
        return view(ctx, find(ctx, rawId));
    }

    // ---- commands ------------------------------------------------------------------------------------------------

    /** Answers the open question with one of its options or, where allowed, typed text. */
    @MongoTransactional
    public View answer(MemberContext ctx, String rawId, String value) {
        Extraction x = find(ctx, rawId);
        if (x.status() != ExtractionStatus.ASKING || x.question() == null) {
            throw ApiException.conflict("This question was already answered");
        }
        if (!actions(ctx, x).answer()) {
            throw ApiException.forbidden("Only the person who sent the message or an admin can answer");
        }
        String answer = value == null ? "" : value.strip();
        boolean isOption =
                x.question().options().stream().anyMatch(o -> o.value().equals(answer));
        if (!isOption && !(x.question().freeText() && !answer.isEmpty() && answer.length() <= FREE_TEXT_MAX)) {
            throw ApiException.invalid("value", "Pick one of the offered answers");
        }
        MemberContext speaker =
                access.memberContext(x.groupId(), x.speakerMemberId()).orElse(ctx);
        requireWritable(speaker);
        Map<String, String> answers = new HashMap<>(x.answers());
        answers.put(x.question().key(), answer);
        Extraction.Builder b = x.next(Instant.now(clock));
        Extraction saved = engine.decide(speaker, b, answers);
        audit.record(entry(
                ctx,
                "AI_QUESTION_ANSWERED",
                saved,
                Map.of("question", x.question().key())));
        return view(ctx, saved);
    }

    /**
     * Confirms a proposal: the (edited) draft becomes an ordinary expense or contribution created by the confirming
     * member. The finance module decides whether it is recorded now (the confirmer is the payer, the fund holder or
     * an admin) or waits for the payer, exactly as for the form.
     */
    @MongoTransactional
    public Confirmed confirm(MemberContext ctx, String rawId, Edits edits) {
        Extraction x = find(ctx, rawId);
        if (x.status() == ExtractionStatus.ACCEPTED) {
            return confirmed(ctx, x); // a retried tap
        }
        if (x.status() != ExtractionStatus.PROPOSED || x.draft() == null) {
            throw ApiException.conflict("This proposal is no longer open");
        }
        if (!actions(ctx, x).confirm()) {
            throw ApiException.forbidden("Only the person who sent it, the payer or an admin can confirm this");
        }
        requireWritable(ctx);
        Plan.Draft draft = edits == null || edits.isEmpty() ? x.draft() : edited(x.draft(), edits);
        String clientRef = ExpenseService.ASSISTANT_REF_PREFIX + x.id().toHexString();
        Extraction.Builder b = x.next(Instant.now(clock));
        b.draft = draft;
        b.status = ExtractionStatus.ACCEPTED;
        b.closedByMemberId = ctx.memberId();
        b.closedAt = Instant.now(clock);
        boolean recorded;
        switch (draft) {
            case Plan.ExpenseDraft d -> {
                var out = expenses.create(ctx, Drafts.expenseInput(d, clientRef));
                b.resultType = Extraction.RESULT_EXPENSE;
                b.resultId = out.expense().id();
                recorded = out.expense().journalId() != null;
            }
            case Plan.ContributionDraft d -> {
                var out = contributions.create(ctx, Drafts.contributionInput(d, clientRef));
                b.resultType = Extraction.RESULT_CONTRIBUTION;
                b.resultId = out.contribution().id();
                recorded = out.contribution().journalId() != null;
            }
        }
        Extraction saved = writer.save(b, null);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("messageId", x.messageId().toHexString());
        details.put("resultType", saved.resultType());
        details.put("resultId", saved.resultId().toHexString());
        details.put("edited", edits != null && !edits.isEmpty());
        details.put("recorded", recorded);
        audit.record(entry(ctx, "AI_PROPOSAL_CONFIRMED", saved, details));
        return new Confirmed(view(ctx, saved), saved.resultType(), saved.resultId(), recorded);
    }

    @MongoTransactional
    public View reject(MemberContext ctx, String rawId, String reason) {
        Extraction x = find(ctx, rawId);
        if (x.status() == ExtractionStatus.REJECTED) {
            return view(ctx, x);
        }
        if (x.status() != ExtractionStatus.PROPOSED && x.status() != ExtractionStatus.ASKING) {
            throw ApiException.conflict("This proposal is no longer open");
        }
        if (!actions(ctx, x).reject()) {
            throw ApiException.forbidden("Only the person who sent it, the payer or an admin can reject this");
        }
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        if (why != null && why.length() > REASON_MAX) {
            throw ApiException.invalid("reason", "Keep the reason under " + REASON_MAX + " characters");
        }
        Extraction.Builder b = x.next(Instant.now(clock));
        b.status = ExtractionStatus.REJECTED;
        b.reasonCode = "rejected";
        b.note = why;
        b.closedByMemberId = ctx.memberId();
        b.closedAt = Instant.now(clock);
        Extraction saved = writer.save(b, new ExtractionWriter.Card(Cards.rejected(), false));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("messageId", x.messageId().toHexString());
        if (why != null) {
            details.put("reason", why);
        }
        audit.record(entry(ctx, "AI_PROPOSAL_REJECTED", saved, details));
        return view(ctx, saved);
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private Extraction find(MemberContext ctx, String rawId) {
        return repo.findById(ctx.groupId(), Ids.parse(rawId, "Extraction"))
                .orElseThrow(() -> ApiException.notFound("Extraction"));
    }

    private View view(MemberContext ctx, Extraction x) {
        return new View(x, AssistantContext.names(context.roster(ctx)), actions(ctx, x));
    }

    private Confirmed confirmed(MemberContext ctx, Extraction x) {
        boolean recorded = Extraction.RESULT_EXPENSE.equals(x.resultType())
                ? expenses.get(ctx, x.resultId().toHexString()).expense().journalId() != null
                : contributions
                                .get(ctx, x.resultId().toHexString())
                                .contribution()
                                .journalId()
                        != null;
        return new Confirmed(view(ctx, x), x.resultType(), x.resultId(), recorded);
    }

    /**
     * The sender answers questions. The sender, an admin, the payer (or the fund holder for fund money) and the
     * contributor may confirm or reject a proposal.
     */
    static Actions actions(MemberContext ctx, Extraction x) {
        if (!ctx.group().acceptsFinancialChanges()) {
            return new Actions(false, false, false);
        }
        boolean sender = ctx.memberId().equals(x.speakerMemberId());
        boolean answer = x.status() == ExtractionStatus.ASKING && (sender || ctx.isAdmin());
        boolean involved = sender || ctx.isAdmin() || involved(ctx, x.draft());
        boolean confirm = x.status() == ExtractionStatus.PROPOSED && involved;
        boolean reject = (x.status() == ExtractionStatus.PROPOSED || x.status() == ExtractionStatus.ASKING) && involved;
        return new Actions(answer, confirm, reject);
    }

    private static boolean involved(MemberContext ctx, Plan.Draft draft) {
        String me = ctx.memberId().toHexString();
        return switch (draft) {
            case null -> false;
            case Plan.ExpenseDraft d ->
                d.sources().stream()
                        .anyMatch(s -> s.memberId() == null
                                ? ctx.isCustodian()
                                : s.memberId().equals(me));
            case Plan.ContributionDraft d -> me.equals(d.memberId()) || ctx.isCustodian();
        };
    }

    private static void requireWritable(MemberContext ctx) {
        if (!ctx.group().acceptsFinancialChanges()) {
            throw ApiException.conflict("This group is settled or archived; its records can no longer change");
        }
    }

    /** Applies edits. Amount edits are only possible for one payer and an equal split, where nothing else depends on it. */
    static Plan.Draft edited(Plan.Draft draft, Edits e) {
        if (e.amount() != null && (e.amount().signum() <= 0 || e.amount().scale() > 2)) {
            throw ApiException.invalid("amount", "Enter a positive amount with at most 2 decimals");
        }
        BigDecimal amount = e.amount() == null ? null : e.amount().setScale(2, RoundingMode.UNNECESSARY);
        return switch (draft) {
            case Plan.ContributionDraft d -> {
                if (e.description() != null
                        || e.category() != null
                        || e.participantIds() != null
                        || e.expenseDate() != null) {
                    throw ApiException.invalid("edits", "Only the amount of a contribution can be changed here");
                }
                yield new Plan.ContributionDraft(
                        d.memberId(), amount == null ? d.amount() : amount, d.method(), d.reference());
            }
            case Plan.ExpenseDraft d -> {
                boolean equal = "EQUAL".equals(d.splitType());
                if (amount != null && (d.sources().size() != 1 || !equal)) {
                    throw ApiException.invalid(
                            "amount", "This one has several payers or an exact split; change it with the form instead");
                }
                if (e.participantIds() != null && !equal) {
                    throw ApiException.invalid(
                            "participantIds",
                            "This one has an exact split; change who shares it with the form instead");
                }
                if (e.participantIds() != null && e.participantIds().isEmpty()) {
                    throw ApiException.invalid("participantIds", "Pick at least one person to share it");
                }
                if (e.description() != null
                        && (e.description().isBlank() || e.description().strip().length() > 200)) {
                    throw ApiException.invalid("description", "Describe it in 1-200 characters");
                }
                List<Plan.Source> sources = amount == null
                        ? d.sources()
                        : List.of(new Plan.Source(d.sources().get(0).memberId(), amount));
                yield new Plan.ExpenseDraft(
                        sources,
                        amount == null ? d.amount() : amount,
                        e.category() == null
                                ? d.category()
                                : e.category().strip().toUpperCase(java.util.Locale.ROOT),
                        e.description() == null
                                ? d.description()
                                : e.description().strip(),
                        e.expenseDate() == null ? d.expenseDate() : e.expenseDate(),
                        d.splitType(),
                        e.participantIds() == null ? d.participantIds() : List.copyOf(e.participantIds()),
                        d.splitValues());
            }
        };
    }

    private static AuditWriter.Entry entry(
            MemberContext ctx, String action, Extraction x, Map<String, Object> details) {
        return new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "ai_extraction", x.id(), details);
    }
}
