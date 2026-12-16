package app.tripledger.notification.api;

import app.tripledger.group.application.GroupAccessService;
import app.tripledger.notification.application.Reminders;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/reminders")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Notifications")
public class ReminderResource {

    public record ReminderResponse(int notified) {}

    private final Reminders reminders;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    ReminderResource(Reminders reminders, GroupAccessService access, CurrentUser currentUser) {
        this.reminders = reminders;
        this.access = access;
        this.currentUser = currentUser;
    }

    @POST
    @Operation(summary = "Admin: remind everyone with a payment to make or confirm")
    public ReminderResponse remind(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return new ReminderResponse(reminders.remindNow(ctx));
    }
}
