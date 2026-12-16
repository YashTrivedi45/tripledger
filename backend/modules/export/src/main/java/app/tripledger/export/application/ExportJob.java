package app.tripledger.export.application;

import app.tripledger.export.domain.ExportStatus;
import java.time.Instant;
import org.bson.types.ObjectId;

/**
 * One request for a group's workbook (docs/ARCHITECTURE.md §5, {@code export_jobs}).
 *
 * @param ledgerSeq the ledger entry the finished workbook reflects
 * @param failure why it was refused or failed: e.g. {@code reconciliation-mismatch}
 */
public record ExportJob(
        ObjectId id,
        ObjectId groupId,
        ObjectId requestedByUserId,
        ObjectId requestedByMemberId,
        ExportStatus status,
        int attempts,
        long ledgerSeq,
        String storageKey,
        String fileName,
        long sizeBytes,
        String checksum,
        String failure,
        Instant createdAt,
        Instant finishedAt,
        Instant expiresAt) {}
