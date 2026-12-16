package app.tripledger.file.api;

import app.tripledger.file.application.ReceiptService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/receipts")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Receipts")
public class ReceiptResource {

    public record UploadRequest(
            @NotBlank String mime,
            @NotNull @Positive Long sizeBytes,
            @NotBlank String sha256) {}

    public record LinkRequest(@NotBlank String expenseId) {}

    private final ReceiptService receipts;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    ReceiptResource(ReceiptService receipts, GroupAccessService access, CurrentUser currentUser) {
        this.receipts = receipts;
        this.access = access;
        this.currentUser = currentUser;
    }

    @POST
    @Path("/upload-url")
    @Operation(
            summary = "Start a receipt upload: returns the receipt id and a URL to PUT the file to (valid a few"
                    + " minutes). Then call complete.")
    public Response uploadUrl(@PathParam("groupId") String groupId, @Valid @NotNull UploadRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var ticket = receipts.requestUpload(ctx, req.mime(), req.sizeBytes(), req.sha256());
        return Response.status(201)
                .entity(ReceiptResponse.of(ticket.receipt(), null, ticket.upload()))
                .build();
    }

    @POST
    @Path("/{receiptId}/complete")
    @Operation(summary = "Uploader: the file is uploaded. Its size, real type and checksum are verified.")
    public ReceiptResponse complete(@PathParam("groupId") String groupId, @PathParam("receiptId") String receiptId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var done = receipts.complete(ctx, receiptId);
        return ReceiptResponse.of(
                done.receipt(), done.duplicateOf().map(id -> id.toHexString()).orElse(null), null);
    }

    @GET
    @Path("/{receiptId}")
    @Operation(summary = "A short-lived link to view the receipt")
    public ReceiptResponse get(@PathParam("groupId") String groupId, @PathParam("receiptId") String receiptId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var d = receipts.download(ctx, receiptId);
        return ReceiptResponse.of(d.receipt(), null, d.url());
    }

    @POST
    @Path("/{receiptId}/links")
    @Operation(summary = "Attach the receipt to an expense of this group (uploader or admin)")
    public ReceiptResponse link(
            @PathParam("groupId") String groupId,
            @PathParam("receiptId") String receiptId,
            @Valid @NotNull LinkRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ReceiptResponse.of(receipts.linkToExpense(ctx, receiptId, req.expenseId()), null, null);
    }

    @GET
    @Operation(summary = "Receipts attached to an expense")
    public List<ReceiptResponse> forExpense(
            @PathParam("groupId") String groupId, @QueryParam("expenseId") @NotBlank String expenseId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return receipts.forExpense(ctx, expenseId).stream()
                .map(r -> ReceiptResponse.of(r, null, null))
                .toList();
    }
}
