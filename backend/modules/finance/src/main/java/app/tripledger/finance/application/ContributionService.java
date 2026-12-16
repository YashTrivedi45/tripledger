package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ContributionStatus;
import app.tripledger.finance.domain.FinanceRuleException;
import app.tripledger.finance.domain.PaymentMethod;
import app.tripledger.finance.domain.PostingRules;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Common-fund contributions (docs/ARCHITECTURE.md §4.6). A member says they gave money to the custodian; the custodian
 * (or an admin) confirms they received it, and only then is it in the fund. A contribution is never an expense.
 */
@ApplicationScoped
public class ContributionService {

    private final ContributionRepository contributions;
    private final LedgerPoster poster;
    private final LedgerRepository ledger;
    private final MemberService members;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;
    private final BigDecimal maxAmount;

    ContributionService(
            ContributionRepository contributions,
            LedgerPoster poster,
            LedgerRepository ledger,
            MemberService members,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock,
            @ConfigProperty(name = "tripledger.finance.max-amount", defaultValue = "1000000") BigDecimal maxAmount) {
        this.contributions = contributions;
        this.poster = poster;
        this.ledger = ledger;
        this.members = members;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
        this.maxAmount = maxAmount;
    }

    /** {@code memberId}: who gave the money (default: the caller). */
    public record ContributionInput(
            String clientRef, String memberId, BigDecimal amount, String method, String reference, String note) {}

    /** What the caller can do next: CONFIRM, REJECT, REVERSE. */
    public record Outcome(Contribution contribution, Roster roster, List<ObjectId> awaiting, List<String> actions) {}

    public Roster roster(MemberContext ctx) {
        return new Roster(members.roster(ctx));
    }

    public List<Contribution> list(MemberContext ctx, String rawMemberId) {
        ObjectId memberId = rawMemberId == null ? null : Ids.parse(rawMemberId, "Member");
        return contributions.list(ctx.groupId(), memberId, 1000);
    }

    /** Every contribution in every status (for the export). */
    public List<Contribution> all(MemberContext ctx) {
        return contributions.list(ctx.groupId(), null, 100_000);
    }

    public Outcome get(MemberContext ctx, String rawId) {
        return outcome(ctx, roster(ctx), find(ctx, rawId));
    }

    public Outcome describe(MemberContext ctx, Roster roster, Contribution c) {
        return outcome(ctx, roster, c);
    }

    /**
     * Records a contribution. When the custodian (or an admin) records it, they are confirming that they received the
     * money, so it is confirmed at once; otherwise it waits for the custodian.
     */
    @MongoTransactional
    public Outcome create(MemberContext ctx, ContributionInput in) {
        FinancePolicy.requireWritable(ctx);
        requireFund(ctx);
        Roster roster = roster(ctx);
        String clientRef = cleanRef(in.clientRef(), "clientRef", "^[A-Za-z0-9_-]{8,64}$");
        if (clientRef != null) {
            Optional<Contribution> existing = contributions.findByClientRef(ctx.groupId(), clientRef);
            if (existing.isPresent()) {
                if (!ctx.memberId().equals(existing.get().proposedByMemberId())) {
                    throw FinanceErrors.conflict("client-ref-used", "This clientRef was already used by someone else");
                }
                return outcome(ctx, roster, existing.get());
            }
        }
        ObjectId contributor = in.memberId() == null ? ctx.memberId() : Ids.parse(in.memberId(), "Member");
        boolean forSelf = contributor.equals(ctx.memberId());
        if (!forSelf && !FinancePolicy.canConfirmContribution(ctx)) {
            throw ApiException.forbidden("Only the fund holder or an admin can record someone else's contribution");
        }
        Member m = roster.find(contributor)
                .filter(x -> !x.isRemoved())
                .orElseThrow(() -> FinanceErrors.invalid("memberId", "unknown-member", "Not a member of this group"));
        BigDecimal amount;
        try {
            amount = Amounts.positive(in.amount(), "amount");
        } catch (FinanceRuleException e) {
            throw FinanceErrors.invalid(e);
        }
        if (amount.compareTo(maxAmount) > 0) {
            throw FinanceErrors.invalid(
                    "amount", "amount-too-large", "Amounts above " + maxAmount.toPlainString() + " are not allowed");
        }
        PaymentMethod method = parseMethod(in.method());
        String reference = cleanRef(in.reference(), "reference", "^[A-Za-z0-9 /_-]{4,40}$");
        String note =
                in.note() == null || in.note().isBlank() ? null : in.note().strip();
        if (note != null && note.length() > 200) {
            throw ApiException.invalid("note", "Keep the note under 200 characters");
        }
        Instant now = Instant.now(clock);
        Contribution c = new Contribution(
                new ObjectId(),
                ctx.groupId(),
                clientRef,
                m.id(),
                amount,
                ctx.group().currency(),
                method,
                reference,
                note,
                ContributionStatus.PROPOSED,
                ctx.memberId(),
                null,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                1);
        try {
            c = contributions.insert(c);
        } catch (ContributionRepository.DuplicateException e) {
            if ("reference".equals(e.field())) {
                throw FinanceErrors.conflict(
                        "reference-used", "A contribution with this payment reference was already recorded");
            }
            throw FinanceErrors.conflict("client-ref-in-progress", "This contribution is already being saved");
        }
        if (FinancePolicy.canConfirmContribution(ctx)) {
            c = post(ctx, c);
            record(ctx, roster, c, "CONTRIBUTION_CONFIRMED", FinanceEvents.CONTRIBUTION_CONFIRMED);
        } else {
            record(ctx, roster, c, "CONTRIBUTION_PROPOSED", FinanceEvents.CONTRIBUTION_PROPOSED);
        }
        return outcome(ctx, roster, c);
    }

    @MongoTransactional
    public Outcome confirm(MemberContext ctx, String rawId) {
        FinancePolicy.requireWritable(ctx);
        requireFund(ctx);
        Roster roster = roster(ctx);
        Contribution c = find(ctx, rawId);
        if (c.status() == ContributionStatus.CONFIRMED) {
            return outcome(ctx, roster, c);
        }
        requireStatus(c, ContributionStatus.PROPOSED);
        if (!FinancePolicy.canConfirmContribution(ctx)) {
            throw ApiException.forbidden(
                    "Only " + roster.name(ctx.group().fund().custodianMemberId())
                            + " (who holds the fund) or an admin can confirm they received this");
        }
        Contribution confirmed = post(ctx, c);
        record(ctx, roster, confirmed, "CONTRIBUTION_CONFIRMED", FinanceEvents.CONTRIBUTION_CONFIRMED);
        return outcome(ctx, roster, confirmed);
    }

    @MongoTransactional
    public Outcome reject(MemberContext ctx, String rawId, String reason) {
        FinancePolicy.requireWritable(ctx);
        Roster roster = roster(ctx);
        Contribution c = find(ctx, rawId);
        if (c.status() == ContributionStatus.REJECTED) {
            return outcome(ctx, roster, c);
        }
        requireStatus(c, ContributionStatus.PROPOSED);
        boolean author = ctx.memberId().equals(c.proposedByMemberId());
        if (!author && !FinancePolicy.canConfirmContribution(ctx)) {
            throw ApiException.forbidden("Only the fund holder, an admin or the person who added it can reject this");
        }
        Contribution rejected = save(close(c, ContributionStatus.REJECTED, ctx, reason(reason, false)));
        record(ctx, roster, rejected, "CONTRIBUTION_REJECTED", FinanceEvents.CONTRIBUTION_REJECTED);
        return outcome(ctx, roster, rejected);
    }

    /** Voids a confirmed contribution (admin). Refused if the fund no longer holds that much. */
    @MongoTransactional
    public Outcome reverse(MemberContext ctx, String rawId, String reason) {
        FinancePolicy.requireWritable(ctx);
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can cancel a confirmed contribution");
        }
        Roster roster = roster(ctx);
        Contribution c = find(ctx, rawId);
        if (c.status() == ContributionStatus.REVERSED) {
            return outcome(ctx, roster, c);
        }
        requireStatus(c, ContributionStatus.CONFIRMED);
        String why = reason(reason, true);
        PostedJournal original = ledger.findById(ctx.groupId(), c.journalId())
                .orElseThrow(() -> new IllegalStateException("Confirmed contribution without journal: " + c.id()));
        poster.post(
                ctx,
                original.journal().reversal(),
                new PostedJournal.SourceRef(PostedJournal.SourceRef.CONTRIBUTION, c.id()),
                LocalDate.now(clock.withZone(ZoneOffset.UTC)),
                original.id(),
                "Cancelled contribution from " + roster.name(c.memberId()));
        Contribution reversed = save(close(c, ContributionStatus.REVERSED, ctx, why));
        record(ctx, roster, reversed, "CONTRIBUTION_REVERSED", FinanceEvents.CONTRIBUTION_REVERSED);
        return outcome(ctx, roster, reversed);
    }

    private Contribution post(MemberContext ctx, Contribution c) {
        PostedJournal posted = poster.post(
                ctx,
                PostingRules.contribution(c.memberId().toHexString(), c.amount()),
                new PostedJournal.SourceRef(PostedJournal.SourceRef.CONTRIBUTION, c.id()),
                LocalDate.now(clock.withZone(ZoneOffset.UTC)),
                null,
                "Contribution from "
                        + members.roster(ctx).stream()
                                .filter(m -> m.id().equals(c.memberId()))
                                .map(Member::displayName)
                                .findFirst()
                                .orElse("a member"));
        Instant now = Instant.now(clock);
        return save(new Contribution(
                c.id(),
                c.groupId(),
                c.clientRef(),
                c.memberId(),
                c.amount(),
                c.currency(),
                c.method(),
                c.reference(),
                c.note(),
                ContributionStatus.CONFIRMED,
                c.proposedByMemberId(),
                ctx.memberId(),
                now,
                null,
                null,
                null,
                posted.id(),
                c.createdAt(),
                now,
                c.version()));
    }

    private Contribution save(Contribution c) {
        Contribution next = new Contribution(
                c.id(),
                c.groupId(),
                c.clientRef(),
                c.memberId(),
                c.amount(),
                c.currency(),
                c.method(),
                c.reference(),
                c.note(),
                c.status(),
                c.proposedByMemberId(),
                c.confirmedByMemberId(),
                c.confirmedAt(),
                c.closedByMemberId(),
                c.closedAt(),
                c.closeReason(),
                c.journalId(),
                c.createdAt(),
                c.updatedAt(),
                c.version() + 1);
        return contributions.updateIfVersion(next).orElseThrow(FinanceErrors::stale);
    }

    private Contribution close(Contribution c, ContributionStatus status, MemberContext ctx, String reason) {
        Instant now = Instant.now(clock);
        return new Contribution(
                c.id(),
                c.groupId(),
                c.clientRef(),
                c.memberId(),
                c.amount(),
                c.currency(),
                c.method(),
                c.reference(),
                c.note(),
                status,
                c.proposedByMemberId(),
                c.confirmedByMemberId(),
                c.confirmedAt(),
                ctx.memberId(),
                now,
                reason,
                c.journalId(),
                c.createdAt(),
                now,
                c.version());
    }

    private void record(MemberContext ctx, Roster roster, Contribution c, String action, String event) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("memberId", c.memberId().toHexString());
        details.put("amount", c.amount().toPlainString());
        details.put("currency", c.currency());
        details.put("method", c.method().name());
        details.put("status", c.status().name());
        if (c.journalId() != null && c.status() == ContributionStatus.CONFIRMED) {
            details.put("journalId", c.journalId().toHexString());
        }
        if (c.closeReason() != null) {
            details.put("reason", c.closeReason());
        }
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "contribution", c.id(), details));
        Map<String, Object> payload = new HashMap<>();
        payload.put("contributionId", c.id().toHexString());
        payload.put("text", text(ctx, roster, c, event));
        // Notify: the fund holder (or admins) about money to confirm; the contributor about the outcome.
        List<ObjectId> notify = FinanceEvents.CONTRIBUTION_PROPOSED.equals(event)
                ? FinancePolicy.awaitingContribution(ctx, roster)
                : List.of(c.memberId());
        Recipients.add(payload, ctx.memberId(), notify);
        outbox.publish(ctx.groupId(), event, payload);
    }

    private static String text(MemberContext ctx, Roster roster, Contribution c, String event) {
        String who = roster.name(c.memberId());
        String money = MoneyText.format(c.amount(), c.currency());
        String custodian = roster.name(ctx.group().fund().custodianMemberId());
        String actor = roster.name(ctx.memberId());
        return switch (event) {
            case FinanceEvents.CONTRIBUTION_PROPOSED ->
                who + " says they gave " + money + " to " + custodian + " for the common fund — waiting for "
                        + custodian + " to confirm";
            case FinanceEvents.CONTRIBUTION_CONFIRMED ->
                who + " added " + money + " to the common fund"
                        + (ctx.memberId().equals(ctx.group().fund().custodianMemberId())
                                ? ""
                                : " (confirmed by " + actor + ")");
            case FinanceEvents.CONTRIBUTION_REJECTED -> actor + " rejected " + who + "'s contribution of " + money;
            default ->
                actor + " cancelled " + who + "'s contribution of " + money
                        + (c.closeReason() == null ? "" : ": " + c.closeReason());
        };
    }

    private Outcome outcome(MemberContext ctx, Roster roster, Contribution c) {
        boolean pending = c.status() == ContributionStatus.PROPOSED;
        List<String> actions = new java.util.ArrayList<>();
        if (ctx.group().acceptsFinancialChanges()) {
            boolean confirmer = FinancePolicy.canConfirmContribution(ctx);
            if (pending && confirmer) {
                actions.add("CONFIRM");
            }
            if (pending && (confirmer || ctx.memberId().equals(c.proposedByMemberId()))) {
                actions.add("REJECT");
            }
            if (c.status() == ContributionStatus.CONFIRMED && ctx.isAdmin()) {
                actions.add("REVERSE");
            }
        }
        return new Outcome(
                c, roster, pending ? FinancePolicy.awaitingContribution(ctx, roster) : List.of(), List.copyOf(actions));
    }

    private static void requireFund(MemberContext ctx) {
        if (!ctx.group().fund().enabled()) {
            throw FinanceErrors.conflict("fund-disabled", "This group has no common fund");
        }
    }

    private static void requireStatus(Contribution c, ContributionStatus expected) {
        if (c.status() != expected) {
            String s = c.status().name().toLowerCase(Locale.ROOT);
            throw FinanceErrors.conflict("status-" + s, "This contribution is " + s);
        }
    }

    private static PaymentMethod parseMethod(String raw) {
        if (raw == null || raw.isBlank()) {
            return PaymentMethod.UPI;
        }
        try {
            return PaymentMethod.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("method", "Method must be UPI, CASH, BANK or OTHER");
        }
    }

    private static String cleanRef(String raw, String field, String pattern) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.strip();
        if (!s.matches(pattern)) {
            throw ApiException.invalid(field, "Invalid " + field);
        }
        return s;
    }

    private static String reason(String raw, boolean required) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw ApiException.invalid("reason", "Say why (this is kept in the audit log)");
            }
            return null;
        }
        String r = raw.strip();
        if (r.length() > ExpenseService.REASON_MAX) {
            throw ApiException.invalid("reason", "Keep the reason under " + ExpenseService.REASON_MAX + " characters");
        }
        return r;
    }

    private Contribution find(MemberContext ctx, String rawId) {
        return contributions
                .findById(ctx.groupId(), Ids.parse(rawId, "Contribution"))
                .orElseThrow(() -> ApiException.notFound("Contribution"));
    }
}
