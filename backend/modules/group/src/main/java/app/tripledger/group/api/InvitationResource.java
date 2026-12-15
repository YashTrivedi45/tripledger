package app.tripledger.group.api;

import app.tripledger.group.api.GroupResponses.InvitationResponse;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.InvitationService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/invitations")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Invitations")
public class InvitationResource {

    private final InvitationService invitations;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    InvitationResource(InvitationService invitations, GroupAccessService access, CurrentUser currentUser) {
        this.invitations = invitations;
        this.access = access;
        this.currentUser = currentUser;
    }

    /** All optional: defaults are 50 uses and 14 days; a placeholder invite is single-use. */
    public record CreateInvitationRequest(Integer maxUses, Integer expiresInDays, String placeholderMemberId) {}

    @POST
    @Operation(summary = "Create an invite code and link (admin)")
    public Response create(@PathParam("groupId") String groupId, @Valid CreateInvitationRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var body = req == null ? new CreateInvitationRequest(null, null, null) : req;
        var inv = invitations.create(
                ctx,
                new InvitationService.CreateCommand(body.maxUses(), body.expiresInDays(), body.placeholderMemberId()));
        return Response.status(201).entity(InvitationResponse.from(inv)).build();
    }

    @GET
    @Operation(summary = "List the group's invitations (admin)")
    public List<InvitationResponse> list(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return invitations.list(ctx).stream().map(InvitationResponse::from).toList();
    }

    @DELETE
    @Path("/{invitationId}")
    @Operation(summary = "Revoke an invitation (admin)")
    public Response revoke(@PathParam("groupId") String groupId, @PathParam("invitationId") String invitationId) {
        invitations.revoke(access.requireMember(groupId, currentUser.userId()), invitationId);
        return Response.noContent().build();
    }
}
