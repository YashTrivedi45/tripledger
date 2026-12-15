package app.tripledger.chat.application;

import app.tripledger.group.application.GroupEvents;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Set;

/** Turns membership events into system messages in the group chat ("Kedar joined the group"). */
@ApplicationScoped
class MemberEventsHandler implements OutboxHandler {

    private final MessageWriter writer;

    MemberEventsHandler(MessageWriter writer) {
        this.writer = writer;
    }

    @Override
    public Set<String> types() {
        return Set.of(
                GroupEvents.MEMBER_JOINED,
                GroupEvents.MEMBER_LEFT,
                GroupEvents.MEMBER_REMOVED,
                GroupEvents.MEMBERS_ADDED);
    }

    @Override
    public void handle(OutboxEvent event) {
        if (event.groupId() == null) {
            return;
        }
        String text = text(event);
        if (text != null) {
            // Keyed by the event id: a redelivered event does not post twice.
            writer.postSystem(event.groupId(), "sys-" + event.id().toHexString(), text);
        }
    }

    static String text(OutboxEvent e) {
        String name = e.string("displayName");
        return switch (e.type()) {
            case GroupEvents.MEMBER_JOINED -> name + " joined the group";
            case GroupEvents.MEMBER_LEFT -> name + " left the group";
            case GroupEvents.MEMBER_REMOVED -> name + " was removed from the group";
            case GroupEvents.MEMBERS_ADDED -> {
                Object names = e.payload().get("names");
                if (!(names instanceof List<?> list) || list.isEmpty()) {
                    yield null;
                }
                yield (list.size() == 1 ? list.getFirst() + " was" : joinNames(list) + " were") + " added to the group";
            }
            default -> null;
        };
    }

    private static String joinNames(List<?> names) {
        if (names.size() <= 4) {
            List<String> s = names.stream().map(String::valueOf).toList();
            return String.join(", ", s.subList(0, s.size() - 1)) + " and " + s.getLast();
        }
        return names.get(0) + ", " + names.get(1) + " and " + (names.size() - 2) + " others";
    }
}
