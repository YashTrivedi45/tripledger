package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceResponses.GroupSummaryResponse;
import app.tripledger.finance.application.BalanceService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/finance/me")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Balances")
public class FinanceSummaryResource {

    private final BalanceService balances;
    private final FinanceQueries queries;
    private final CurrentUser currentUser;

    FinanceSummaryResource(BalanceService balances, FinanceQueries queries, CurrentUser currentUser) {
        this.balances = balances;
        this.queries = queries;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "My net balance in each of my groups and how many items wait for me")
    public List<GroupSummaryResponse> summary() {
        return balances.mySummary(currentUser.userId(), queries).stream()
                .map(GroupSummaryResponse::from)
                .toList();
    }
}
