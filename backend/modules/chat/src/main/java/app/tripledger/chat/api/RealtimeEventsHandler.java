package app.tripledger.chat.api;

import app.tripledger.chat.application.ChatEvents;
import app.tripledger.chat.application.ChatService;
import app.tripledger.finance.application.FinanceEvents;
import app.tripledger.group.application.GroupEvents;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import java.util.Set;

/** Pushes committed changes to connected clients. */
@ApplicationScoped
class RealtimeEventsHandler implements OutboxHandler {

    private final RealtimeHub hub;
    private final ChatService chat;

    RealtimeEventsHandler(RealtimeHub hub, ChatService chat) {
        this.hub = hub;
        this.chat = chat;
    }

    @Override
    public Set<String> types() {
        return Set.of(
                ChatEvents.MESSAGE_CREATED,
                ChatEvents.MESSAGE_UPDATED,
                ChatEvents.MESSAGE_DELETED,
                GroupEvents.MEMBER_JOINED,
                GroupEvents.MEMBERS_ADDED,
                GroupEvents.MEMBER_LEFT,
                GroupEvents.MEMBER_REMOVED,
                GroupEvents.GROUP_DELETED,
                FinanceEvents.EXPENSE_PROPOSED,
                FinanceEvents.EXPENSE_CONFIRMED,
                FinanceEvents.EXPENSE_REJECTED,
                FinanceEvents.EXPENSE_CORRECTED,
                FinanceEvents.EXPENSE_REVERSED,
                FinanceEvents.CONTRIBUTION_PROPOSED,
                FinanceEvents.CONTRIBUTION_CONFIRMED,
                FinanceEvents.CONTRIBUTION_REJECTED,
                FinanceEvents.CONTRIBUTION_REVERSED);
    }

    @Override
    public void handle(OutboxEvent e) {
        if (e.groupId() == null) {
            return;
        }
        if (FinanceEvents.ALL.contains(e.type())) {
            // Screens showing expenses, the fund or balances refresh themselves.
            hub.broadcast(e.groupId(), ChatSocket.event("finance.changed", e.groupId(), Map.of()), null);
            return;
        }
        switch (e.type()) {
            case ChatEvents.MESSAGE_CREATED, ChatEvents.MESSAGE_UPDATED, ChatEvents.MESSAGE_DELETED -> {
                var id = e.objectId("messageId");
                // Always send the message's current state: if it was edited again since, clients get the newest.
                chat.find(e.groupId(), id)
                        .ifPresent(m -> hub.broadcast(
                                e.groupId(),
                                ChatSocket.event(
                                        eventName(e.type()), e.groupId(), Map.of("message", MessageResponse.from(m))),
                                null));
            }
            case GroupEvents.MEMBER_LEFT, GroupEvents.MEMBER_REMOVED -> {
                var userId = e.objectId("userId");
                if (userId != null) {
                    hub.revoke(e.groupId(), userId);
                }
                hub.broadcast(e.groupId(), ChatSocket.event("members.changed", e.groupId(), Map.of()), null);
            }
            case GroupEvents.GROUP_DELETED -> hub.revoke(e.groupId(), null);
            default -> hub.broadcast(e.groupId(), ChatSocket.event("members.changed", e.groupId(), Map.of()), null);
        }
    }

    private static String eventName(String type) {
        return switch (type) {
            case ChatEvents.MESSAGE_CREATED -> "message.created";
            case ChatEvents.MESSAGE_UPDATED -> "message.updated";
            default -> "message.deleted";
        };
    }
}
