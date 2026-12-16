package app.tripledger.payment.application;

import app.tripledger.finance.application.FinanceErrors;
import app.tripledger.finance.application.FinanceEvents;
import app.tripledger.finance.application.MoneyText;
import app.tripledger.finance.application.PostedJournal;
import app.tripledger.finance.application.Roster;
import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.payment.domain.PaymentRules;
import app.tripledger.payment.domain.PaymentStatus;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Manual settlement payments (docs/ARCHITECTURE.md §4.8): someone records that money moved for a step of the current
 * plan, the receiver (or an admin) confirms, and only then is it posted to the ledger. Until confirmed the amount is
 * reserved in the plan so nobody pays it twice. Nothing here verifies a bank transfer: confirmation is the receiver's
 * word, which is why the payer alone can never confirm.
 */
@ApplicationScoped
public class SettlementPaymentService {

    public record RecordInput(String settlementId, String stepId, BigDecimal amount, String note) {}

    /** A payment with what the caller may do with it. */
    public record View(SettlementPayment payment, boolean canConfirm, boolean canCancel) {}

    private final SettlementPaymentRepository payments;
    private final SettlementService settlements;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    SettlementPaymentService(
            SettlementPaymentRepository payments,
            SettlementService settlements,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.payments = payments;
        this.settlements = settlements;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public Roster roster(MemberContext ctx) {
        return settlements.roster(ctx);
    }

    @MongoTransactional
    public View record(MemberContext ctx, RecordInput in) {
        if (!ctx.group().acceptsFinancialChanges()) {
            throw FinanceErrors.conflict(
                    "group-closed", "This group is settled or archived; its records can no longer change");
        }
        SettlementPlan plan = settlements.current(ctx);
        if (in.settlementId() == null || !plan.id().toHexString().equals(in.settlementId())) {
            throw FinanceErrors.conflict("plan-changed", "The settlement plan changed; review the new one");
        }
        SettlementPlan.Step step = plan.step(in.stepId() == null ? "" : in.stepId())
                .orElseThrow(() -> FinanceErrors.invalid("stepId", "unknown-step", "No such step in this plan"));
        BigDecimal amount = PaymentRules.validAmount(in.amount());
        if (amount == null) {
            throw FinanceErrors.invalid("amount", "invalid-amount", "Enter an amount above zero, in rupees and paise");
        }
        if (amount.compareTo(step.amount()) > 0) {
            throw FinanceErrors.invalid(
                    "amount",
                    "more-than-due",
                    "This step is "
                            + MoneyText.format(step.amount(), ctx.group().currency()) + "; record at most that");
        }
        ObjectId executor = step.fromFund() ? plan.custodianMemberId() : step.fromMemberId();
        ObjectId me = ctx.memberId();
        boolean isExecutor = me.equals(executor);
        boolean isReceiver = me.equals(step.toMemberId());
        if (!PaymentRules.mayRecord(isExecutor, isReceiver, ctx.isAdmin())) {
            throw ApiException.forbidden("Only the payer, the receiver or an admin can record this payment");
        }
        Instant now = Instant.now(clock);
        SettlementPayment payment = new SettlementPayment(
                new ObjectId(),
                ctx.groupId(),
                plan.id(),
                plan.planVersion(),
                step.id(),
                step.kind(),
                step.fromMemberId(),
                step.toMemberId(),
                executor,
                amount,
                ctx.group().currency(),
                blankToNull(in.note()),
                PaymentStatus.CLAIMED,
                me,
                null,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                1);
        payments.insert(payment);
        audit(ctx, "PAYMENT_RECORDED", payment, Map.of("settlementId", plan.id().toHexString(), "stepId", step.id()));
        boolean confirmNow = PaymentRules.confirmsOnRecord(isReceiver, ctx.isAdmin());
        if (confirmNow) {
            payment = confirm(ctx, payment);
        }
        // The plan's next version takes the payment into account (reserved, or posted). Two people recording against
        // the same version race on that version number; the loser starts over and is told the plan changed.
        settlements.current(ctx);
        if (confirmNow) {
            return view(ctx, payment);
        }
        Roster roster = settlements.roster(ctx);
        String text = roster.name(me) + " says "
                + describe(roster, payment, ctx.group().currency()) + ". " + roster.name(payment.toMemberId())
                + ", please confirm you received it.";
        outbox.publish(
                ctx.groupId(),
                FinanceEvents.SETTLEMENT_PAYMENT_CLAIMED,
                Map.of("text", text, "paymentId", payment.id().toHexString()));
        return view(ctx, payment);
    }

    @MongoTransactional
    public View confirm(MemberContext ctx, String rawId) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.CONFIRMED) {
            return view(ctx, p);
        }
        if (p.status() != PaymentStatus.CLAIMED) {
            throw FinanceErrors.conflict("payment-cancelled", "This payment was withdrawn");
        }
        if (!PaymentRules.mayConfirm(ctx.memberId().equals(p.toMemberId()), ctx.isAdmin())) {
            throw ApiException.forbidden("Only the receiver or an admin can confirm this payment");
        }
        return view(ctx, confirm(ctx, p));
    }

    @MongoTransactional
    public View cancel(MemberContext ctx, String rawId, String reason) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.CANCELLED) {
            return view(ctx, p);
        }
        if (p.status() != PaymentStatus.CLAIMED) {
            throw FinanceErrors.conflict("payment-confirmed", "A confirmed payment cannot be withdrawn");
        }
        if (!mayCancel(ctx, p)) {
            throw ApiException.forbidden("Only the people involved or an admin can withdraw this payment");
        }
        Instant now = Instant.now(clock);
        SettlementPayment cancelled = payments.updateIfVersion(p.cancelled(ctx.memberId(), blankToNull(reason), now))
                .orElseThrow(FinanceErrors::stale);
        Map<String, Object> details = new LinkedHashMap<>();
        if (cancelled.cancelReason() != null) {
            details.put("reason", cancelled.cancelReason());
        }
        audit(ctx, "PAYMENT_CANCELLED", cancelled, details);
        Roster roster = settlements.roster(ctx);
        outbox.publish(
                ctx.groupId(),
                FinanceEvents.SETTLEMENT_PAYMENT_CANCELLED,
                Map.of(
                        "text",
                        roster.name(ctx.memberId()) + " withdrew the payment record: "
                                + describe(roster, cancelled, cancelled.currency()) + ".",
                        "paymentId",
                        cancelled.id().toHexString()));
        return view(ctx, cancelled);
    }

    public View get(MemberContext ctx, String rawId) {
        SettlementPayment p = find(ctx, rawId);
        if (!SettlementService.seesEverything(ctx) && !p.involves(ctx.memberId())) {
            throw ApiException.notFound("Payment");
        }
        return view(ctx, p);
    }

    /** Members see the payments they take part in; admins (or everyone, if the group shares balances) see all. */
    public List<View> list(MemberContext ctx, String status) {
        PaymentStatus filter = null;
        if (status != null && !status.isBlank()) {
            try {
                filter = PaymentStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("status", "Unknown status");
            }
        }
        boolean all = SettlementService.seesEverything(ctx);
        return payments.list(ctx.groupId(), filter, 500).stream()
                .filter(p -> all || p.involves(ctx.memberId()))
                .map(p -> view(ctx, p))
                .toList();
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private SettlementPayment confirm(MemberContext ctx, SettlementPayment p) {
        Roster roster = settlements.roster(ctx);
        PostedJournal posted = settlements.postPayment(
                ctx,
                p.id(),
                p.fromMemberId(),
                p.toMemberId(),
                p.amount(),
                "Settlement: " + describe(roster, p, p.currency()));
        SettlementPayment confirmed = payments.updateIfVersion(
                        p.confirmed(ctx.memberId(), posted.id(), Instant.now(clock)))
                .orElseThrow(FinanceErrors::stale);
        audit(
                ctx,
                "PAYMENT_CONFIRMED",
                confirmed,
                Map.of("journalId", posted.id().toHexString(), "ledgerSeq", posted.seq()));
        return confirmed;
    }

    private SettlementPayment find(MemberContext ctx, String rawId) {
        return payments.findById(ctx.groupId(), Ids.parse(rawId, "Payment"))
                .orElseThrow(() -> ApiException.notFound("Payment"));
    }

    private View view(MemberContext ctx, SettlementPayment p) {
        boolean open = p.status() == PaymentStatus.CLAIMED;
        return new View(
                p,
                open && PaymentRules.mayConfirm(ctx.memberId().equals(p.toMemberId()), ctx.isAdmin()),
                open && mayCancel(ctx, p));
    }

    private static boolean mayCancel(MemberContext ctx, SettlementPayment p) {
        ObjectId me = ctx.memberId();
        return PaymentRules.mayCancel(
                me.equals(p.executorMemberId()),
                me.equals(p.toMemberId()),
                me.equals(p.recordedByMemberId()),
                ctx.isAdmin());
    }

    private static String describe(Roster roster, SettlementPayment p, String currency) {
        String amount = MoneyText.format(p.amount(), currency);
        if (!p.fromFund()) {
            return roster.name(p.fromMemberId()) + " paid " + roster.name(p.toMemberId()) + " " + amount;
        }
        if (p.toMemberId().equals(p.executorMemberId())) {
            return roster.name(p.toMemberId()) + " kept " + amount + " of the common fund";
        }
        return roster.name(p.executorMemberId()) + " paid " + roster.name(p.toMemberId()) + " " + amount
                + " from the common fund";
    }

    private void audit(MemberContext ctx, String action, SettlementPayment p, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("amount", p.amount().toPlainString());
        details.put("from", p.fromMemberId() == null ? "FUND" : p.fromMemberId().toHexString());
        details.put("to", p.toMemberId().toHexString());
        details.put("planVersion", p.planVersion());
        details.putAll(extra);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "payment", p.id(), details));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
