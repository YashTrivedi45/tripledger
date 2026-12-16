package app.tripledger.payment.application;

import app.tripledger.file.application.Receipt;
import app.tripledger.file.application.ReceiptService;
import app.tripledger.finance.application.FinanceErrors;
import app.tripledger.finance.application.FinanceEvents;
import app.tripledger.finance.application.MoneyText;
import app.tripledger.finance.application.PostedJournal;
import app.tripledger.finance.application.Roster;
import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import app.tripledger.payment.domain.PaymentMethod;
import app.tripledger.payment.domain.PaymentRules;
import app.tripledger.payment.domain.PaymentStatus;
import app.tripledger.payment.domain.Upi;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import app.tripledger.platform.outbox.Recipients;
import app.tripledger.platform.ratelimit.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Settlement payments (docs/ARCHITECTURE.md §7.2). Nothing here can see a bank account: a payment counts only when
 * the person who received it (or an admin) confirms it. Until then it is reserved in the plan so nobody pays twice.
 *
 * <ul>
 *   <li>UPI: the payer starts it ({@link #startUpi}) → INITIATED with a UPI link/QR → "I've paid" ({@link #claim},
 *       optionally with the bank's UTR) → CLAIMED → the receiver confirms, or disputes.
 *   <li>Cash or bank transfer, recorded after the fact ({@link #record}): CLAIMED, or CONFIRMED at once when the
 *       receiver or an admin records it.
 * </ul>
 */
@ApplicationScoped
public class SettlementPaymentService {

    public record RecordInput(
            String settlementId, String stepId, BigDecimal amount, String method, String utr, String note) {}

    /** A payment with what the caller may do with it. */
    public record View(
            SettlementPayment payment,
            boolean canClaim,
            boolean canConfirm,
            boolean canDispute,
            boolean canCancel,
            boolean canPayWithUpi) {}

    /** What the payer's phone needs to open their UPI app, or to show a QR code to scan. */
    public record UpiLink(
            String uri,
            String qrPngBase64,
            String payeeName,
            String payeeVpa,
            BigDecimal amount,
            String txnRef,
            Instant expiresAt) {}

    private final SettlementPaymentRepository payments;
    private final SettlementService settlements;
    private final UpiIdService upiIds;
    private final ReceiptService receipts;
    private final QrRenderer qr;
    private final PaymentConfig config;
    private final RateLimiter rateLimiter;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    SettlementPaymentService(
            SettlementPaymentRepository payments,
            SettlementService settlements,
            UpiIdService upiIds,
            ReceiptService receipts,
            QrRenderer qr,
            PaymentConfig config,
            RateLimiter rateLimiter,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.payments = payments;
        this.settlements = settlements;
        this.upiIds = upiIds;
        this.receipts = receipts;
        this.qr = qr;
        this.config = config;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public Roster roster(MemberContext ctx) {
        return settlements.roster(ctx);
    }

    // ---- starting a payment ----------------------------------------------------------------------------------------

    /** Records a payment made by cash, bank transfer or UPI outside the app. */
    @MongoTransactional
    public View record(MemberContext ctx, RecordInput in) {
        PaymentMethod method = method(in.method());
        Target t = target(ctx, in.settlementId(), in.stepId(), in.amount());
        if (!PaymentRules.mayRecord(t.isExecutor(ctx), t.isReceiver(ctx), ctx.isAdmin())) {
            throw ApiException.forbidden("Only the payer, the receiver or an admin can record this payment");
        }
        String utr = null;
        if (in.utr() != null && !in.utr().isBlank()) {
            if (method != PaymentMethod.UPI && method != PaymentMethod.BANK_TRANSFER) {
                throw ApiException.invalid("utr", "A bank reference only applies to UPI or bank transfers");
            }
            utr = requireUtr(in.utr());
        }
        Instant now = Instant.now(clock);
        SettlementPayment payment =
                newPayment(ctx, t, method, PaymentStatus.CLAIMED, null, utr, null, blank(in.note()), now);
        insert(payment);
        audit(ctx, "PAYMENT_RECORDED", payment, Map.of("method", method.name()));
        boolean confirmNow = PaymentRules.confirmsOnRecord(t.isReceiver(ctx), ctx.isAdmin());
        if (confirmNow) {
            payment = confirm(ctx, payment, "Recorded by the receiver or an admin");
        }
        // The plan's next version takes the payment into account (reserved, or posted). Two people recording against
        // the same version race on that version number; the loser starts over and is told the plan changed.
        settlements.current(ctx);
        if (!confirmNow) {
            Roster roster = roster(ctx);
            publish(
                    ctx,
                    FinanceEvents.SETTLEMENT_PAYMENT_CLAIMED,
                    payment,
                    roster.name(ctx.memberId()) + " says " + describe(roster, payment) + ". "
                            + roster.name(payment.toMemberId()) + ", please confirm you received it.",
                    List.of(payment.toMemberId()),
                    false);
        }
        return view(ctx, payment);
    }

    /** The payer starts a UPI payment: reserved now, and a link/QR for their UPI app. */
    @MongoTransactional
    public View startUpi(MemberContext ctx, String settlementId, String stepId, BigDecimal amount) {
        Target t = target(ctx, settlementId, stepId, amount);
        if (SettlementPlan.RETAIN.equals(t.step().kind())) {
            throw FinanceErrors.invalid("stepId", "nothing-to-send", "Keeping your share of the fund needs no payment");
        }
        if (!PaymentRules.mayInitiateUpi(t.isExecutor(ctx))) {
            throw ApiException.forbidden("Only the one paying can start a UPI payment");
        }
        if (!"INR".equals(ctx.group().currency())) {
            throw FinanceErrors.conflict("upi-inr-only", "UPI payments are in rupees only");
        }
        payeeUpi(ctx, t.step().toMemberId()); // fail now, not when the link is opened
        rateLimiter.check(
                "upi-link:" + ctx.memberId().toHexString(), config.upiLinksPerMemberPerHour(), Duration.ofHours(1));
        Instant now = Instant.now(clock);
        ObjectId id = new ObjectId();
        SettlementPayment payment = newPayment(
                ctx,
                t,
                PaymentMethod.UPI,
                PaymentStatus.INITIATED,
                // Unique per payment; UPI apps accept up to 35 characters.
                "TL" + id.toHexString().toUpperCase(Locale.ROOT),
                null,
                now.plus(config.initiatedTtl()),
                null,
                now,
                id);
        insert(payment);
        audit(ctx, "PAYMENT_INITIATED", payment, Map.of("method", "UPI", "upiTxnRef", payment.upiTxnRef()));
        settlements.current(ctx);
        return view(ctx, payment);
    }

    /** The UPI link and QR code for a started payment (the payer, or an admin helping them). */
    public UpiLink upiLink(MemberContext ctx, String rawId) {
        SettlementPayment p = find(ctx, rawId);
        if (p.method() != PaymentMethod.UPI || p.upiTxnRef() == null) {
            throw FinanceErrors.conflict("not-upi", "This payment was not made through a UPI link");
        }
        if (!ctx.memberId().equals(p.executorMemberId()) && !ctx.isAdmin()) {
            throw ApiException.forbidden("Only the one paying can open the payment link");
        }
        if (p.status() != PaymentStatus.INITIATED) {
            throw FinanceErrors.conflict("link-closed", "This payment is no longer waiting to be paid");
        }
        Roster roster = roster(ctx);
        UpiIdService.UpiId upi = payeeUpi(ctx, p.toMemberId());
        String payee = roster.name(p.toMemberId());
        String uri = Upi.payLink(
                upi.upiVpa(), payee, p.amount(), "TripLedger " + ctx.group().name(), p.upiTxnRef());
        String png = Base64.getEncoder().encodeToString(qr.png(uri, 480));
        return new UpiLink(uri, png, payee, upi.upiVpa(), p.amount(), p.upiTxnRef(), p.expiresAt());
    }

    // ---- moving a payment along -------------------------------------------------------------------------------------

    /** "I've paid", optionally with the bank's 12-digit UTR and a screenshot. */
    @MongoTransactional
    public View claim(MemberContext ctx, String rawId, String rawUtr, String rawReceiptId) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.CLAIMED) {
            return view(ctx, p);
        }
        if (!PaymentRules.mayClaim(
                p.status(), isExecutor(ctx, p), ctx.memberId().equals(p.recordedByMemberId()))) {
            throw statusOrRole(p, "Only the one paying can say it was paid");
        }
        if (Instant.now(clock).isAfter(p.expiresAt())) {
            throw FinanceErrors.conflict("link-expired", "This payment link expired; start the payment again");
        }
        String utr = rawUtr == null || rawUtr.isBlank() ? null : requireUtr(rawUtr);
        ObjectId evidence = null;
        if (rawReceiptId != null && !rawReceiptId.isBlank()) {
            Receipt r = receipts.get(ctx, rawReceiptId);
            if (!r.isReady()) {
                throw FinanceErrors.invalid(
                        "evidenceReceiptId", "receipt-not-ready", "Finish uploading the screenshot");
            }
            evidence = r.id();
        }
        Instant now = Instant.now(clock);
        var b = p.next(PaymentStatus.CLAIMED, ctx.memberId(), utr == null ? null : "UTR " + utr, now);
        b.utr = utr;
        b.evidenceReceiptId = evidence;
        SettlementPayment claimed = save(b.build());
        audit(ctx, "PAYMENT_CLAIMED", claimed, utr == null ? Map.of() : Map.of("utr", utr));
        Roster roster = roster(ctx);
        publish(
                ctx,
                FinanceEvents.SETTLEMENT_PAYMENT_CLAIMED,
                claimed,
                roster.name(ctx.memberId()) + " says " + describe(roster, claimed)
                        + (utr == null ? "" : " (UTR " + utr + ")") + ". " + roster.name(claimed.toMemberId())
                        + ", please confirm you received it.",
                List.of(claimed.toMemberId()),
                false);
        return view(ctx, claimed);
    }

    @MongoTransactional
    public View confirm(MemberContext ctx, String rawId) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.CONFIRMED) {
            return view(ctx, p);
        }
        if (!PaymentRules.mayConfirm(p.status(), isReceiver(ctx, p), ctx.isAdmin())) {
            throw statusOrRole(
                    p,
                    p.status() == PaymentStatus.DISPUTED
                            ? "Only an admin can settle a disputed payment"
                            : "Only the receiver or an admin can confirm this payment");
        }
        SettlementPayment confirmed =
                confirm(ctx, p, p.status() == PaymentStatus.DISPUTED ? "Dispute resolved by an admin: received" : null);
        settlements.current(ctx);
        return view(ctx, confirmed);
    }

    /** The receiver says the money did not arrive. An admin resolves it. */
    @MongoTransactional
    public View dispute(MemberContext ctx, String rawId, String reason) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.DISPUTED) {
            return view(ctx, p);
        }
        if (!PaymentRules.mayDispute(p.status(), isReceiver(ctx, p))) {
            throw statusOrRole(p, "Only the receiver can dispute this payment");
        }
        String why = blank(reason);
        if (why == null) {
            throw ApiException.invalid("reason", "Say what is wrong, e.g. the money has not arrived");
        }
        var b = p.next(PaymentStatus.DISPUTED, ctx.memberId(), why, Instant.now(clock));
        b.disputeReason = why;
        SettlementPayment disputed = save(b.build());
        audit(ctx, "PAYMENT_DISPUTED", disputed, Map.of("reason", why));
        Roster roster = roster(ctx);
        publish(
                ctx,
                FinanceEvents.SETTLEMENT_PAYMENT_DISPUTED,
                disputed,
                roster.name(ctx.memberId()) + " has not received "
                        + MoneyText.format(disputed.amount(), disputed.currency())
                        + " from " + roster.name(disputed.executorMemberId()) + ": \"" + why
                        + "\". An admin will sort it out.",
                List.of(disputed.executorMemberId()),
                true);
        return view(ctx, disputed);
    }

    @MongoTransactional
    public View cancel(MemberContext ctx, String rawId, String reason) {
        SettlementPayment p = find(ctx, rawId);
        if (p.status() == PaymentStatus.CANCELLED) {
            return view(ctx, p);
        }
        if (!mayCancel(ctx, p)) {
            throw statusOrRole(p, "Only the people involved or an admin can withdraw this payment");
        }
        Instant now = Instant.now(clock);
        String why = blank(reason);
        var b = p.next(PaymentStatus.CANCELLED, ctx.memberId(), note(why, p.utr()), now);
        b.closedByMemberId = ctx.memberId();
        b.closedAt = now;
        b.closeReason = why;
        b.utr = null; // free the reference (kept in the history) so a correct record can use it
        SettlementPayment cancelled = save(b.build());
        Map<String, Object> details = new LinkedHashMap<>();
        if (why != null) {
            details.put("reason", why);
        }
        audit(ctx, "PAYMENT_CANCELLED", cancelled, details);
        if (p.status() != PaymentStatus.INITIATED) { // a link nobody used is not news
            Roster roster = roster(ctx);
            List<ObjectId> others = new ArrayList<>();
            for (ObjectId m : List.of(cancelled.executorMemberId(), cancelled.toMemberId())) {
                if (!m.equals(ctx.memberId()) && !others.contains(m)) {
                    others.add(m);
                }
            }
            publish(
                    ctx,
                    FinanceEvents.SETTLEMENT_PAYMENT_CANCELLED,
                    cancelled,
                    roster.name(ctx.memberId()) + " withdrew the payment record: " + describe(roster, cancelled) + ".",
                    others,
                    false);
        }
        settlements.current(ctx);
        return view(ctx, cancelled);
    }

    /** Started UPI payments nobody claimed in time: release the reservation. */
    @MongoTransactional
    public int expireLapsed(int limit) {
        Instant now = Instant.now(clock);
        int n = 0;
        for (SettlementPayment p : payments.expiredInitiated(now, limit)) {
            var b = p.next(PaymentStatus.EXPIRED, null, "Not paid within the time limit", now);
            b.closedAt = now;
            b.closeReason = "expired";
            if (payments.updateIfVersion(b.build()).isPresent()) {
                audit.record(new AuditWriter.Entry(
                        p.groupId(),
                        null,
                        null,
                        "PAYMENT_EXPIRED",
                        "payment",
                        p.id(),
                        Map.of("upiTxnRef", p.upiTxnRef())));
                n++;
            }
        }
        return n;
    }

    /** Claimed payments nobody has confirmed since {@code before}, across groups (for reminders). */
    public List<SettlementPayment> awaitingConfirmation(Instant before, int limit) {
        return payments.claimedBefore(before, limit);
    }

    // ---- reading -------------------------------------------------------------------------------------------------

    public View get(MemberContext ctx, String rawId) {
        SettlementPayment p = find(ctx, rawId);
        if (!SettlementService.seesEverything(ctx) && !p.involves(ctx.memberId())) {
            throw ApiException.notFound("Payment");
        }
        return view(ctx, p);
    }

    /**
     * Payment history. Members see the payments they take part in; admins (or everyone, if the group shares
     * balances) see all. {@code status}: comma-separated; {@code memberId}: payments that member pays or receives.
     */
    public List<View> list(MemberContext ctx, String status, String rawMemberId) {
        List<PaymentStatus> filter = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            for (String s : status.split(",")) {
                try {
                    filter.add(PaymentStatus.valueOf(s.trim().toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    throw ApiException.invalid("status", "Unknown status: " + s.trim());
                }
            }
        }
        ObjectId member = rawMemberId == null || rawMemberId.isBlank() ? null : Ids.parse(rawMemberId, "Member");
        boolean all = SettlementService.seesEverything(ctx);
        return payments.list(ctx.groupId(), filter, 500).stream()
                .filter(p -> all || p.involves(ctx.memberId()))
                .filter(p -> member == null || p.involves(member))
                .map(p -> view(ctx, p))
                .toList();
    }

    /** Admin: every payment in the group, in every status, oldest first (for the export). */
    public List<SettlementPayment> all(MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can export payments");
        }
        List<SettlementPayment> out = new ArrayList<>(payments.list(ctx.groupId(), List.of(), 100_000));
        out.sort(java.util.Comparator.comparing(SettlementPayment::id));
        return out;
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private record Target(SettlementPlan plan, SettlementPlan.Step step, ObjectId executor, BigDecimal amount) {
        boolean isExecutor(MemberContext ctx) {
            return ctx.memberId().equals(executor);
        }

        boolean isReceiver(MemberContext ctx) {
            return ctx.memberId().equals(step.toMemberId());
        }
    }

    /** The step of the current plan the payment is for, and a valid amount for it. */
    private Target target(MemberContext ctx, String settlementId, String stepId, BigDecimal rawAmount) {
        if (!ctx.group().acceptsFinancialChanges()) {
            throw FinanceErrors.conflict(
                    "group-closed", "This group is settled or archived; its records can no longer change");
        }
        SettlementPlan plan = settlements.current(ctx);
        if (settlementId == null || !plan.id().toHexString().equals(settlementId)) {
            throw FinanceErrors.conflict("plan-changed", "The settlement plan changed; review the new one");
        }
        SettlementPlan.Step step = plan.step(stepId == null ? "" : stepId)
                .orElseThrow(() -> FinanceErrors.invalid("stepId", "unknown-step", "No such step in this plan"));
        BigDecimal amount = PaymentRules.validAmount(rawAmount);
        if (amount == null) {
            throw FinanceErrors.invalid("amount", "invalid-amount", "Enter an amount above zero, in rupees and paise");
        }
        if (amount.compareTo(step.amount()) > 0) {
            throw FinanceErrors.invalid(
                    "amount",
                    "more-than-due",
                    "This step is "
                            + MoneyText.format(step.amount(), ctx.group().currency()) + "; pay at most that");
        }
        ObjectId executor = step.fromFund() ? plan.custodianMemberId() : step.fromMemberId();
        return new Target(plan, step, executor, amount);
    }

    private SettlementPayment newPayment(
            MemberContext ctx,
            Target t,
            PaymentMethod method,
            PaymentStatus status,
            String upiTxnRef,
            String utr,
            Instant expiresAt,
            String note,
            Instant now) {
        return newPayment(ctx, t, method, status, upiTxnRef, utr, expiresAt, note, now, new ObjectId());
    }

    private SettlementPayment newPayment(
            MemberContext ctx,
            Target t,
            PaymentMethod method,
            PaymentStatus status,
            String upiTxnRef,
            String utr,
            Instant expiresAt,
            String note,
            Instant now,
            ObjectId id) {
        return new SettlementPayment(
                id,
                ctx.groupId(),
                t.plan().id(),
                t.plan().planVersion(),
                t.step().id(),
                t.step().kind(),
                t.step().fromMemberId(),
                t.step().toMemberId(),
                t.executor(),
                t.amount(),
                ctx.group().currency(),
                method,
                note,
                status,
                upiTxnRef,
                utr,
                null,
                expiresAt,
                ctx.memberId(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(new SettlementPayment.Change(status, now, ctx.memberId(), utr == null ? null : "UTR " + utr)),
                now,
                now,
                1);
    }

    private SettlementPayment confirm(MemberContext ctx, SettlementPayment p, String note) {
        Roster roster = roster(ctx);
        PostedJournal posted = settlements.postPayment(
                ctx, p.id(), p.fromMemberId(), p.toMemberId(), p.amount(), "Settlement: " + describe(roster, p));
        Instant now = Instant.now(clock);
        var b = p.next(PaymentStatus.CONFIRMED, ctx.memberId(), note, now);
        b.confirmedByMemberId = ctx.memberId();
        b.confirmedAt = now;
        b.journalId = posted.id();
        SettlementPayment confirmed = save(b.build());
        audit(
                ctx,
                "PAYMENT_CONFIRMED",
                confirmed,
                Map.of("journalId", posted.id().toHexString(), "ledgerSeq", posted.seq()));
        return confirmed;
    }

    private void insert(SettlementPayment p) {
        try {
            payments.insert(p);
        } catch (SettlementPaymentRepository.DuplicateUtrException e) {
            throw utrUsed();
        }
    }

    private SettlementPayment save(SettlementPayment p) {
        try {
            return payments.updateIfVersion(p).orElseThrow(FinanceErrors::stale);
        } catch (SettlementPaymentRepository.DuplicateUtrException e) {
            throw utrUsed();
        }
    }

    private static ApiException utrUsed() {
        return FinanceErrors.conflict("utr-used", "This bank reference (UTR) is already on another payment");
    }

    private UpiIdService.UpiId payeeUpi(MemberContext ctx, ObjectId payeeId) {
        Member payee = settlements.roster(ctx).find(payeeId).orElseThrow(() -> ApiException.notFound("Member"));
        return upiIds.resolve(ctx, payee)
                .orElseThrow(() -> FinanceErrors.conflict(
                        "payee-no-upi",
                        payee.displayName() + " has no UPI ID yet. They (or an admin) can add one, or record a"
                                + " cash or bank payment instead."));
    }

    private static PaymentMethod method(String raw) {
        if (raw == null || raw.isBlank()) {
            return PaymentMethod.CASH;
        }
        try {
            return PaymentMethod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("method", "Use UPI, CASH, BANK_TRANSFER or OTHER");
        }
    }

    private static String requireUtr(String raw) {
        String utr = Upi.normalizeUtr(raw);
        if (utr == null) {
            throw ApiException.invalid("utr", "The UTR is the 12-digit number your UPI app shows after paying");
        }
        return utr;
    }

    private ApiException statusOrRole(SettlementPayment p, String roleMessage) {
        if (!p.status().isOpen()) {
            return FinanceErrors.conflict(
                    "payment-" + p.status().name().toLowerCase(Locale.ROOT),
                    switch (p.status()) {
                        case CONFIRMED -> "This payment is already confirmed";
                        case CANCELLED -> "This payment was withdrawn";
                        case EXPIRED -> "This payment link expired";
                        default -> "This payment can no longer change";
                    });
        }
        return ApiException.forbidden(roleMessage);
    }

    private SettlementPayment find(MemberContext ctx, String rawId) {
        return payments.findById(ctx.groupId(), Ids.parse(rawId, "Payment"))
                .orElseThrow(() -> ApiException.notFound("Payment"));
    }

    private View view(MemberContext ctx, SettlementPayment p) {
        boolean executor = isExecutor(ctx, p);
        boolean receiver = isReceiver(ctx, p);
        boolean recorder = ctx.memberId().equals(p.recordedByMemberId());
        return new View(
                p,
                PaymentRules.mayClaim(p.status(), executor, recorder),
                PaymentRules.mayConfirm(p.status(), receiver, ctx.isAdmin()),
                PaymentRules.mayDispute(p.status(), receiver),
                mayCancel(ctx, p),
                p.status() == PaymentStatus.INITIATED && p.upiTxnRef() != null && (executor || ctx.isAdmin()));
    }

    private static boolean isExecutor(MemberContext ctx, SettlementPayment p) {
        return ctx.memberId().equals(p.executorMemberId());
    }

    private static boolean isReceiver(MemberContext ctx, SettlementPayment p) {
        return ctx.memberId().equals(p.toMemberId());
    }

    private static boolean mayCancel(MemberContext ctx, SettlementPayment p) {
        ObjectId me = ctx.memberId();
        return PaymentRules.mayCancel(
                p.status(),
                me.equals(p.executorMemberId()),
                me.equals(p.toMemberId()),
                me.equals(p.recordedByMemberId()),
                ctx.isAdmin());
    }

    private static String describe(Roster roster, SettlementPayment p) {
        String amount = MoneyText.format(p.amount(), p.currency());
        String how = switch (p.method()) {
            case UPI -> " by UPI";
            case BANK_TRANSFER -> " by bank transfer";
            case CASH -> " in cash";
            case OTHER -> "";
        };
        if (!p.fromFund()) {
            return roster.name(p.fromMemberId()) + " paid " + roster.name(p.toMemberId()) + " " + amount + how;
        }
        if (p.toMemberId().equals(p.executorMemberId())) {
            return roster.name(p.toMemberId()) + " kept " + amount + " of the common fund";
        }
        return roster.name(p.executorMemberId()) + " paid " + roster.name(p.toMemberId()) + " " + amount + how
                + " from the common fund";
    }

    /**
     * Outbox event: {@code text} for the chat, plus who should be notified (never the person who acted). The
     * notification module reads {@code notifyMemberIds} / {@code notifyAdmins}.
     */
    private void publish(
            MemberContext ctx,
            String type,
            SettlementPayment p,
            String text,
            List<ObjectId> notify,
            boolean notifyAdmins) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", text);
        payload.put("paymentId", p.id().toHexString());
        Recipients.add(payload, ctx.memberId(), notify, notifyAdmins, false);
        outbox.publish(ctx.groupId(), type, payload);
    }

    private void audit(MemberContext ctx, String action, SettlementPayment p, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("amount", p.amount().toPlainString());
        details.put("from", p.fromMemberId() == null ? "FUND" : p.fromMemberId().toHexString());
        details.put("to", p.toMemberId().toHexString());
        details.put("planVersion", p.planVersion());
        details.put("status", p.status().name());
        details.putAll(extra);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "payment", p.id(), details));
    }

    private static String note(String reason, String utr) {
        if (utr == null) {
            return reason;
        }
        return (reason == null ? "" : reason + " · ") + "UTR " + utr;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
