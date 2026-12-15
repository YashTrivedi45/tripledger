package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceRequests.CorrectionRequest;
import app.tripledger.finance.api.FinanceRequests.ExpenseRequest;
import app.tripledger.finance.api.FinanceRequests.ReasonRequest;
import app.tripledger.finance.api.FinanceResponses.ExpenseResponse;
import app.tripledger.finance.api.FinanceResponses.PreviewResponse;
import app.tripledger.finance.application.ExpenseRepository;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.domain.ExpenseStatus;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.idempotency.IdempotencyService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/expenses")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Expenses")
public class ExpenseResource {

    private final ExpenseService expenses;
    private final GroupAccessService access;
    private final IdempotencyService idempotency;
    private final CurrentUser currentUser;

    ExpenseResource(
            ExpenseService expenses,
            GroupAccessService access,
            IdempotencyService idempotency,
            CurrentUser currentUser) {
        this.expenses = expenses;
        this.access = access;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "Expense register, newest first. status is a comma-separated list.")
    public List<ExpenseResponse> list(
            @PathParam("groupId") String groupId,
            @QueryParam("status") String status,
            @QueryParam("category") String category,
            @QueryParam("memberId") String memberId,
            @QueryParam("from") String from,
            @QueryParam("to") String to) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var filter = new ExpenseRepository.Filter(
                statuses(status),
                category == null || category.isBlank() ? null : category.strip().toUpperCase(Locale.ROOT),
                memberId == null || memberId.isBlank() ? null : Ids.parse(memberId, "Member"),
                date("from", from),
                date("to", to));
        var roster = expenses.roster(ctx);
        return expenses.list(ctx, filter).stream()
                .map(e -> ExpenseResponse.from(expenses.describe(ctx, roster, e)))
                .toList();
    }

    @POST
    @Operation(
            summary = "Record an expense. It is a proposal until the payer (or the fund holder, or an admin) confirms;"
                    + " a payer recording their own payment confirms it at once.")
    public Response create(
            @PathParam("groupId") String groupId,
            @Valid @NotNull ExpenseRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "expense.create:" + groupId,
                req,
                ExpenseResponse.class,
                () -> ExpenseResponse.from(expenses.create(ctx, req.toInput())));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @POST
    @Path("/preview")
    @Operation(summary = "Work out the split without saving anything")
    public PreviewResponse preview(@PathParam("groupId") String groupId, @Valid @NotNull ExpenseRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PreviewResponse.from(expenses.preview(ctx, req.toInput()), expenses.roster(ctx));
    }

    @GET
    @Path("/{expenseId}")
    public ExpenseResponse get(@PathParam("groupId") String groupId, @PathParam("expenseId") String expenseId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExpenseResponse.from(expenses.get(ctx, expenseId));
    }

    @POST
    @Path("/{expenseId}/confirm")
    @Operation(summary = "Confirm a proposed expense: it is posted to the ledger and balances change")
    public ExpenseResponse confirm(@PathParam("groupId") String groupId, @PathParam("expenseId") String expenseId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExpenseResponse.from(expenses.confirm(ctx, expenseId));
    }

    @POST
    @Path("/{expenseId}/reject")
    @Operation(summary = "Reject a proposed expense. Nothing is posted; the record stays.")
    public ExpenseResponse reject(
            @PathParam("groupId") String groupId, @PathParam("expenseId") String expenseId, @Valid ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExpenseResponse.from(expenses.reject(ctx, expenseId, req == null ? null : req.reason()));
    }

    @POST
    @Path("/{expenseId}/reverse")
    @Operation(summary = "Admin: cancel a confirmed expense with a reversing entry. A reason is required.")
    public ExpenseResponse reverse(
            @PathParam("groupId") String groupId, @PathParam("expenseId") String expenseId, @Valid ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return ExpenseResponse.from(expenses.reverse(ctx, expenseId, req == null ? null : req.reason()));
    }

    @POST
    @Path("/{expenseId}/corrections")
    @Operation(
            summary = "Correct an expense. A confirmed one is reversed and the corrected version posted in one step;"
                    + " both stay on record.")
    public Response correct(
            @PathParam("groupId") String groupId,
            @PathParam("expenseId") String expenseId,
            @Valid @NotNull CorrectionRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "expense.correct:" + groupId + ":" + expenseId,
                req,
                ExpenseResponse.class,
                () -> ExpenseResponse.from(
                        expenses.correct(ctx, expenseId, req.expense().toInput(), req.reason())));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    private static List<ExpenseStatus> statuses(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<ExpenseStatus> out = new ArrayList<>();
        for (String s : raw.split(",")) {
            try {
                out.add(ExpenseStatus.valueOf(s.strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("status", "Unknown status: " + s.strip());
            }
        }
        return out;
    }

    static LocalDate date(String field, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.strip());
        } catch (DateTimeParseException e) {
            throw ApiException.invalid(field, "Use a date like 2026-12-31");
        }
    }
}
