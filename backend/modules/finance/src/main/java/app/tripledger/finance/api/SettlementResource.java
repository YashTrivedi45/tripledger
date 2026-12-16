package app.tripledger.finance.api;

import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/settlements")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Settlement")
public class SettlementResource {

    private final SettlementService settlements;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    SettlementResource(SettlementService settlements, GroupAccessService access, CurrentUser currentUser) {
        this.settlements = settlements;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GET
    @Path("/current")
    @Operation(
            summary = "Who pays whom to settle up, for the ledger as it is now. Members see their own steps; admins"
                    + " see all. A new version is stored whenever the ledger or the payments under way changed.")
    public SettlementResponse current(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return SettlementResponse.of(ctx, settlements.roster(ctx), settlements.current(ctx));
    }

    @POST
    @Operation(summary = "Admin: make sure the plan is computed for the current ledger (idempotent per ledger state)")
    public SettlementResponse generate(@PathParam("groupId") String groupId) {
        var ctx = access.requireAdmin(groupId, currentUser.userId());
        return SettlementResponse.of(ctx, settlements.roster(ctx), settlements.current(ctx));
    }

    @GET
    @Operation(summary = "Admin: every plan version, newest first")
    public List<SettlementResponse> history(@PathParam("groupId") String groupId) {
        var ctx = access.requireAdmin(groupId, currentUser.userId());
        var roster = settlements.roster(ctx);
        return settlements.history(ctx).stream()
                .map(p -> SettlementResponse.of(ctx, roster, p))
                .toList();
    }

    @GET
    @Path("/{settlementId}")
    public SettlementResponse get(@PathParam("groupId") String groupId, @PathParam("settlementId") String id) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return SettlementResponse.of(ctx, settlements.roster(ctx), settlements.get(ctx, id));
    }

    @POST
    @Path("/{settlementId}/publish")
    @Operation(summary = "Admin: share the current plan with the group")
    public SettlementResponse publish(@PathParam("groupId") String groupId, @PathParam("settlementId") String id) {
        var ctx = access.requireAdmin(groupId, currentUser.userId());
        return SettlementResponse.of(ctx, settlements.roster(ctx), settlements.publish(ctx, id));
    }

    @GET
    @Path("/{settlementId}/check")
    @Operation(summary = "Admin: recompute this plan from the ledger and confirm it is identical")
    public Map<String, Object> check(@PathParam("groupId") String groupId, @PathParam("settlementId") String id) {
        var ctx = access.requireAdmin(groupId, currentUser.userId());
        return Map.of("settlementId", id, "reproducible", settlements.reproduces(ctx, id));
    }
}
