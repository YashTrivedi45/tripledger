package app.tripledger.identity.api;

import app.tripledger.identity.application.AccountService;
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
    private final AccountService accounts;

    MeResource(ProfileService profiles, AuthService auth, AccountService accounts, CurrentUser currentUser) {
        this.accounts = accounts;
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

    public record DeleteAccountRequest(
            @NotNull @Size(max = 128) String password) {}

    public record DeletionCheck(boolean canDelete, java.util.List<String> blockers) {}

    @GET
    @Path("/deletion-check")
    @Operation(summary = "Whether the account can be deleted now, and if not, what to do first")
    public DeletionCheck deletionCheck() {
        var blockers = accounts.blockers(currentUser.userId());
        return new DeletionCheck(blockers.isEmpty(), blockers);
    }

    @POST
    @Path("/delete")
    @Operation(
            summary = "Delete my account",
            description = "Erases personal data and signs out everywhere. Trip records stay with the groups, under "
                    + "the member's name, because other members' accounts depend on them.")
    public Response delete(@Valid @NotNull DeleteAccountRequest req) {
        accounts.delete(currentUser.userId(), req.password());
        return Response.noContent().build();
    }
}
