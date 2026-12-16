package app.tripledger.export.api;

import app.tripledger.export.application.ExportJob;
import app.tripledger.export.application.ExportService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/exports")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Export")
public class ExportResource {

    /** {@code failure}: why it was refused, e.g. reconciliation-mismatch. */
    public record ExportResponse(
            String id,
            String status,
            long ledgerSeq,
            String fileName,
            Long sizeBytes,
            String sha256,
            String failure,
            Instant createdAt,
            Instant finishedAt,
            Instant expiresAt) {

        static ExportResponse of(ExportJob j) {
            return new ExportResponse(
                    j.id().toHexString(),
                    j.status().name(),
                    j.ledgerSeq(),
                    j.fileName(),
                    j.storageKey() == null ? null : j.sizeBytes(),
                    j.checksum(),
                    j.failure(),
                    j.createdAt(),
                    j.finishedAt(),
                    j.expiresAt());
        }
    }

    public record DownloadResponse(String url, String fileName, Instant expiresAt) {}

    private final ExportService exports;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    ExportResource(ExportService exports, GroupAccessService access, CurrentUser currentUser) {
        this.exports = exports;
        this.access = access;
        this.currentUser = currentUser;
    }

    @POST
    @Operation(summary = "Admin: start an Excel export (or get the one under way). 202 with the job.")
    public Response start(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return Response.accepted(ExportResponse.of(exports.request(ctx))).build();
    }

    @GET
    @Operation(summary = "Admin: recent exports")
    public List<ExportResponse> list(@PathParam("groupId") String groupId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return exports.list(ctx).stream().map(ExportResponse::of).toList();
    }

    @GET
    @Path("/{exportId}")
    @Operation(summary = "Admin: an export's status")
    public ExportResponse get(@PathParam("groupId") String groupId, @PathParam("exportId") String exportId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExportResponse.of(exports.get(ctx, exportId));
    }

    @GET
    @Path("/{exportId}/download")
    @Operation(summary = "Admin: a 5-minute link to the finished workbook")
    public DownloadResponse download(@PathParam("groupId") String groupId, @PathParam("exportId") String exportId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var d = exports.download(ctx, exportId);
        return new DownloadResponse(d.url(), d.fileName(), d.expiresAt());
    }
}
