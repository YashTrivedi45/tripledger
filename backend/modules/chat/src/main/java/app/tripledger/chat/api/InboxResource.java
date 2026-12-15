package app.tripledger.chat.api;

import app.tripledger.chat.application.InboxService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/chats")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Chat")
public class InboxResource {

    private final InboxService inbox;
    private final CurrentUser currentUser;

    InboxResource(InboxService inbox, CurrentUser currentUser) {
        this.inbox = inbox;
        this.currentUser = currentUser;
    }

    public record InboxEntry(
            String groupId,
            String groupName,
            boolean readOnly,
            int memberCount,
            String myMemberId,
            MessageResponse lastMessage,
            long unreadCount,
            Instant activityAt) {}

    @GET
    @Operation(summary = "My group chats with the latest message and unread count, most recent first")
    public List<InboxEntry> inbox() {
        return inbox.inbox(currentUser.userId()).stream()
                .map(e -> new InboxEntry(
                        e.group().id().toHexString(),
                        e.group().name(),
                        e.group().isReadOnly(),
                        e.group().memberCount(),
                        e.myMemberId().toHexString(),
                        e.lastMessage() == null ? null : MessageResponse.from(e.lastMessage()),
                        e.unread(),
                        e.activityAt()))
                .toList();
    }
}
