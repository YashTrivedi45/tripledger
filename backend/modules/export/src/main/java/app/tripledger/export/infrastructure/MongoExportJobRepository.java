package app.tripledger.export.infrastructure;

import app.tripledger.export.application.ExportJob;
import app.tripledger.export.application.ExportJobRepository;
import app.tripledger.export.domain.ExportStatus;
import app.tripledger.platform.mongo.Collections;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

/** Export jobs are bookkeeping for derived files, not financial records; they are kept outside transactions. */
@ApplicationScoped
class MongoExportJobRepository implements ExportJobRepository {

    private final MongoCollection<ExportJobDocument> jobs;

    MongoExportJobRepository(Collections collections) {
        this.jobs = collections.of(ExportJobDocument.class);
    }

    @Override
    public void insert(ExportJob job) {
        ExportJobDocument d = new ExportJobDocument();
        d.id = job.id();
        d.groupId = job.groupId();
        d.requestedByUserId = job.requestedByUserId();
        d.requestedByMemberId = job.requestedByMemberId();
        d.status = job.status().name();
        d.attempts = 0;
        d.availableAt = job.createdAt();
        d.ledgerSeq = job.ledgerSeq();
        d.createdAt = job.createdAt();
        jobs.insertOne(d);
    }

    @Override
    public Optional<ExportJob> find(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(jobs.find(Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId)))
                        .first())
                .map(MongoExportJobRepository::toDomain);
    }

    @Override
    public List<ExportJob> list(ObjectId groupId, int limit) {
        return jobs
                .find(Filters.eq("groupId", groupId))
                .sort(Sorts.descending("_id"))
                .limit(limit)
                .into(new ArrayList<>())
                .stream()
                .map(MongoExportJobRepository::toDomain)
                .toList();
    }

    @Override
    public Optional<ExportJob> active(ObjectId groupId) {
        return Optional.ofNullable(jobs.find(Filters.and(
                                Filters.eq("groupId", groupId),
                                Filters.in("status", ExportStatus.PENDING.name(), ExportStatus.RUNNING.name())))
                        .first())
                .map(MongoExportJobRepository::toDomain);
    }

    @Override
    public Optional<ExportJob> claim(Instant now, Instant leaseUntil, int maxAttempts) {
        Bson ready = Filters.and(
                Filters.lt("attempts", maxAttempts),
                Filters.or(
                        Filters.and(Filters.eq("status", ExportStatus.PENDING.name()), Filters.lte("availableAt", now)),
                        Filters.and(Filters.eq("status", ExportStatus.RUNNING.name()), Filters.lt("leaseUntil", now))));
        ExportJobDocument d = jobs.findOneAndUpdate(
                ready,
                Updates.combine(
                        Updates.set("status", ExportStatus.RUNNING.name()),
                        Updates.set("leaseUntil", leaseUntil),
                        Updates.inc("attempts", 1)),
                new FindOneAndUpdateOptions().sort(Sorts.ascending("_id")).returnDocument(ReturnDocument.AFTER));
        return Optional.ofNullable(d).map(MongoExportJobRepository::toDomain);
    }

    @Override
    public void ready(
            ObjectId id,
            long ledgerSeq,
            String key,
            String fileName,
            long size,
            String checksum,
            Instant at,
            Instant expiresAt) {
        jobs.updateOne(
                Filters.eq("_id", id),
                Updates.combine(
                        Updates.set("status", ExportStatus.READY.name()),
                        Updates.set("ledgerSeq", ledgerSeq),
                        Updates.set("storageKey", key),
                        Updates.set("fileName", fileName),
                        Updates.set("sizeBytes", size),
                        Updates.set("checksum", checksum),
                        Updates.set("finishedAt", at),
                        Updates.set("expiresAt", expiresAt),
                        Updates.unset("leaseUntil")));
    }

    @Override
    public void failed(ObjectId id, String failure, Instant at) {
        jobs.updateOne(
                Filters.eq("_id", id),
                Updates.combine(
                        Updates.set("status", ExportStatus.FAILED.name()),
                        Updates.set("failure", failure),
                        Updates.set("finishedAt", at),
                        Updates.unset("leaseUntil")));
    }

    @Override
    public void retryLater(ObjectId id, Instant at) {
        jobs.updateOne(
                Filters.eq("_id", id),
                Updates.combine(
                        Updates.set("status", ExportStatus.PENDING.name()),
                        Updates.set("availableAt", at),
                        Updates.unset("leaseUntil")));
    }

    @Override
    public List<ExportJob> lapsed(Instant now, int limit) {
        return jobs
                .find(Filters.and(Filters.eq("status", ExportStatus.READY.name()), Filters.lt("expiresAt", now)))
                .limit(limit)
                .into(new ArrayList<>())
                .stream()
                .map(MongoExportJobRepository::toDomain)
                .toList();
    }

    @Override
    public void expired(ObjectId id) {
        jobs.updateOne(
                Filters.eq("_id", id),
                Updates.combine(Updates.set("status", ExportStatus.EXPIRED.name()), Updates.unset("storageKey")));
    }

    @Override
    public List<ExportJob> exhausted(int maxAttempts, Instant now, int limit) {
        return jobs
                .find(Filters.and(
                        Filters.gte("attempts", maxAttempts),
                        Filters.or(
                                Filters.eq("status", ExportStatus.PENDING.name()),
                                Filters.and(
                                        Filters.eq("status", ExportStatus.RUNNING.name()),
                                        Filters.lt("leaseUntil", now)))))
                .limit(limit)
                .into(new ArrayList<>())
                .stream()
                .map(MongoExportJobRepository::toDomain)
                .toList();
    }

    private static ExportJob toDomain(ExportJobDocument d) {
        return new ExportJob(
                d.id,
                d.groupId,
                d.requestedByUserId,
                d.requestedByMemberId,
                ExportStatus.valueOf(d.status),
                d.attempts,
                d.ledgerSeq,
                d.storageKey,
                d.fileName,
                d.sizeBytes,
                d.checksum,
                d.failure,
                d.createdAt,
                d.finishedAt,
                d.expiresAt);
    }
}
