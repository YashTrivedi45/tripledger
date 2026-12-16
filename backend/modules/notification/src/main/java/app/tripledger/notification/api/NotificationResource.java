package app.tripledger.notification.api;

import app.tripledger.notification.application.Notification;
import app.tripledger.notification.application.NotificationService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/notifications")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Notifications")
public class NotificationResource {

    public record NotificationResponse(
            String id,
            String groupId,
            String type,
            String title,
            String body,
            Map<String, String> data,
            boolean read,
            Instant createdAt) {

        static NotificationResponse of(Notification n) {
            return new NotificationResponse(
                    n.id().toHexString(),
                    n.groupId() == null ? null : n.groupId().toHexString(),
                    n.type().name(),
                    n.title(),
                    n.body(),
                    n.data(),
                    n.readAt() != null,
                    n.createdAt());
        }
    }

    /** {@code nextBefore}: pass as {@code before} for the next page; null at the end. */
    public record FeedResponse(List<NotificationResponse> items, long unread, String nextBefore) {}

    /** {@code ids} empty or missing: mark all read. */
    public record ReadRequest(@Size(max = 200) List<String> ids) {}

    public record ReadResponse(long marked, long unread) {}

    private final NotificationService notifications;
    private final CurrentUser currentUser;

    NotificationResource(NotificationService notifications, CurrentUser currentUser) {
        this.notifications = notifications;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "My notifications, newest first")
    public FeedResponse feed(@QueryParam("before") String before, @QueryParam("limit") @DefaultValue("30") int limit) {
        var user = currentUser.userId();
        var items = notifications.feed(user, before, limit);
        int size = Math.max(1, Math.min(limit, 100));
        String next = items.size() == size ? items.get(items.size() - 1).id().toHexString() : null;
        return new FeedResponse(
                items.stream().map(NotificationResponse::of).toList(), notifications.unread(user), next);
    }

    @POST
    @Path("/read")
    @Operation(summary = "Mark notifications read")
    public ReadResponse read(@Valid @NotNull ReadRequest req) {
        var user = currentUser.userId();
        long marked = notifications.markRead(user, req.ids());
        return new ReadResponse(marked, notifications.unread(user));
    }
}
