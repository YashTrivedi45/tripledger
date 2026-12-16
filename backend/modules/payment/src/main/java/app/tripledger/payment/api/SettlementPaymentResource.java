package app.tripledger.payment.api;

import app.tripledger.group.application.GroupAccessService;
import app.tripledger.payment.application.SettlementPaymentService;
import app.tripledger.platform.idempotency.IdempotencyService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
import java.math.BigDecimal;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/payments")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Settlement")
public class SettlementPaymentResource {

    /** {@code settlementId}: the plan the caller looked at; refused if it is no longer the current one. */
    public record RecordRequest(
            @NotBlank String settlementId,
            @NotBlank @Size(max = 10) String stepId,

            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2)
            BigDecimal amount,

            @Size(max = 500) String note) {}

    public record CancelRequest(@Size(max = 500) String reason) {}

    private final SettlementPaymentService payments;
    private final GroupAccessService access;
    private final IdempotencyService idempotency;
    private final CurrentUser currentUser;

    SettlementPaymentResource(
            SettlementPaymentService payments,
            GroupAccessService access,
            IdempotencyService idempotency,
            CurrentUser currentUser) {
        this.payments = payments;
        this.access = access;
        this.idempotency = idempotency;
        this.currentUser = currentUser;
    }

    @POST
    @Operation(
            summary = "Record a payment for a step of the current settlement plan (all of it or part). It counts once"
                    + " the receiver or an admin confirms; when they record it themselves it counts at once.")
    public Response record(
            @PathParam("groupId") String groupId,
            @Valid @NotNull RecordRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "payment.record:" + groupId,
                req,
                PaymentResponse.class,
                () -> PaymentResponse.of(
                        payments.roster(ctx),
                        payments.record(
                                ctx,
                                new SettlementPaymentService.RecordInput(
                                        req.settlementId(), req.stepId(), req.amount(), req.note()))));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @GET
    public List<PaymentResponse> list(@PathParam("groupId") String groupId, @QueryParam("status") String status) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = payments.roster(ctx);
        return payments.list(ctx, status).stream()
                .map(v -> PaymentResponse.of(roster, v))
                .toList();
    }

    @GET
    @Path("/{paymentId}")
    public PaymentResponse get(@PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(payments.roster(ctx), payments.get(ctx, paymentId));
    }

    @POST
    @Path("/{paymentId}/confirm")
    @Operation(summary = "Receiver or admin: the money arrived. Posts the payment to the ledger.")
    public PaymentResponse confirm(@PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(payments.roster(ctx), payments.confirm(ctx, paymentId));
    }

    @POST
    @Path("/{paymentId}/cancel")
    @Operation(summary = "Withdraw a payment that is not confirmed yet (payer, receiver, recorder or admin)")
    public PaymentResponse cancel(
            @PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId, @Valid CancelRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(
                payments.roster(ctx), payments.cancel(ctx, paymentId, req == null ? null : req.reason()));
    }
}
