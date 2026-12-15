package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceRequests.ContributionRequest;
import app.tripledger.finance.api.FinanceRequests.ReasonRequest;
import app.tripledger.finance.api.FinanceResponses.ContributionResponse;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.idempotency.IdempotencyService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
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

@Path("/groups/{groupId}/contributions")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Common fund")
public class ContributionResource {

    private final ContributionService contributions;
    private final GroupAccessService access;
    private final IdempotencyService idempotency;
    private final CurrentUser currentUser;

    ContributionResource(
            ContributionService contributions,
            GroupAccessService access,
            IdempotencyService idempotency,
            CurrentUser currentUser) {
        this.contributions = contributions;
        this.access = access;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
    }

    @GET
    public List<ContributionResponse> list(
            @PathParam("groupId") String groupId, @QueryParam("memberId") String memberId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = contributions.roster(ctx);
        return contributions.list(ctx, memberId).stream()
                .map(c -> ContributionResponse.from(contributions.describe(ctx, roster, c)))
                .toList();
    }

    @POST
    @Operation(
            summary = "Report money given to the fund holder. It counts once the fund holder (or an admin) confirms"
                    + " receiving it; when they record it themselves it is confirmed at once.")
    public Response create(
            @PathParam("groupId") String groupId,
            @Valid @NotNull ContributionRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "contribution.create:" + groupId,
                req,
                ContributionResponse.class,
                () -> ContributionResponse.from(contributions.create(ctx, req.toInput())));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @GET
    @Path("/{contributionId}")
    public ContributionResponse get(
            @PathParam("groupId") String groupId, @PathParam("contributionId") String contributionId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ContributionResponse.from(contributions.get(ctx, contributionId));
    }

    @POST
    @Path("/{contributionId}/confirm")
    @Operation(summary = "Fund holder or admin: confirm the money was received")
    public ContributionResponse confirm(
            @PathParam("groupId") String groupId, @PathParam("contributionId") String contributionId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ContributionResponse.from(contributions.confirm(ctx, contributionId));
    }

    @POST
    @Path("/{contributionId}/reject")
    @Operation(summary = "Fund holder or admin: the money did not arrive")
    public ContributionResponse reject(
            @PathParam("groupId") String groupId,
            @PathParam("contributionId") String contributionId,
            @Valid ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ContributionResponse.from(contributions.reject(ctx, contributionId, req == null ? null : req.reason()));
    }

    @POST
    @Path("/{contributionId}/reverse")
    @Operation(summary = "Admin: cancel a confirmed contribution (e.g. the money was returned). A reason is required.")
    public ContributionResponse reverse(
            @PathParam("groupId") String groupId,
            @PathParam("contributionId") String contributionId,
            @Valid ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ContributionResponse.from(contributions.reverse(ctx, contributionId, req == null ? null : req.reason()));
    }
}
