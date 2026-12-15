package app.tripledger.group.api;

import app.tripledger.group.api.GroupResponses.GroupResponse;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupService;
import app.tripledger.group.domain.GroupStatus;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.idempotency.IdempotencyService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Groups")
public class GroupResource {

    private final GroupService groups;
    private final GroupAccessService access;
    private final IdempotencyService idempotency;
    private final CurrentUser currentUser;

    GroupResource(
            GroupService groups, GroupAccessService access, IdempotencyService idempotency, CurrentUser currentUser) {
        this.groups = groups;
        this.access = access;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
    }

    public record CreateGroupRequest(
            @NotNull @Size(max = 200) String name,
            @Size(max = 2000) String description,
            LocalDate startDate,
            LocalDate endDate,
            @Size(max = 3) String currency,
            Boolean fundEnabled,
            @Size(max = 20) String targetPerMember,
            LocalDate fundDueDate) {}

    /** Omitted fields are unchanged. Send {@code version} from the last read to detect concurrent edits. */
    public record UpdateGroupRequest(
            @Size(max = 200) String name,
            @Size(max = 2000) String description,
            LocalDate startDate,
            LocalDate endDate,
            @Size(max = 3) String currency,
            Boolean fundEnabled,
            @Size(max = 20) String targetPerMember,
            LocalDate fundDueDate,
            Boolean aiEnabled,
            Boolean membersSeeAllBalances,
            Long version) {}

    public record StatusRequest(@NotNull String status) {}

    @GET
    @Operation(summary = "Groups I am an active member of, most recently updated first")
    public List<GroupResponse> list() {
        return groups.listMine(currentUser.userId()).stream()
                .map(GroupResponse::from)
                .toList();
    }

    @POST
    @Operation(summary = "Create a group; the creator becomes admin and common-fund custodian")
    public Response create(
            @Valid @NotNull CreateGroupRequest req, @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var userId = currentUser.userId();
        var cmd = new GroupService.CreateCommand(
                req.name(),
                req.description(),
                req.startDate(),
                req.endDate(),
                req.currency(),
                Boolean.TRUE.equals(req.fundEnabled()),
                GroupResponses.parseMoney("targetPerMember", req.targetPerMember()),
                req.fundDueDate());
        var outcome = idempotency.execute(
                userId,
                idempotencyKey,
                "group.create",
                req,
                GroupResponse.class,
                () -> GroupResponse.from(groups.create(userId, cmd)));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @GET
    @Path("/{groupId}")
    @Operation(summary = "Group details")
    public GroupResponse get(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return GroupResponse.from(ctx.group(), ctx.member());
    }

    @PATCH
    @Path("/{groupId}")
    @Operation(summary = "Update group details, fund configuration or settings (admin)")
    public GroupResponse update(@PathParam("groupId") String groupId, @Valid @NotNull UpdateGroupRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var saved = groups.update(
                ctx,
                new GroupService.UpdateCommand(
                        req.name(),
                        req.description(),
                        req.startDate(),
                        req.endDate(),
                        req.currency(),
                        req.fundEnabled(),
                        GroupResponses.parseMoney("targetPerMember", req.targetPerMember()),
                        req.fundDueDate(),
                        req.aiEnabled(),
                        req.membersSeeAllBalances(),
                        req.version()));
        return GroupResponse.from(saved, ctx.member());
    }

    @POST
    @Path("/{groupId}/status")
    @Operation(summary = "Archive or unarchive a group (admin)")
    public GroupResponse setStatus(@PathParam("groupId") String groupId, @Valid @NotNull StatusRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        GroupStatus target;
        try {
            target = GroupStatus.valueOf(req.status());
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("status", "Unknown status");
        }
        return GroupResponse.from(groups.setStatus(ctx, target), ctx.member());
    }

    @DELETE
    @Path("/{groupId}")
    @Operation(summary = "Delete a group (admin). Records are kept; the group is hidden from everyone.")
    public Response delete(@PathParam("groupId") String groupId) {
        groups.delete(access.requireMember(groupId, currentUser.userId()));
        return Response.noContent().build();
    }
}
