package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.Balances;
import app.tripledger.finance.domain.FinanceRuleException;
import app.tripledger.finance.domain.Journal;
import app.tripledger.finance.domain.PostingRules;
import app.tripledger.finance.domain.SettlementOptimizer;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.MemberService;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import app.tripledger.platform.outbox.Recipients;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bson.types.ObjectId;

/**
 * Settlement plans (docs/ARCHITECTURE.md §4.7). The current plan is always the one for the ledger as it is now: when
 * the ledger, the payments under way or the fund holder changed since the latest version, the next version is
 * computed and stored, and the previous one is superseded. Every version can be recomputed from the ledger.
 */
@ApplicationScoped
public class SettlementService {

    private final SettlementRepository plans;
    private final LedgerRepository ledger;
    private final LedgerPoster poster;
    private final MemberService members;
    private final Instance<PaymentsInFlight> inFlight;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    SettlementService(
            SettlementRepository plans,
            LedgerRepository ledger,
            LedgerPoster poster,
            MemberService members,
            Instance<PaymentsInFlight> inFlight,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.plans = plans;
        this.ledger = ledger;
        this.poster = poster;
        this.members = members;
        this.inFlight = inFlight;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public Roster roster(MemberContext ctx) {
        return new Roster(members.roster(ctx));
    }

    // ---- plans ---------------------------------------------------------------------------------------------------

    /** The plan for the ledger as it is now (stored as a new version if anything changed). */
    @MongoTransactional
    public SettlementPlan current(MemberContext ctx) {
        Roster roster = roster(ctx);
        LedgerRepository.Projection proj =
                ledger.projection(ctx.groupId()).orElse(new LedgerRepository.Projection(0, Amounts.ZERO, Map.of()));
        List<PaymentsInFlight.Payment> reserved = reserved(ctx.groupId());
        ObjectId custodian = custodian(ctx);
        SettlementPlan latest = plans.latest(ctx.groupId()).orElse(null);
        if (latest != null
                && latest.basedOnLedgerSeq() == proj.seq()
                && Objects.equals(latest.custodianMemberId(), custodian)
                && sameReserved(latest.reserved(), reserved)) {
            return latest;
        }
        SettlementPlan next = compute(
                ctx.groupId(),
                latest == null ? 1 : latest.planVersion() + 1,
                proj.seq(),
                proj.members(),
                proj.fund(),
                custodian,
                roster,
                reserved,
                latest != null && SettlementPlan.PUBLISHED.equals(latest.status()));
        try {
            plans.insert(next);
        } catch (SettlementRepository.DuplicateVersionException e) {
            // Another request stored this version first; start over and read it.
            throw MongoErrors.retryTransaction("settlement version " + next.planVersion(), e);
        }
        if (latest != null && latest.isOpen()) {
            plans.setStatus(ctx.groupId(), latest.id(), SettlementPlan.SUPERSEDED);
        }
        return next;
    }

    public List<SettlementPlan> history(MemberContext ctx) {
        requireAdmin(ctx);
        return plans.history(ctx.groupId(), 100);
    }

    public SettlementPlan get(MemberContext ctx, String rawId) {
        return plans.findById(ctx.groupId(), Ids.parse(rawId, "Settlement"))
                .orElseThrow(() -> ApiException.notFound("Settlement"));
    }

    /** Shares the current plan with the group (a chat message); later versions stay published. */
    @MongoTransactional
    public SettlementPlan publish(MemberContext ctx, String rawId) {
        requireAdmin(ctx);
        SettlementPlan plan = get(ctx, rawId);
        SettlementPlan current = current(ctx);
        if (!current.id().equals(plan.id())) {
            throw FinanceErrors.conflict("plan-changed", "The plan changed since you opened it; review the new one");
        }
        if (SettlementPlan.PUBLISHED.equals(plan.status())) {
            return plan;
        }
        if (!plan.isOpen()) {
            throw FinanceErrors.conflict("nothing-to-settle", "Everything is already settled");
        }
        Instant now = Instant.now(clock);
        plans.publish(ctx.groupId(), plan.id(), ctx.memberId(), now);
        SettlementPlan published = plans.findById(ctx.groupId(), plan.id()).orElseThrow();
        Roster roster = roster(ctx);
        long transfers = plan.steps().stream()
                .filter(s -> !SettlementPlan.RETAIN.equals(s.kind()))
                .count();
        String text = roster.name(ctx.memberId()) + " shared the settlement plan: " + transfers
                + (transfers == 1 ? " payment" : " payments") + " to settle up. Open Settle up to see yours.";
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "SETTLEMENT_PUBLISHED",
                "settlement",
                plan.id(),
                Map.of("planVersion", plan.planVersion(), "ledgerSeq", plan.basedOnLedgerSeq())));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", text);
        payload.put("settlementId", plan.id().toHexString());
        Recipients.add(payload, ctx.memberId(), List.of(), false, true);
        outbox.publish(ctx.groupId(), FinanceEvents.SETTLEMENT_PUBLISHED, payload);
        return published;
    }

    /**
     * Recomputes a stored plan from the ledger's journals up to its sequence and the payments it reserved. True when
     * the result is identical: the plan is a pure function of the ledger.
     */
    public boolean reproduces(MemberContext ctx, String rawId) {
        requireAdmin(ctx);
        SettlementPlan stored = get(ctx, rawId);
        List<Journal> journals = ledger.all(ctx.groupId()).stream()
                .filter(j -> j.seq() <= stored.basedOnLedgerSeq())
                .map(PostedJournal::journal)
                .toList();
        Balances b = Balances.of(journals);
        List<PaymentsInFlight.Payment> reserved = stored.reserved().stream()
                .map(r -> new PaymentsInFlight.Payment(r.paymentId(), r.fromMemberId(), r.toMemberId(), r.amount()))
                .toList();
        SettlementPlan again = compute(
                ctx.groupId(),
                stored.planVersion(),
                stored.basedOnLedgerSeq(),
                b.members(),
                b.fund(),
                stored.custodianMemberId(),
                roster(ctx),
                reserved,
                false);
        return again.steps().equals(stored.steps())
                && sameAmounts(again.outstanding(), stored.outstanding())
                && again.fundBalance().compareTo(stored.fundBalance()) == 0;
    }

    /** Groups with a shared plan that still has payments to make (for reminders). */
    public List<ObjectId> groupsSettlingUp(int limit) {
        return plans.groupsWithPublishedPlans(limit);
    }

    // ---- payments ------------------------------------------------------------------------------------------------

    /**
     * Posts a confirmed settlement payment: member to member, or a payout from the fund ({@code from} null). Called
     * by the payment module inside its confirmation transaction; one journal per payment.
     */
    @MongoTransactional
    public PostedJournal postPayment(
            MemberContext ctx, ObjectId paymentId, ObjectId from, ObjectId to, BigDecimal amount, String description) {
        if (!ctx.group().acceptsFinancialChanges()) {
            throw FinanceErrors.conflict(
                    "group-closed", "This group is settled or archived; its records can no longer change");
        }
        Journal journal;
        try {
            journal = from == null
                    ? PostingRules.fundPayout(to.toHexString(), amount)
                    : PostingRules.settlementPayment(from.toHexString(), to.toHexString(), amount);
        } catch (FinanceRuleException e) {
            throw FinanceErrors.invalid(e);
        }
        if (from == null && !ctx.group().fund().enabled()) {
            throw FinanceErrors.conflict("fund-disabled", "This group has no common fund");
        }
        PostedJournal posted = poster.post(
                ctx,
                journal,
                new PostedJournal.SourceRef(PostedJournal.SourceRef.PAYMENT, paymentId),
                LocalDate.ofInstant(Instant.now(clock), ZoneOffset.UTC),
                null,
                description);
        Roster roster = roster(ctx);
        String currency = ctx.group().currency();
        String text = from == null
                ? (to.equals(custodian(ctx))
                        ? roster.name(to) + " kept " + MoneyText.format(amount, currency)
                                + " of the common fund as their share"
                        : roster.name(custodian(ctx)) + " paid " + roster.name(to) + " "
                                + MoneyText.format(amount, currency) + " from the common fund")
                : roster.name(from) + " paid " + roster.name(to) + " " + MoneyText.format(amount, currency);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("paymentId", paymentId.toHexString());
        details.put("journalId", posted.id().toHexString());
        details.put("seq", posted.seq());
        details.put("amount", amount.toPlainString());
        details.put("from", from == null ? "FUND" : from.toHexString());
        details.put("to", to.toHexString());
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "SETTLEMENT_PAYMENT_POSTED",
                "payment",
                paymentId,
                details));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", text + ".");
        payload.put("paymentId", paymentId.toHexString());
        Recipients.add(payload, ctx.memberId(), java.util.Arrays.asList(from == null ? custodian(ctx) : from, to));
        outbox.publish(ctx.groupId(), FinanceEvents.SETTLEMENT_PAYMENT_POSTED, payload);
        return posted;
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    SettlementPlan compute(
            ObjectId groupId,
            int version,
            long seq,
            Map<String, BigDecimal> nets,
            BigDecimal fund,
            ObjectId custodian,
            Roster roster,
            List<PaymentsInFlight.Payment> reserved,
            boolean published) {
        List<String> order =
                roster.all().stream().map(m -> m.id().toHexString()).toList();
        Map<String, BigDecimal> clean = new LinkedHashMap<>();
        nets.forEach((k, v) -> {
            if (v.signum() != 0) {
                clean.put(k, Amounts.of(v));
            }
        });
        SettlementOptimizer.Plan p;
        try {
            p = SettlementOptimizer.plan(
                    clean,
                    fund,
                    custodian == null ? null : custodian.toHexString(),
                    order,
                    reserved.stream()
                            .map(r -> new SettlementOptimizer.InFlight(
                                    r.fromMemberId() == null
                                            ? null
                                            : r.fromMemberId().toHexString(),
                                    r.toMemberId().toHexString(),
                                    r.amount()))
                            .toList());
        } catch (FinanceRuleException e) {
            throw new IllegalStateException("Ledger of group " + groupId + " does not reconcile", e);
        }
        List<SettlementPlan.Step> steps = new ArrayList<>();
        for (SettlementOptimizer.Retained r : p.retained()) {
            steps.add(new SettlementPlan.Step(
                    String.valueOf(steps.size() + 1),
                    SettlementPlan.RETAIN,
                    null,
                    new ObjectId(r.memberId()),
                    r.amount()));
        }
        for (SettlementOptimizer.Instruction i : p.instructions()) {
            steps.add(new SettlementPlan.Step(
                    String.valueOf(steps.size() + 1),
                    i.fromFund() ? SettlementPlan.FUND_PAYOUT : SettlementPlan.TRANSFER,
                    i.fromFund() ? null : new ObjectId(i.fromMemberId()),
                    new ObjectId(i.toMemberId()),
                    i.amount()));
        }
        BigDecimal receivable = Amounts.sum(
                p.outstanding().values().stream().filter(v -> v.signum() > 0).toList());
        BigDecimal payable = Amounts.sum(p.outstanding().values().stream()
                        .filter(v -> v.signum() < 0)
                        .toList())
                .negate();
        String status = steps.isEmpty()
                ? SettlementPlan.COMPLETED
                : published ? SettlementPlan.PUBLISHED : SettlementPlan.PROVISIONAL;
        return new SettlementPlan(
                new ObjectId(),
                groupId,
                version,
                seq,
                status,
                Map.copyOf(clean),
                Map.copyOf(p.outstanding()),
                Amounts.of(fund),
                p.fundRemaining(),
                custodian,
                List.copyOf(steps),
                reserved.stream()
                        .map(r -> new SettlementPlan.Reserved(
                                r.paymentId(), r.fromMemberId(), r.toMemberId(), Amounts.of(r.amount())))
                        .toList(),
                Amounts.of(receivable),
                Amounts.of(payable),
                SettlementOptimizer.ALGORITHM,
                Instant.now(clock),
                null,
                null);
    }

    private List<PaymentsInFlight.Payment> reserved(ObjectId groupId) {
        List<PaymentsInFlight.Payment> all = new ArrayList<>();
        for (PaymentsInFlight source : inFlight) {
            all.addAll(source.inFlight(groupId));
        }
        all.sort(Comparator.comparing(PaymentsInFlight.Payment::paymentId));
        return all;
    }

    private static boolean sameReserved(List<SettlementPlan.Reserved> stored, List<PaymentsInFlight.Payment> now) {
        if (stored.size() != now.size()) {
            return false;
        }
        for (int i = 0; i < now.size(); i++) {
            if (!stored.get(i).paymentId().equals(now.get(i).paymentId())
                    || stored.get(i).amount().compareTo(now.get(i).amount()) != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameAmounts(Map<String, BigDecimal> a, Map<String, BigDecimal> b) {
        if (!a.keySet().equals(b.keySet())) {
            return false;
        }
        return a.entrySet().stream().allMatch(e -> e.getValue().compareTo(b.get(e.getKey())) == 0);
    }

    private static ObjectId custodian(MemberContext ctx) {
        return ctx.group().fund().enabled() ? ctx.group().fund().custodianMemberId() : null;
    }

    private static void requireAdmin(MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can do this");
        }
    }

    /** Whether a member may see every member's part of the plan (Q11). */
    public static boolean seesEverything(MemberContext ctx) {
        return ctx.isAdmin() || ctx.group().settings().membersSeeAllBalances();
    }
}
