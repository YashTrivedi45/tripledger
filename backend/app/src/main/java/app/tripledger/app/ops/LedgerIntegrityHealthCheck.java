package app.tripledger.app.ops;

import app.tripledger.finance.application.LedgerIntegrityCheck;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Liveness;

/**
 * The result of the last nightly ledger check, shown on {@code /q/health}.
 *
 * <p>It is a liveness-group check that never fails the probe: restarting the server cannot repair a ledger, so it
 * always reports UP to the orchestrator and carries the outcome in its data ({@code clean}, {@code unreconciled}).
 * Alerting uses the {@code tripledger_ledger_unreconciled_groups} metric.
 */
@Liveness
@ApplicationScoped
public class LedgerIntegrityHealthCheck implements HealthCheck {

    private final LedgerIntegrityCheck integrity;

    LedgerIntegrityHealthCheck(LedgerIntegrityCheck integrity) {
        this.integrity = integrity;
    }

    @Override
    public HealthCheckResponse call() {
        var b = HealthCheckResponse.named("ledger-integrity").up();
        LedgerIntegrityCheck.Result r = integrity.last();
        if (r == null) {
            return b.withData("lastRun", "not since start").build();
        }
        return b.withData("lastRun", r.finishedAt().toString())
                .withData("groupsChecked", r.groupsChecked())
                .withData("unreconciled", r.unreconciled().size())
                .withData("errors", r.errors())
                .withData("clean", r.clean())
                .build();
    }
}
