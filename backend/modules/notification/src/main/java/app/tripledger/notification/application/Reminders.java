package app.tripledger.notification.application;

import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.notification.domain.NotificationType;
import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentService;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.ratelimit.RateLimiter;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * Settle-up reminders: people with payments still to make in a shared plan, and receivers who have not confirmed a
 * claimed payment. Automatic ones go out at most once a day per person and group; an admin can also send them.
 */
@ApplicationScoped
public class Reminders {

    private static final Logger LOG = Logger.getLogger(Reminders.class);

    private final SettlementService settlements;
    private final SettlementPaymentService payments;
    private final NotificationService notifications;
    private final GroupAccessService access;
    private final NotificationConfig config;
    private final RateLimiter rateLimiter;
    private final AuditWriter audit;
    private final Clock clock;

    Reminders(
            SettlementService settlements,
            SettlementPaymentService payments,
            NotificationService notifications,
            GroupAccessService access,
            NotificationConfig config,
            RateLimiter rateLimiter,
            AuditWriter audit,
            Clock clock) {
        this.settlements = settlements;
        this.payments = payments;
        this.notifications = notifications;
        this.access = access;
        this.config = config;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    /** Admin: remind everyone with a payment to make or confirm in this group now. Returns how many were told. */
    public int remindNow(MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can send reminders");
        }
        rateLimiter.check(
                "reminders:" + ctx.groupId().toHexString(), config.manualRemindersPerHour(), Duration.ofHours(1));
        String stamp = "manual:" + Instant.now(clock).toEpochMilli();
        int n = remindPayers(ctx, stamp, null, ctx.memberId())
                + remindReceivers(ctx, stamp, Instant.now(clock), ctx.memberId());
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "REMINDERS_SENT",
                "group",
                ctx.groupId(),
                Map.of("notified", n)));
        return n;
    }

    @Scheduled(
            every = "${tripledger.notifications.reminder-every:1h}",
            delayed = "${tripledger.notifications.reminder-delay:5m}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduled() {
        try {
            runDaily();
        } catch (RuntimeException e) {
            LOG.warn("Reminder run failed", e);
        }
    }

    /** One pass of the automatic reminders; the day in the dedupe key keeps it to once a day. */
    public int runDaily() {
        Instant now = Instant.now(clock);
        String day = "day:" + LocalDate.ofInstant(now, ZoneOffset.UTC);
        int n = 0;
        for (ObjectId groupId : settlements.groupsSettlingUp(1000)) {
            var ctx = access.adminContext(groupId);
            if (ctx.isPresent()) {
                n += remindPayers(ctx.get(), day, now.minus(config.remindPayersAfter()), null);
            }
        }
        Instant before = now.minus(config.remindReceiversAfter());
        Set<ObjectId> groups = new LinkedHashSet<>();
        for (SettlementPayment p : payments.awaitingConfirmation(before, 1000)) {
            groups.add(p.groupId());
        }
        for (ObjectId groupId : groups) {
            var ctx = access.adminContext(groupId);
            if (ctx.isPresent()) {
                n += remindReceivers(ctx.get(), day, before, null);
            }
        }
        return n;
    }

    /** Those who still have to pay in the shared plan ({@code publishedBefore} null: whenever it was shared). */
    private int remindPayers(MemberContext ctx, String stamp, Instant publishedBefore, ObjectId except) {
        SettlementPlan plan = settlements.current(ctx);
        if (!SettlementPlan.PUBLISHED.equals(plan.status())
                || (publishedBefore != null
                        && (plan.publishedAt() == null || plan.publishedAt().isAfter(publishedBefore)))) {
            return 0;
        }
        Set<ObjectId> payers = new LinkedHashSet<>();
        for (SettlementPlan.Step s : plan.steps()) {
            if (!SettlementPlan.RETAIN.equals(s.kind())) {
                payers.add(s.fromFund() ? plan.custodianMemberId() : s.fromMemberId());
            }
        }
        int n = 0;
        for (ObjectId m : payers) {
            n += notifications.notifyMembers(
                    ctx,
                    List.of(m),
                    false,
                    false,
                    except,
                    NotificationType.PAYMENT_REMINDER,
                    ctx.group().name() + " · Settle up",
                    "You still have payments to make. Open Settle up to see them and pay by UPI or record cash.",
                    Map.of("groupId", ctx.groupId().toHexString(), "screen", "settle"),
                    "remind-pay:" + ctx.groupId().toHexString() + ":" + stamp);
        }
        return n;
    }

    /** Receivers of payments claimed before {@code before} and still not confirmed. */
    private int remindReceivers(MemberContext ctx, String stamp, Instant before, ObjectId except) {
        Set<ObjectId> receivers = new LinkedHashSet<>();
        for (SettlementPayment p : payments.awaitingConfirmation(before, 1000)) {
            if (p.groupId().equals(ctx.groupId())) {
                receivers.add(p.toMemberId());
            }
        }
        int n = 0;
        for (ObjectId m : receivers) {
            n += notifications.notifyMembers(
                    ctx,
                    List.of(m),
                    false,
                    false,
                    except,
                    NotificationType.CONFIRMATION_REQUEST,
                    ctx.group().name() + " · Please confirm",
                    "Someone says they paid you. Check your account and confirm, or dispute it if nothing arrived.",
                    Map.of("groupId", ctx.groupId().toHexString(), "screen", "settle"),
                    "remind-confirm:" + ctx.groupId().toHexString() + ":" + stamp);
        }
        return n;
    }
}
