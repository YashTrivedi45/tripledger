package app.tripledger.group.api;

import app.tripledger.group.api.GroupResponses.MemberResponse;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.MemberService;
import app.tripledger.group.domain.GroupRole;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/members")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Members")
public class MemberResource {

    private final MemberService members;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    MemberResource(MemberService members, GroupAccessService access, CurrentUser currentUser) {
        this.members = members;
        this.access = access;
        this.currentUser = currentUser;
    }

    public record NewMemberRequest(
            @NotNull @Size(max = 100) String displayName,
            @Size(max = 20) List<String> aliases) {}

    public record AddMembersRequest(
            @NotNull @Size(min = 1, max = 50) List<@Valid @NotNull NewMemberRequest> members) {}

    public record UpdateMemberRequest(
            @Size(max = 100) String displayName,
            @Size(max = 20) List<String> aliases,
            String role,
            Long version) {}

    @GET
    @Operation(summary = "Members in join order; admins can include removed members")
    public List<MemberResponse> list(
            @PathParam("groupId") String groupId,
            @QueryParam("includeRemoved") @DefaultValue("false") boolean includeRemoved) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return members.list(ctx, includeRemoved).stream()
                .map(m -> MemberResponse.from(m, ctx.group()))
                .toList();
    }

    @POST
    @Operation(summary = "Add people who have not joined the app yet (admin)")
    public Response add(@PathParam("groupId") String groupId, @Valid @NotNull AddMembersRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var created = members.addPlaceholders(
                ctx,
                req.members().stream()
                        .map(m -> new MemberService.NewMember(m.displayName(), m.aliases()))
                        .toList());
        return Response.status(201)
                .entity(created.stream()
                        .map(m -> MemberResponse.from(m, ctx.group()))
                        .toList())
                .build();
    }

    @PATCH
    @Path("/{memberId}")
    @Operation(summary = "Rename, set aliases (self or admin) or change role (admin)")
    public MemberResponse update(
            @PathParam("groupId") String groupId,
            @PathParam("memberId") String memberId,
            @Valid @NotNull UpdateMemberRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        GroupRole role = null;
        if (req.role() != null) {
            try {
                role = GroupRole.valueOf(req.role());
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("role", "Role must be ADMIN or MEMBER");
            }
        }
        var updated = members.update(
                ctx, memberId, new MemberService.UpdateCommand(req.displayName(), req.aliases(), role, req.version()));
        return MemberResponse.from(updated, ctx.group());
    }

    @DELETE
    @Path("/{memberId}")
    @Operation(summary = "Remove a member (admin) or leave the group (self)")
    public Response remove(@PathParam("groupId") String groupId, @PathParam("memberId") String memberId) {
        members.remove(access.requireMember(groupId, currentUser.userId()), memberId);
        return Response.noContent().build();
    }
}
