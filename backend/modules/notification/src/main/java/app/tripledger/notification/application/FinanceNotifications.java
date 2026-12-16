package app.tripledger.notification.application;

import app.tripledger.finance.application.FinanceEvents;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.notification.domain.NotificationType;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import app.tripledger.platform.outbox.Recipients;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bson.types.ObjectId;

/**
 * Turns money events into notifications for the people they concern (the event names them; see {@link Recipients}).
 * The chat already shows every event to everyone; a notification is for what someone needs to act on or know.
 */
@ApplicationScoped
class FinanceNotifications implements OutboxHandler {

    private record Kind(NotificationType type, String title, String screen, String idKey) {}

    private static final Map<String, Kind> KINDS = Map.ofEntries(
            Map.entry(
                    FinanceEvents.EXPENSE_PROPOSED,
                    new Kind(NotificationType.CONFIRMATION_REQUEST, "Confirm an expense", "expense", "expenseId")),
            Map.entry(
                    FinanceEvents.EXPENSE_CONFIRMED,
                    new Kind(NotificationType.EXPENSE_CONFIRMED, "Expense confirmed", "expense", "expenseId")),
            Map.entry(
                    FinanceEvents.EXPENSE_REJECTED,
                    new Kind(NotificationType.UPDATE, "Expense rejected", "expense", "expenseId")),
            Map.entry(
                    FinanceEvents.EXPENSE_REVERSED,
                    new Kind(NotificationType.UPDATE, "Expense cancelled", "expense", "expenseId")),
            Map.entry(
                    FinanceEvents.CONTRIBUTION_PROPOSED,
                    new Kind(
                            NotificationType.CONFIRMATION_REQUEST, "Confirm money received", "fund", "contributionId")),
            Map.entry(
                    FinanceEvents.CONTRIBUTION_CONFIRMED,
                    new Kind(NotificationType.CONTRIBUTION, "Contribution confirmed", "fund", "contributionId")),
            Map.entry(
                    FinanceEvents.CONTRIBUTION_REJECTED,
                    new Kind(NotificationType.CONTRIBUTION, "Contribution not confirmed", "fund", "contributionId")),
            Map.entry(
                    FinanceEvents.CONTRIBUTION_REVERSED,
                    new Kind(NotificationType.CONTRIBUTION, "Contribution cancelled", "fund", "contributionId")),
            Map.entry(
                    FinanceEvents.SETTLEMENT_PUBLISHED,
                    new Kind(NotificationType.SETTLEMENT_CHANGED, "Time to settle up", "settle", "settlementId")),
            Map.entry(
                    FinanceEvents.SETTLEMENT_PAYMENT_CLAIMED,
                    new Kind(
                            NotificationType.CONFIRMATION_REQUEST,
                            "Did you receive a payment?",
                            "settle",
                            "paymentId")),
            Map.entry(
                    FinanceEvents.SETTLEMENT_PAYMENT_POSTED,
                    new Kind(NotificationType.PAYMENT_RECEIVED, "Payment confirmed", "settle", "paymentId")),
            Map.entry(
                    FinanceEvents.SETTLEMENT_PAYMENT_DISPUTED,
                    new Kind(NotificationType.PAYMENT_DISPUTED, "Payment disputed", "settle", "paymentId")),
            Map.entry(
                    FinanceEvents.SETTLEMENT_PAYMENT_CANCELLED,
                    new Kind(NotificationType.UPDATE, "Payment withdrawn", "settle", "paymentId")));

    private final NotificationService notifications;
    private final GroupAccessService access;

    FinanceNotifications(NotificationService notifications, GroupAccessService access) {
        this.notifications = notifications;
        this.access = access;
    }

    @Override
    public Set<String> types() {
        return KINDS.keySet();
    }

    @Override
    public void handle(OutboxEvent event) {
        Kind kind = KINDS.get(event.type());
        String text = event.string("text");
        if (kind == null || event.groupId() == null || text == null) {
            return;
        }
        var members = Recipients.members(event);
        boolean admins = Recipients.admins(event);
        boolean everyone = Recipients.everyone(event);
        if (members.isEmpty() && !admins && !everyone) {
            return;
        }
        ObjectId actor = Recipients.actor(event);
        Optional<MemberContext> ctx = (actor == null
                        ? Optional.<MemberContext>empty()
                        : access.memberContext(event.groupId(), actor))
                .or(() -> access.adminContext(event.groupId()));
        if (ctx.isEmpty()) {
            return; // group gone
        }
        Map<String, String> data = new LinkedHashMap<>();
        data.put("groupId", event.groupId().toHexString());
        data.put("screen", kind.screen());
        String id = event.string(kind.idKey());
        if (id != null) {
            data.put("id", id);
        }
        notifications.notifyMembers(
                ctx.get(),
                members,
                admins,
                everyone,
                actor,
                kind.type(),
                ctx.get().group().name() + " · " + kind.title(),
                text,
                data,
                "evt:" + event.id().toHexString());
    }
}
