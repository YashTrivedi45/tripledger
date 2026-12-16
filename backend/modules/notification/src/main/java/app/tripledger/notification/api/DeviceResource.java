package app.tripledger.notification.api;

import app.tripledger.notification.application.NotificationService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/me/devices/{deviceId}")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Notifications")
public class DeviceResource {

    public record DeviceRequest(
            @NotNull @Size(max = 300) String expoPushToken,
            @Size(max = 20) String platform) {}

    private final NotificationService notifications;
    private final CurrentUser currentUser;

    DeviceResource(NotificationService notifications, CurrentUser currentUser) {
        this.notifications = notifications;
        this.currentUser = currentUser;
    }

    @PUT
    @Operation(summary = "Register this phone for push notifications (idempotent)")
    public void register(@PathParam("deviceId") String deviceId, @Valid @NotNull DeviceRequest req) {
        notifications.registerDevice(currentUser.userId(), deviceId, req.expoPushToken(), req.platform());
    }

    @DELETE
    @Operation(summary = "Stop push notifications to this phone (e.g. on sign-out)")
    public void unregister(@PathParam("deviceId") String deviceId) {
        notifications.unregisterDevice(currentUser.userId(), deviceId);
    }
}
