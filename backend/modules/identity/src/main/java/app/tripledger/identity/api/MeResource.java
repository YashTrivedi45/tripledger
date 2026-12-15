package app.tripledger.identity.api;

import app.tripledger.identity.application.AuthService;
import app.tripledger.identity.application.ProfileService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/me")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Profile")
public class MeResource {

    private final ProfileService profiles;
    private final AuthService auth;
    private final CurrentUser currentUser;

    MeResource(ProfileService profiles, AuthService auth, CurrentUser currentUser) {
        this.profiles = profiles;
        this.auth = auth;
        this.currentUser = currentUser;
    }

    /** Omitted fields are unchanged; an empty string clears {@code phone} or {@code upiVpa}. */
    public record UpdateProfileRequest(
            @Size(max = 60) String displayName,
            @Size(max = 16) String phone,
            @Size(max = 330) String upiVpa) {}

    public record ChangePasswordRequest(
            @NotNull @Size(max = 128) String currentPassword,
            @NotNull @Size(max = 128) String newPassword) {}

    @GET
    @Operation(summary = "The signed-in user's profile")
    public UserResponse get() {
        return UserResponse.from(profiles.get(currentUser.userId()));
    }

    @PATCH
    @Operation(summary = "Update display name, phone or UPI ID")
    public UserResponse update(@Valid @NotNull UpdateProfileRequest req) {
        return UserResponse.from(profiles.update(
                currentUser.userId(), new ProfileService.UpdateCommand(req.displayName(), req.phone(), req.upiVpa())));
    }

    @POST
    @Path("/password")
    @Operation(summary = "Change password; signs out all other sessions")
    public Response changePassword(@Valid @NotNull ChangePasswordRequest req) {
        auth.changePassword(currentUser.userId(), currentUser.sessionId(), req.currentPassword(), req.newPassword());
        return Response.noContent().build();
    }
}
