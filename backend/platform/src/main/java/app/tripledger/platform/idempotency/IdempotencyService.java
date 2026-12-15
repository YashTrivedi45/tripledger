package app.tripledger.platform.idempotency;

import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.bson.types.ObjectId;

/**
 * Makes a mutating request safe to retry. The first request with a given {@code (user, key)} runs; later requests with
 * the same key and the same body get the stored response; the same key with a different body is rejected.
 *
 * <p>The action must be its own transactional unit (a {@code @MongoTransactional} method on another bean). If the
 * process dies after the action commits but before the outcome is stored, retries get a 409 until the key expires;
 * money-moving operations additionally rely on unique client references so they can never apply twice.
 */
@ApplicationScoped
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    private static final Pattern KEY_FORMAT = Pattern.compile("^[A-Za-z0-9_-]{8,128}$");

    private final MongoCollection<IdempotencyRecord> records;
    private final ObjectMapper mapper;
    private final Clock clock;

    IdempotencyService(Collections collections, ObjectMapper mapper, Clock clock) {
        this.records = collections.of(IdempotencyRecord.class);
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Result of an idempotent execution; {@code replayed} is true when a stored response was returned. */
    public record Outcome<T>(T value, boolean replayed) {}

    /**
     * @param key the client's Idempotency-Key header; when {@code null} the action simply runs
     * @param operation a stable name for the operation, part of the request fingerprint
     * @param request the request body (fingerprinted so a reused key with a different body is detected)
     */
    public <T> Outcome<T> execute(
            ObjectId userId, String key, String operation, Object request, Class<T> type, Supplier<T> action) {
        if (key == null) {
            return new Outcome<>(action.get(), false);
        }
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_FAILED, HEADER + " must be 8-128 characters of letters, digits, '-' or '_'");
        }
        String hash = fingerprint(operation, request);

        IdempotencyRecord record = new IdempotencyRecord();
        record.id = new ObjectId();
        record.userId = userId;
        record.key = key;
        record.requestHash = hash;
        record.status = IdempotencyRecord.Status.IN_PROGRESS;
        record.createdAt = Instant.now(clock);
        try {
            MongoTx.insert(records, record);
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) {
                throw e;
            }
            return replay(userId, key, hash, type);
        }

        T value;
        try {
            value = action.get();
        } catch (RuntimeException e) {
            MongoTx.deleteOne(
                    records,
                    Filters.eq("_id", record.id)); // the action did not happen; let the client retry with the same key
            throw e;
        }
        MongoTx.updateOne(
                records,
                Filters.eq("_id", record.id),
                Updates.combine(
                        Updates.set("status", IdempotencyRecord.Status.COMPLETED.name()),
                        Updates.set("responseJson", toJson(value)),
                        Updates.set("completedAt", Instant.now(clock))));
        return new Outcome<>(value, false);
    }

    private <T> Outcome<T> replay(ObjectId userId, String key, String hash, Class<T> type) {
        IdempotencyRecord existing =
                MongoTx.findOne(records, Filters.and(Filters.eq("userId", userId), Filters.eq("key", key)));
        if (existing == null) {
            throw ApiException.conflict("Request with this " + HEADER + " is being processed; retry shortly");
        }
        if (!existing.requestHash.equals(hash)) {
            throw new ApiException(
                    ErrorCode.IDEMPOTENCY_KEY_REUSED, HEADER + " was already used for a different request");
        }
        if (existing.status != IdempotencyRecord.Status.COMPLETED) {
            throw ApiException.conflict("Request with this " + HEADER + " is still being processed; retry shortly");
        }
        try {
            return new Outcome<>(mapper.readValue(existing.responseJson, type), true);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored idempotent response cannot be read", e);
        }
    }

    private String fingerprint(String operation, Object request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(operation.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(toJson(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize for idempotency", e);
        }
    }
}
