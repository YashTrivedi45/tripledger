package app.tripledger.file.application;

import app.tripledger.file.domain.MimeSniffer;
import app.tripledger.file.domain.ReceiptRules;
import app.tripledger.file.domain.ReceiptStatus;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.ratelimit.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * Receipts (docs/ARCHITECTURE.md §8.9, §12). The app asks for an upload URL, PUTs the file straight to object storage,
 * then calls complete: only then are the stored bytes checked (size, real type from the first bytes, SHA-256) and the
 * receipt becomes READY. Files are private; viewing one gives a link that expires in minutes. The app strips photo
 * metadata (EXIF, location) before uploading by re-encoding the image.
 */
@ApplicationScoped
public class ReceiptService {

    private static final Logger LOG = Logger.getLogger(ReceiptService.class);

    public record UploadTicket(Receipt receipt, ObjectStore.PresignedUrl upload) {}

    public record Completed(Receipt receipt, Optional<ObjectId> duplicateOf) {}

    public record Download(Receipt receipt, ObjectStore.PresignedUrl url) {}

    private final ReceiptRepository receipts;
    private final ObjectStore store;
    private final ReceiptConfig config;
    private final ExpenseService expenses;
    private final RateLimiter rateLimiter;
    private final AuditWriter audit;
    private final Clock clock;

    ReceiptService(
            ReceiptRepository receipts,
            ObjectStore store,
            ReceiptConfig config,
            ExpenseService expenses,
            RateLimiter rateLimiter,
            AuditWriter audit,
            Clock clock) {
        this.receipts = receipts;
        this.store = store;
        this.config = config;
        this.expenses = expenses;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
    }

    public UploadTicket requestUpload(MemberContext ctx, String rawMime, long sizeBytes, String rawSha256) {
        requireStore();
        String mime = ReceiptRules.normalizeMime(rawMime);
        if (mime == null) {
            throw ApiException.invalid("mime", "Receipts can be JPEG, PNG, HEIC or PDF");
        }
        if (!ReceiptRules.sizeAllowed(sizeBytes, config.maxBytes())) {
            throw ApiException.invalid(
                    "sizeBytes", "Receipts can be up to " + config.maxBytes() / (1024 * 1024) + " MB");
        }
        String sha256 = ReceiptRules.normalizeSha256(rawSha256);
        if (sha256 == null) {
            throw ApiException.invalid("sha256", "Expected the file's SHA-256 as 64 hex characters");
        }
        rateLimiter.check(
                "receipt-upload:" + ctx.memberId().toHexString(),
                config.uploadsPerMemberPerHour(),
                Duration.ofHours(1));
        ObjectId id = new ObjectId();
        // Per-group prefix; the key never contains anything the user typed.
        String key = "groups/" + ctx.groupId().toHexString() + "/receipts/" + id.toHexString();
        Instant now = Instant.now(clock);
        Receipt receipt = new Receipt(
                id,
                ctx.groupId(),
                ctx.memberId(),
                key,
                mime,
                sizeBytes,
                sha256,
                ReceiptStatus.PENDING_UPLOAD,
                null,
                List.of(),
                now,
                null,
                1);
        receipts.insert(receipt);
        return new UploadTicket(receipt, store.presignPut(key, mime, sizeBytes, config.uploadUrlTtl()));
    }

    /** Checks the uploaded bytes; a file that does not match what was declared is rejected and removed. */
    public Completed complete(MemberContext ctx, String rawId) {
        requireStore();
        Receipt r = find(ctx, rawId);
        if (!r.uploadedByMemberId().equals(ctx.memberId())) {
            throw ApiException.forbidden("Only the person who uploaded this receipt can complete it");
        }
        if (r.status() == ReceiptStatus.READY) {
            return new Completed(
                    r,
                    receipts.findReadyBySha256(ctx.groupId(), r.sha256(), r.id())
                            .map(Receipt::id));
        }
        if (r.status() == ReceiptStatus.REJECTED) {
            throw ApiException.conflict("This upload was rejected: " + r.rejectReason());
        }
        Optional<Long> size = store.size(r.storageKey());
        if (size.isEmpty()) {
            throw new ApiException(
                    ErrorCode.CONFLICT, "The file has not been uploaded yet", Map.of("reason", "not-uploaded"));
        }
        String problem = verify(r, size.get());
        Instant now = Instant.now(clock);
        if (problem != null) {
            receipts.complete(ctx.groupId(), r.id(), ReceiptStatus.REJECTED, problem, now);
            try {
                store.delete(r.storageKey()); // the bytes are not what was declared: do not keep them
            } catch (RuntimeException e) {
                LOG.warnf(e, "Could not remove rejected receipt %s", r.id());
            }
            audit(ctx, "RECEIPT_REJECTED", r, Map.of("reason", problem));
            throw new ApiException(ErrorCode.UNPROCESSABLE, problem, Map.of("reason", "receipt-rejected"));
        }
        if (receipts.complete(ctx.groupId(), r.id(), ReceiptStatus.READY, null, now)) {
            audit(ctx, "RECEIPT_UPLOADED", r, Map.of("mime", r.mime(), "sizeBytes", r.sizeBytes()));
        }
        Receipt ready = find(ctx, rawId);
        return new Completed(
                ready,
                receipts.findReadyBySha256(ctx.groupId(), r.sha256(), r.id()).map(Receipt::id));
    }

    public Download download(MemberContext ctx, String rawId) {
        requireStore();
        Receipt r = find(ctx, rawId);
        if (r.status() != ReceiptStatus.READY) {
            throw ApiException.notFound("Receipt");
        }
        return new Download(r, store.presignGet(r.storageKey(), r.mime(), config.downloadUrlTtl()));
    }

    public Receipt get(MemberContext ctx, String rawId) {
        return find(ctx, rawId);
    }

    /** Attaches a receipt to an expense of the same group (uploader or admin). Links are never removed. */
    public Receipt linkToExpense(MemberContext ctx, String rawId, String rawExpenseId) {
        Receipt r = find(ctx, rawId);
        if (r.status() != ReceiptStatus.READY) {
            throw ApiException.conflict("Finish uploading the receipt first");
        }
        if (!r.uploadedByMemberId().equals(ctx.memberId()) && !ctx.isAdmin()) {
            throw ApiException.forbidden("Only the person who uploaded this receipt or an admin can attach it");
        }
        ObjectId expenseId = expenses.get(ctx, rawExpenseId).expense().id(); // 404 unless in this group
        if (!r.isLinkedTo(Receipt.EXPENSE, expenseId)) {
            receipts.link(
                    ctx.groupId(),
                    r.id(),
                    new Receipt.Link(Receipt.EXPENSE, expenseId, ctx.memberId(), Instant.now(clock)));
            audit(ctx, "RECEIPT_LINKED", r, Map.of("type", Receipt.EXPENSE, "targetId", expenseId.toHexString()));
        }
        return find(ctx, rawId);
    }

    public List<Receipt> forExpense(MemberContext ctx, String rawExpenseId) {
        ObjectId expenseId = expenses.get(ctx, rawExpenseId).expense().id();
        return receipts.linkedTo(ctx.groupId(), Receipt.EXPENSE, expenseId).stream()
                .filter(r -> r.status() == ReceiptStatus.READY)
                .toList();
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private String verify(Receipt r, long storedSize) {
        if (storedSize != r.sizeBytes()) {
            return "The uploaded file is " + storedSize + " bytes, not the " + r.sizeBytes() + " declared";
        }
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] head = new byte[MimeSniffer.HEADER_BYTES];
        int headLen = 0;
        long total = 0;
        try (InputStream in = store.open(r.storageKey())) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (headLen < head.length) {
                    int take = Math.min(n, head.length - headLen);
                    System.arraycopy(buf, 0, head, headLen, take);
                    headLen += take;
                }
                sha.update(buf, 0, n);
                total += n;
                if (total > config.maxBytes()) {
                    return "The uploaded file is too large";
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String sniffed =
                MimeSniffer.sniff(java.util.Arrays.copyOf(head, headLen)).orElse(null);
        if (sniffed == null) {
            return "The uploaded file is not a JPEG, PNG, HEIC or PDF";
        }
        if (!sniffed.equals(r.mime())) {
            return "The uploaded file is " + sniffed + ", not " + r.mime() + " as declared";
        }
        if (!HexFormat.of().formatHex(sha.digest()).equals(r.sha256())) {
            return "The uploaded file does not match its checksum";
        }
        return null;
    }

    private Receipt find(MemberContext ctx, String rawId) {
        return receipts.findById(ctx.groupId(), Ids.parse(rawId, "Receipt"))
                .orElseThrow(() -> ApiException.notFound("Receipt"));
    }

    private void requireStore() {
        if (!store.available()) {
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE, "Receipt storage is not set up on this server");
        }
    }

    private void audit(MemberContext ctx, String action, Receipt r, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>(extra);
        details.put("sha256", r.sha256());
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), action, "receipt", r.id(), details));
    }
}
