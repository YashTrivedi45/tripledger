package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceResponses.BalanceResponse;
import app.tripledger.finance.api.FinanceResponses.BalancesResponse;
import app.tripledger.finance.api.FinanceResponses.ContributionResponse;
import app.tripledger.finance.api.FinanceResponses.ExpenseResponse;
import app.tripledger.finance.api.FinanceResponses.JournalResponse;
import app.tripledger.finance.api.FinanceResponses.PendingResponse;
import app.tripledger.finance.api.FinanceResponses.ReconciliationResponse;
import app.tripledger.finance.application.BalanceService;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Balances")
public class BalanceResource {

    private final BalanceService balances;
    private final FinanceQueries queries;
    private final ExpenseService expenses;
    private final ContributionService contributions;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    BalanceResource(
            BalanceService balances,
            FinanceQueries queries,
            ExpenseService expenses,
            ContributionService contributions,
            GroupAccessService access,
            CurrentUser currentUser) {
        this.balances = balances;
        this.queries = queries;
        this.expenses = expenses;
        this.contributions = contributions;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GET
    @Path("/balances")
    @Operation(
            summary = "Who is owed and who owes. Members see only their own row unless they are admin or the group"
                    + " shares all balances.")
    public BalancesResponse balances(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return BalancesResponse.from(balances.balances(ctx));
    }

    @GET
    @Path("/balances/me")
    public BalanceResponse mine(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var b = balances.mine(ctx);
        return BalanceResponse.from(b.member(), b.totals());
    }

    @GET
    @Path("/reconciliation")
    @Operation(summary = "Admin: check that the ledger, the registers and the cached balances all agree")
    public ReconciliationResponse reconciliation(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ReconciliationResponse.from(balances.reconciliation(ctx));
    }

    @GET
    @Path("/ledger")
    @Operation(summary = "Admin: the journal entries, in posting order")
    public List<JournalResponse> ledger(
            @PathParam("groupId") String groupId,
            @QueryParam("afterSeq") Long afterSeq,
            @QueryParam("limit") Integer limit) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = expenses.roster(ctx);
        return balances.ledger(ctx, afterSeq == null ? 0 : afterSeq, limit == null ? 100 : limit).stream()
                .map(j -> JournalResponse.from(j, roster))
                .toList();
    }

    @GET
    @Path("/pending")
    @Operation(summary = "Proposed expenses and contributions that are not confirmed yet")
    public PendingResponse pending(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = expenses.roster(ctx);
        var p = queries.pending(ctx);
        return new PendingResponse(
                p.expenses().stream()
                        .map(e -> ExpenseResponse.from(expenses.describe(ctx, roster, e)))
                        .toList(),
                p.contributions().stream()
                        .map(c -> ContributionResponse.from(contributions.describe(ctx, roster, c)))
                        .toList());
    }
}
