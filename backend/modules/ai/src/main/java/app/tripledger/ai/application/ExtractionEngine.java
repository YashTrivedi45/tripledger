package app.tripledger.ai.application;

import app.tripledger.ai.domain.Intent;
import app.tripledger.ai.domain.Plan;
import app.tripledger.ai.domain.PlanContext;
import app.tripledger.ai.domain.Planner;
import app.tripledger.ai.domain.TxType;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.Roster;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.ratelimit.RateLimiter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Reads a message with the model and turns each transaction into a question or a proposal card. Runs on the AI worker
 * threads, never on the outbox thread, so a slow model call cannot hold up chat delivery.
 */
@ApplicationScoped
class ExtractionEngine {

    private static final Logger LOG = Logger.getLogger(ExtractionEngine.class);

    static final int MAX_ATTEMPTS = 3;
    static final int MAX_TRANSACTIONS_PER_MESSAGE = 3;
    /** How long a worker holds an extraction while it waits for the model. */
    static final Duration LEASE = Duration.ofMinutes(2);

    private final ExtractionRepository repo;
    private final ExtractionWriter writer;
    private final AssistantContext context;
    private final GroupAccessService access;
    private final ExpenseService expenses;
    private final TransactionExtractor extractor;
    private final UsageRepository usage;
    private final RateLimiter limiter;
    private final Clock clock;
    private final int memberHourlyLimit;
    private final int groupDailyLimit;
    private final MeterRegistry registry;

    ExtractionEngine(
            ExtractionRepository repo,
            ExtractionWriter writer,
            AssistantContext context,
            GroupAccessService access,
            ExpenseService expenses,
            TransactionExtractor extractor,
            UsageRepository usage,
            RateLimiter limiter,
            Clock clock,
            @ConfigProperty(name = "tripledger.ai.member-hourly-limit", defaultValue = "30") int memberHourlyLimit,
            @ConfigProperty(name = "tripledger.ai.group-daily-limit", defaultValue = "300") int groupDailyLimit,
            MeterRegistry registry) {
        this.registry = registry;
        this.repo = repo;
        this.writer = writer;
        this.context = context;
        this.access = access;
        this.expenses = expenses;
        this.extractor = extractor;
        this.usage = usage;
        this.limiter = limiter;
        this.clock = clock;
        this.memberHourlyLimit = memberHourlyLimit;
        this.groupDailyLimit = groupDailyLimit;
    }

    // ---- reading a message ---------------------------------------------------------------------------------------

    void process(ObjectId id) {
        processOnce(id);
        // tripledger.ai.extractions{status}: how messages ended (PROPOSED, ASKING, IGNORED, SKIPPED, FAILED, ...).
        repo.findById(id)
                .map(Extraction::status)
                .filter(st -> st != ExtractionStatus.PENDING)
                .ifPresent(st -> registry.counter("tripledger.ai.extractions", "status", String.valueOf(st))
                        .increment());
    }

    private void processOnce(ObjectId id) {
        Optional<Extraction> found = repo.findById(id).filter(x -> x.status() == ExtractionStatus.PENDING);
        if (found.isEmpty()) {
            return;
        }
        Extraction x = found.get();
        Instant now = Instant.now(clock);
        if (x.nextAttemptAt() != null && x.nextAttemptAt().isAfter(now)) {
            return; // another worker holds it, or a retry is not due yet
        }
        Optional<MemberContext> speaker = access.memberContext(x.groupId(), x.speakerMemberId());
        String skip = speaker.isPresent() ? skipReason(speaker.get()) : "member-gone";
        if (skip == null && x.attempts() == 0) {
            skip = firstAttemptLimits(x);
        }
        if (skip == null && !usage.tryConsume(x.groupId(), today(), groupDailyLimit)) {
            skip = "group-daily-limit";
        }
        if (skip != null) {
            close(x, ExtractionStatus.SKIPPED, skip);
            return;
        }
        // Claim it: other workers (and the sweeper) leave it alone until the lease runs out.
        Extraction.Builder claim = x.next(now);
        claim.attempts = x.attempts() + 1;
        claim.nextAttemptAt = now.plus(LEASE);
        Optional<Extraction> claimed = repo.updateIfVersion(claim.build());
        if (claimed.isEmpty()) {
            return;
        }
        x = claimed.get();
        MemberContext ctx = speaker.orElseThrow();
        Roster roster = context.roster(ctx);

        TransactionExtractor.Result result;
        try {
            result = extractor.extract(context.request(ctx, roster, x.text()));
        } catch (TransactionExtractor.ExtractorException e) {
            retryOrFail(x, e);
            return;
        } catch (RuntimeException e) {
            LOG.warnf(e, "Extraction %s failed", x.id());
            retryOrFail(x, new TransactionExtractor.ExtractorException(e.getMessage(), false, e));
            return;
        }
        usage.addTokens(x.groupId(), today(), result.inputTokens(), result.outputTokens());
        registry.counter("tripledger.ai.tokens", "kind", "input").increment(result.inputTokens());
        registry.counter("tripledger.ai.tokens", "kind", "output").increment(result.outputTokens());

        List<Intent> intents = result.intents().stream()
                .filter(i -> i.type() != TxType.NOT_FINANCIAL)
                .limit(MAX_TRANSACTIONS_PER_MESSAGE)
                .toList();
        if (result.refused() || intents.isEmpty()) {
            Extraction.Builder b = x.next(Instant.now(clock));
            b.status = ExtractionStatus.IGNORED;
            b.reasonCode = result.refused() ? "model-declined" : "no-transaction";
            b.model = result.model();
            b.nextAttemptAt = null;
            writer.save(b, null);
            return;
        }
        for (int i = 0; i < intents.size(); i++) {
            Extraction target = i == 0 ? x : sibling(x, i);
            if (target == null) {
                continue;
            }
            Extraction.Builder b = target.next(Instant.now(clock));
            b.intent = intents.get(i);
            b.model = result.model();
            b.attempts = Math.max(1, target.attempts());
            b.nextAttemptAt = null;
            try {
                decide(ctx, b, Map.of());
            } catch (RuntimeException e) {
                LOG.warnf(e, "Could not plan extraction %s", target.id());
                b.status = ExtractionStatus.FAILED;
                b.reasonCode = "plan-error";
                writer.save(b, null);
            }
        }
    }

    /** Why the assistant should not read messages in this group now, or null. */
    String skipReason(MemberContext ctx) {
        if (!ctx.group().settings().aiEnabled()) {
            return "ai-off-for-group";
        }
        if (!ctx.group().acceptsFinancialChanges()) {
            return "group-closed";
        }
        if (!extractor.available()) {
            return "ai-unavailable";
        }
        return null;
    }

    private String firstAttemptLimits(Extraction x) {
        try {
            limiter.check("ai:member:" + x.speakerMemberId().toHexString(), memberHourlyLimit, Duration.ofHours(1));
            return null;
        } catch (ApiException e) {
            return "member-hourly-limit";
        }
    }

    /** The second and third transaction of a message get their own extraction (and card). */
    private Extraction sibling(Extraction first, int index) {
        Extraction fresh = Extraction.pending(
                first.groupId(), first.messageId(), index, first.speakerMemberId(), first.text(), Instant.now(clock));
        try {
            Extraction.Builder b = repo.insert(fresh).next(Instant.now(clock));
            b.attempts = 1;
            return repo.updateIfVersion(b.build()).orElse(null);
        } catch (ExtractionRepository.DuplicateException e) {
            return null; // already done by an earlier attempt
        }
    }

    private void retryOrFail(Extraction x, TransactionExtractor.ExtractorException e) {
        Extraction.Builder b = x.next(Instant.now(clock));
        if (e.retryable() && x.attempts() < MAX_ATTEMPTS) {
            long backoffSeconds = 20L * (1L << (x.attempts() - 1)); // 20s, 40s
            b.nextAttemptAt = Instant.now(clock).plusSeconds(backoffSeconds);
            repo.updateIfVersion(b.build());
            LOG.infof("Extraction %s will be retried: %s", x.id(), e.getMessage());
            return;
        }
        LOG.warnf("Extraction %s failed: %s", x.id(), e.getMessage());
        b.status = ExtractionStatus.FAILED;
        b.reasonCode = "model-error";
        b.nextAttemptAt = null;
        repo.updateIfVersion(b.build());
    }

    private void close(Extraction x, ExtractionStatus status, String reason) {
        LOG.debugf("Extraction %s %s: %s", x.id(), status, reason);
        Extraction.Builder b = x.next(Instant.now(clock));
        b.status = status;
        b.reasonCode = reason;
        b.nextAttemptAt = null;
        repo.updateIfVersion(b.build());
    }

    // ---- planning ------------------------------------------------------------------------------------------------

    /**
     * Plans the builder's intent with {@code answers} against fresh facts, and saves the result with its card. The
     * planner only uses facts from the database; the model's reading is checked, never trusted.
     */
    Extraction decide(MemberContext speaker, Extraction.Builder b, Map<String, String> answers) {
        Extraction base = b.base();
        Roster roster = context.roster(speaker);
        PlanContext pc = context.plan(speaker, roster, base.text(), base.id());
        Plan plan = new Planner(pc).plan(b.intent, answers);
        b.answers = answers;
        b.question = null;
        Map<String, String> names = AssistantContext.names(roster);
        String currency = speaker.group().currency();
        ExtractionWriter.Card card;
        switch (plan) {
            case Plan.Ask ask -> {
                b.status = ExtractionStatus.ASKING;
                b.question = ask.question();
                card = new ExtractionWriter.Card(ask.question().text(), true);
            }
            case Plan.Propose p -> {
                String text;
                try {
                    text = switch (p.draft()) {
                        case Plan.ExpenseDraft d ->
                            Cards.expense(d, shares(speaker, d), names, currency, p.checkNeeded());
                        case Plan.ContributionDraft d -> Cards.contribution(d, names, currency, p.checkNeeded());
                    };
                } catch (ApiException e) {
                    return unsupported(
                            b,
                            "invalid",
                            "I couldn't turn that into a valid record: " + e.getMessage()
                                    + " You can enter it with the form instead.");
                }
                b.status = ExtractionStatus.PROPOSED;
                b.draft = p.draft();
                b.checkNeeded = p.checkNeeded();
                card = new ExtractionWriter.Card(text, false);
            }
            case Plan.Unsupported u -> {
                return unsupported(b, u.code(), u.message());
            }
            case Plan.Cancelled c -> {
                b.status = ExtractionStatus.CANCELLED;
                b.reasonCode = c.openForm() ? "use-form" : "cancelled";
                card = new ExtractionWriter.Card(Cards.cancelled(c.openForm()), false);
            }
        }
        return writer.save(b, card);
    }

    private Extraction unsupported(Extraction.Builder b, String code, String message) {
        b.status = ExtractionStatus.UNSUPPORTED;
        b.reasonCode = code;
        b.note = message;
        return writer.save(b, new ExtractionWriter.Card(message, false));
    }

    /** Computes the split the finance module would store, which also validates the draft. */
    List<Cards.Share> shares(MemberContext ctx, Plan.ExpenseDraft d) {
        return expenses.preview(ctx, Drafts.expenseInput(d, null)).splits().stream()
                .map(s -> new Cards.Share(s.memberId().toHexString(), s.amount()))
                .toList();
    }

    private LocalDate today() {
        return LocalDate.ofInstant(Instant.now(clock), ZoneOffset.UTC);
    }
}
