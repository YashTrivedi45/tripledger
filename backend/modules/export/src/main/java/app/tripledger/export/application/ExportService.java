package app.tripledger.export.application;

import app.tripledger.export.domain.ExportStatus;
import app.tripledger.export.domain.SheetText;
import app.tripledger.file.application.ObjectStore;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.notification.application.NotificationService;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.ratelimit.RateLimiter;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * Excel exports: an admin asks, a background worker builds the workbook, checks that its formulas reproduce the
 * ledger, and only then stores it for download. A workbook that disagrees with the ledger is never published.
 */
@ApplicationScoped
public class ExportService {

    private static final Logger LOG = Logger.getLogger(ExportService.class);
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final int MAX_ATTEMPTS = 3;
    private static final Duration LEASE = Duration.ofMinutes(5);

    private final ExportJobRepository jobs;
    private final ExportAssembler assembler;
    private final WorkbookRenderer renderer;
    private final ObjectStore store;
    private final GroupAccessService access;
    private final NotificationService notifications;
    private final AuditWriter audit;
    private final RateLimiter rateLimiter;
    private final ExportConfig config;
    private final Clock clock;

    private final MeterRegistry registry;

    ExportService(
            ExportJobRepository jobs,
            ExportAssembler assembler,
            WorkbookRenderer renderer,
            ObjectStore store,
            GroupAccessService access,
            NotificationService notifications,
            AuditWriter audit,
            RateLimiter rateLimiter,
            ExportConfig config,
            Clock clock,
            MeterRegistry registry) {
        this.registry = registry;
        this.jobs = jobs;
        this.assembler = assembler;
        this.renderer = renderer;
        this.store = store;
        this.access = access;
        this.notifications = notifications;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.config = config;
        this.clock = clock;
    }

    public record Download(String url, String fileName, Instant expiresAt) {}

    /** Admin: start an export, or get the one already under way. */
    public ExportJob request(MemberContext ctx) {
        requireAdmin(ctx);
        requireStorage();
        Optional<ExportJob> running = jobs.active(ctx.groupId());
        if (running.isPresent()) {
            return running.get();
        }
        rateLimiter.check("exports:" + ctx.groupId().toHexString(), config.perGroupPerHour(), Duration.ofHours(1));
        Instant now = Instant.now(clock);
        ExportJob job = new ExportJob(
                new ObjectId(),
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                ExportStatus.PENDING,
                0,
                ctx.group().ledgerSeq(),
                null,
                null,
                0,
                null,
                null,
                now,
                null,
                null);
        jobs.insert(job);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "EXPORT_REQUESTED",
                "export",
                job.id(),
                Map.of("ledgerSeq", job.ledgerSeq())));
        return job;
    }

    public ExportJob get(MemberContext ctx, String rawId) {
        requireAdmin(ctx);
        return jobs.find(ctx.groupId(), Ids.parse(rawId, "Export")).orElseThrow(() -> ApiException.notFound("Export"));
    }

    public List<ExportJob> list(MemberContext ctx) {
        requireAdmin(ctx);
        return jobs.list(ctx.groupId(), 20);
    }

    /** A short-lived link to the finished workbook. */
    public Download download(MemberContext ctx, String rawId) {
        ExportJob job = get(ctx, rawId);
        if (job.status() != ExportStatus.READY) {
            throw ApiException.conflict("This export is " + job.status().name().toLowerCase(java.util.Locale.ROOT));
        }
        requireStorage();
        var url = store.presignDownload(job.storageKey(), XLSX, job.fileName(), config.downloadUrlTtl());
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "EXPORT_DOWNLOADED",
                "export",
                job.id(),
                Map.of()));
        return new Download(url.url(), job.fileName(), url.expiresAt());
    }

    @Scheduled(
            every = "${tripledger.exports.worker-every:2s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void work() {
        try {
            while (processNext()) {
                // keep going while there are jobs
            }
            expireLapsed();
        } catch (RuntimeException e) {
            LOG.error("Export worker failed", e);
        }
    }

    /** Builds one waiting export, if any. Returns whether there was one. */
    public boolean processNext() {
        Instant now = Instant.now(clock);
        for (ExportJob stuck : jobs.exhausted(MAX_ATTEMPTS, now, 20)) {
            fail(stuck, "gave-up", null);
        }
        Optional<ExportJob> claimed = jobs.claim(now, now.plus(LEASE), MAX_ATTEMPTS);
        if (claimed.isEmpty()) {
            return false;
        }
        ExportJob job = claimed.get();
        Optional<MemberContext> ctx = access.memberContext(job.groupId(), job.requestedByMemberId());
        if (ctx.isEmpty() || !ctx.get().isAdmin()) {
            fail(job, "requester-not-admin", null);
            return true;
        }
        ExportData data;
        try {
            data = assembler.assemble(ctx.get(), ctx.get().member().displayName());
        } catch (ExportAssembler.LedgerMoved e) {
            if (job.attempts() >= MAX_ATTEMPTS) {
                fail(job, "ledger-busy", ctx.get());
            } else {
                jobs.retryLater(job.id(), Instant.now(clock).plusSeconds(1));
            }
            return true;
        }
        if (!data.ledger().ok()) {
            fail(job, "ledger-does-not-reconcile", ctx.get());
            return true;
        }
        WorkbookRenderer.Rendered rendered = renderer.render(data);
        if (!rendered.mismatches().isEmpty()) {
            LOG.errorf(
                    "Export %s refused: the workbook disagrees with the ledger: %s", job.id(), rendered.mismatches());
            fail(job, "reconciliation-mismatch", ctx.get(), rendered.mismatches());
            return true;
        }
        String key =
                "groups/" + job.groupId().toHexString() + "/exports/" + job.id().toHexString() + ".xlsx";
        String fileName = SheetText.fileName(
                data.info().groupName(),
                LocalDate.ofInstant(data.info().generatedAt(), data.info().zone())
                        .toString());
        store.put(key, rendered.bytes(), XLSX);
        Instant done = Instant.now(clock);
        String checksum = sha256(rendered.bytes());
        jobs.ready(
                job.id(),
                data.info().ledgerSeq(),
                key,
                fileName,
                rendered.bytes().length,
                checksum,
                done,
                done.plus(config.keepFor()));
        audit.record(new AuditWriter.Entry(
                job.groupId(),
                job.requestedByUserId(),
                job.requestedByMemberId(),
                "EXPORT_READY",
                "export",
                job.id(),
                Map.of("ledgerSeq", data.info().ledgerSeq(), "sha256", checksum, "bytes", rendered.bytes().length)));
        notifications.notifyMembers(
                ctx.get(),
                List.of(job.requestedByMemberId()),
                "EXPORT_READY",
                data.info().groupName() + " · Excel export ready",
                "The workbook is ready to download. Its totals were checked against the ledger.",
                Map.of(
                        "groupId",
                        job.groupId().toHexString(),
                        "screen",
                        "export",
                        "id",
                        job.id().toHexString()),
                "export:" + job.id().toHexString());
        registry.counter("tripledger.exports", "result", "ready", "reason", "none")
                .increment();
        return true;
    }

    /** Deletes the stored file of exports past their download window. The job record stays. */
    public int expireLapsed() {
        int n = 0;
        for (ExportJob job : jobs.lapsed(Instant.now(clock), 50)) {
            try {
                if (store.available() && job.storageKey() != null) {
                    store.delete(job.storageKey());
                }
                jobs.expired(job.id());
                n++;
            } catch (RuntimeException e) {
                LOG.warnf("Could not remove expired export %s: %s", job.id(), e.getMessage());
            }
        }
        return n;
    }

    private void fail(ExportJob job, String why, MemberContext ctx) {
        fail(job, why, ctx, List.of());
    }

    private void fail(ExportJob job, String why, MemberContext ctx, List<String> mismatches) {
        jobs.failed(job.id(), why, Instant.now(clock));
        registry.counter("tripledger.exports", "result", "failed", "reason", why)
                .increment();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", why);
        if (!mismatches.isEmpty()) {
            details.put("mismatches", String.join("; ", mismatches.subList(0, Math.min(5, mismatches.size()))));
        }
        audit.record(new AuditWriter.Entry(
                job.groupId(),
                job.requestedByUserId(),
                job.requestedByMemberId(),
                "EXPORT_FAILED",
                "export",
                job.id(),
                details));
    }

    private static void requireAdmin(MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can export the group");
        }
    }

    private void requireStorage() {
        if (!store.available()) {
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE, "File storage is not set up on this server");
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
