package app.tripledger.ai.api;

import app.tripledger.ai.application.ExtractionService;
import app.tripledger.ai.application.ExtractionStatus;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Assistant cards in a group's chat. The assistant only proposes; a member's confirm creates the record through the
 * same rules as the expense and contribution forms.
 */
@Path("/groups/{groupId}/extractions")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Assistant")
public class ExtractionResource {

    private final ExtractionService extractions;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    ExtractionResource(ExtractionService extractions, GroupAccessService access, CurrentUser currentUser) {
        this.extractions = extractions;
        this.access = access;
        this.currentUser = currentUser;
    }

    public record AnswerRequest(@Size(max = 100) String value) {}

    public record ConfirmRequest(
            BigDecimal amount,
            @Size(max = 200) String description,
            @Size(max = 20) String category,
            LocalDate expenseDate,
            @Size(max = 100) List<String> participantIds) {

        ExtractionService.Edits toEdits() {
            return new ExtractionService.Edits(amount, description, category, expenseDate, participantIds);
        }
    }

    public record RejectRequest(@Size(max = 300) String reason) {}

    @GET
    @Operation(summary = "Assistant cards, newest first. status: comma-separated, or 'open' (asking or proposed).")
    public List<ExtractionResponse> list(@PathParam("groupId") String groupId, @QueryParam("status") String status) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return extractions.list(ctx, statuses(status)).stream()
                .map(v -> ExtractionResponse.from(v, ctx.group().currency()))
                .toList();
    }

    @GET
    @Path("/{extractionId}")
    public ExtractionResponse get(@PathParam("groupId") String groupId, @PathParam("extractionId") String id) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExtractionResponse.from(extractions.get(ctx, id), ctx.group().currency());
    }

    @POST
    @Path("/{extractionId}/answer")
    @Operation(summary = "Answer the assistant's question with one of its option values (or text where allowed)")
    public ExtractionResponse answer(
            @PathParam("groupId") String groupId, @PathParam("extractionId") String id, @Valid AnswerRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExtractionResponse.from(
                extractions.answer(ctx, id, req == null ? null : req.value()),
                ctx.group().currency());
    }

    @POST
    @Path("/{extractionId}/confirm")
    @Operation(
            summary = "Confirm a proposal, optionally edited. It becomes an ordinary expense or contribution created by"
                    + " you: recorded at once if you are the payer, the fund holder or an admin, otherwise waiting"
                    + " for the payer.")
    public ExtractionResponse confirm(
            @PathParam("groupId") String groupId, @PathParam("extractionId") String id, @Valid ConfirmRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var done = extractions.confirm(ctx, id, req == null ? null : req.toEdits());
        return ExtractionResponse.from(done.view(), ctx.group().currency(), done.recorded());
    }

    @POST
    @Path("/{extractionId}/reject")
    @Operation(summary = "Reject a proposal or question; nothing is recorded")
    public ExtractionResponse reject(
            @PathParam("groupId") String groupId, @PathParam("extractionId") String id, @Valid RejectRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExtractionResponse.from(
                extractions.reject(ctx, id, req == null ? null : req.reason()),
                ctx.group().currency());
    }

    private static List<ExtractionStatus> statuses(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        if ("open".equalsIgnoreCase(raw.strip())) {
            return List.of(ExtractionStatus.PENDING, ExtractionStatus.ASKING, ExtractionStatus.PROPOSED);
        }
        try {
            return Arrays.stream(raw.split(","))
                    .map(s -> ExtractionStatus.valueOf(s.strip().toUpperCase(Locale.ROOT)))
                    .toList();
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("status", "Unknown status");
        }
    }
}
