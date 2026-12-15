package app.tripledger.group.api;

import app.tripledger.group.api.GroupResponses.GroupResponse;
import app.tripledger.group.api.GroupResponses.InvitationPreview;
import app.tripledger.group.application.InvitationService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/** Joining a group with an invite code (the caller is not a member yet). */
@Path("/invitations/{code}")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Invitations")
public class JoinResource {

    private final InvitationService invitations;
    private final CurrentUser currentUser;

    JoinResource(InvitationService invitations, CurrentUser currentUser) {
        this.invitations = invitations;
        this.currentUser = currentUser;
    }

    /** {@code claimMemberId}: take over a placeholder; {@code displayName}: name to use in this group. */
    public record AcceptRequest(
            String claimMemberId, @Size(max = 100) String displayName) {}

    @GET
    @Operation(summary = "Preview the group an invite code is for")
    public InvitationPreview preview(@PathParam("code") String code) {
        return InvitationPreview.from(invitations.preview(currentUser.userId(), code));
    }

    @POST
    @Path("/accept")
    @Operation(summary = "Join the group, optionally claiming a placeholder member")
    public GroupResponse accept(@PathParam("code") String code, @Valid AcceptRequest req) {
        var body = req == null ? new AcceptRequest(null, null) : req;
        var ctx = invitations.accept(currentUser.userId(), code, body.claimMemberId(), body.displayName());
        return GroupResponse.from(ctx.group(), ctx.member());
    }
}
