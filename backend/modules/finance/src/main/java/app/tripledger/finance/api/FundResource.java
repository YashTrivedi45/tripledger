package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceRequests.ExpenseRequest;
import app.tripledger.finance.api.FinanceRequests.SourceRequest;
import app.tripledger.finance.api.FinanceResponses.ExpenseResponse;
import app.tripledger.finance.api.FinanceResponses.FundResponse;
import app.tripledger.finance.api.FinanceResponses.FundTransactionResponse;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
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
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/fund")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Common fund")
public class FundResource {

    private final FinanceQueries queries;
    private final ExpenseService expenses;
    private final GroupAccessService access;
    private final IdempotencyService idempotency;
    private final CurrentUser currentUser;

    FundResource(
            FinanceQueries queries,
            ExpenseService expenses,
            GroupAccessService access,
            IdempotencyService idempotency,
            CurrentUser currentUser) {
        this.queries = queries;
        this.expenses = expenses;
        this.access = access;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "Fund overview: collected, spent, balance, and each member's contributions")
    public FundResponse overview(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return FundResponse.from(queries.fund(ctx));
    }

    @GET
    @Path("/transactions")
    @Operation(
            summary = "Fund statement: every confirmed movement of fund money, oldest first, with the running balance")
    public List<FundTransactionResponse> transactions(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = expenses.roster(ctx);
        return queries.fundStatement(ctx).stream()
                .map(t -> FundTransactionResponse.from(t, roster))
                .toList();
    }

    @POST
    @Path("/expenses")
    @Operation(summary = "Record an expense paid entirely from the common fund (fundingSources is ignored)")
    public Response fundExpense(
            @PathParam("groupId") String groupId,
            @Valid @NotNull ExpenseRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "fund.expense:" + groupId,
                req,
                ExpenseResponse.class,
                () -> ExpenseResponse.from(
                        expenses.create(ctx, req.toInput(List.of(new SourceRequest("FUND", null, null))))));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }
}
