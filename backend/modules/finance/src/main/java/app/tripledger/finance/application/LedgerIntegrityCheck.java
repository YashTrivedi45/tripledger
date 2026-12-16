package app.tripledger.finance.application;

import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.audit.AuditWriter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.Startup;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * The nightly check of ARCHITECTURE §11 ("invariant check per posting and nightly"): every group's ledger is
 * reconciled the same way an admin's {@code /reconciliation} does it (journals among themselves, against the
 * expense and contribution registers, and against the cached balances).
 *
 * <p>It only reads and reports; it never repairs. A group that does not reconcile is logged as an error, gets a
 * {@code LEDGER_RECONCILIATION_FAILED} audit entry (system actor), counts in the {@code
 * tripledger.ledger.unreconciled.groups} gauge, and turns the {@code ledger-integrity} health check DOWN until a
 * later run finds it clean. What to do then: docs/runbooks/ledger-reconciliation.md.
 */
@Startup // registers its gauges when the server starts, not on first use
@ApplicationScoped
public class LedgerIntegrityCheck {

    private static final Logger LOG = Logger.getLogger(LedgerIntegrityCheck.class);

    /** The outcome of one run. {@code unreconciled} lists group ids only: no names or amounts. */
    public record Result(
            Instant startedAt, Instant finishedAt, int groupsChecked, List<ObjectId> unreconciled, int errors) {

        public boolean clean() {
            return unreconciled.isEmpty() && errors == 0;
        }
    }

    private final LedgerRepository ledger;
    private final BalanceService balances;
    private final GroupAccessService access;
    private final AuditWriter audit;
    private final Clock clock;
    private final MeterRegistry registry;
    private final AtomicReference<Result> last = new AtomicReference<>();

    LedgerIntegrityCheck(
            LedgerRepository ledger,
            BalanceService balances,
            GroupAccessService access,
            AuditWriter audit,
            Clock clock,
            MeterRegistry registry) {
        this.ledger = ledger;
        this.balances = balances;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.registry = registry;
        Gauge.builder("tripledger.ledger.unreconciled.groups", last, r -> {
                    Result x = r.get();
                    return x == null ? 0 : x.unreconciled().size();
                })
                .description("Groups whose ledger did not reconcile in the last nightly check")
                .register(registry);
    }

    @Scheduled(
            identity = "ledger-integrity",
            cron = "${tripledger.finance.integrity-cron:0 30 2 * * ?}",
            timeZone = "${tripledger.finance.integrity-zone:Asia/Kolkata}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void nightly() {
        run();
    }

    /** Checks every group with a ledger now. Safe to call at any time (read-only). */
    public Result run() {
        Instant started = Instant.now(clock);
        List<ObjectId> bad = new ArrayList<>();
        int checked = 0;
        int errors = 0;
        int skipped = 0;
        for (ObjectId groupId : ledger.groupIdsWithLedger()) {
            try {
                var ctx = access.adminContext(groupId);
                if (ctx.isEmpty()) {
                    // Deleted groups are not visible any more; their ledger is frozen and was checked while live.
                    skipped++;
                    continue;
                }
                checked++;
                BalanceService.ReconciliationReport r = balances.reconciliation(ctx.get());
                if (!r.ok()) {
                    bad.add(groupId);
                    LOG.errorf(
                            "Ledger integrity: group %s does not reconcile at ledgerSeq %d (projection matches: %s)",
                            groupId, r.ledgerSeq(), r.projectionMatches());
                    audit.record(new AuditWriter.Entry(
                            groupId,
                            null,
                            null,
                            "LEDGER_RECONCILIATION_FAILED",
                            "LEDGER",
                            groupId,
                            Map.of(
                                    "ledgerSeq", r.ledgerSeq(),
                                    "journalsBalance", r.figures().ok(),
                                    "projectionMatches", r.projectionMatches())));
                }
            } catch (RuntimeException e) {
                errors++;
                LOG.errorf(e, "Ledger integrity: could not check group %s", groupId);
            }
        }
        Result result = new Result(started, Instant.now(clock), checked, List.copyOf(bad), errors);
        last.set(result);
        registry.counter("tripledger.ledger.integrity.runs", "result", result.clean() ? "clean" : "problems")
                .increment();
        if (result.clean()) {
            LOG.infof("Ledger integrity: %d groups checked, all reconcile (%d not visible, skipped)", checked, skipped);
        } else {
            LOG.errorf(
                    "Ledger integrity: %d groups checked, %d do not reconcile, %d could not be checked",
                    checked, bad.size(), errors);
        }
        return result;
    }

    /** The last run, or {@code null} if none has run since the server started. */
    public Result last() {
        return last.get();
    }
}
