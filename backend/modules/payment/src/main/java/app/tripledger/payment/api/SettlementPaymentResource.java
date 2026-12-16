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
import java.time.Instant;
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

            @Size(max = 20) String method,
            @Size(max = 30) String utr,
            @Size(max = 500) String note) {}

    public record UpiRequest(
            @NotBlank String settlementId,
            @NotBlank @Size(max = 10) String stepId,

            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2)
            BigDecimal amount) {}

    public record ClaimRequest(
            @Size(max = 30) String utr, @Size(max = 30) String evidenceReceiptId) {}

    public record ReasonRequest(@Size(max = 500) String reason) {}

    /** {@code qrPngBase64}: a PNG of the QR code another phone can scan. */
    public record UpiLinkResponse(
            String uri,
            String qrPngBase64,
            String payeeName,
            String payeeVpa,
            String amount,
            String txnRef,
            Instant expiresAt) {}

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
            summary = "Record a payment already made (cash, bank transfer, or UPI outside the app) for a step of the"
                    + " current plan, all of it or part. It counts once the receiver or an admin confirms; when they"
                    + " record it themselves it counts at once.")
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
                                        req.settlementId(),
                                        req.stepId(),
                                        req.amount(),
                                        req.method(),
                                        req.utr(),
                                        req.note()))));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @POST
    @Path("/upi")
    @Operation(
            summary = "Payer: start a UPI payment for a step. The amount is reserved and a UPI link/QR is available"
                    + " (GET …/upi-link) until it is claimed or expires.")
    public Response startUpi(
            @PathParam("groupId") String groupId,
            @Valid @NotNull UpiRequest req,
            @HeaderParam(IdempotencyService.HEADER) String idempotencyKey) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var outcome = idempotency.execute(
                currentUser.userId(),
                idempotencyKey,
                "payment.upi:" + groupId,
                req,
                PaymentResponse.class,
                () -> PaymentResponse.of(
                        payments.roster(ctx), payments.startUpi(ctx, req.settlementId(), req.stepId(), req.amount())));
        return Response.status(outcome.replayed() ? 200 : 201)
                .entity(outcome.value())
                .build();
    }

    @GET
    @Operation(
            summary = "Payment history: yours, or everyone's for admins. Filters: status (comma-separated), memberId")
    public List<PaymentResponse> list(
            @PathParam("groupId") String groupId,
            @QueryParam("status") String status,
            @QueryParam("memberId") String memberId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var roster = payments.roster(ctx);
        return payments.list(ctx, status, memberId).stream()
                .map(v -> PaymentResponse.of(roster, v))
                .toList();
    }

    @GET
    @Path("/{paymentId}")
    public PaymentResponse get(@PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(payments.roster(ctx), payments.get(ctx, paymentId));
    }

    @GET
    @Path("/{paymentId}/upi-link")
    @Operation(summary = "Payer: the UPI link (opens any UPI app prefilled) and a QR code for a started payment")
    public UpiLinkResponse upiLink(@PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        var l = payments.upiLink(ctx, paymentId);
        return new UpiLinkResponse(
                l.uri(),
                l.qrPngBase64(),
                l.payeeName(),
                l.payeeVpa(),
                l.amount().toPlainString(),
                l.txnRef(),
                l.expiresAt());
    }

    @POST
    @Path("/{paymentId}/claim")
    @Operation(summary = "Payer: \"I've paid\", optionally with the 12-digit UTR and a screenshot (receipt id)")
    public PaymentResponse claim(
            @PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId, @Valid ClaimRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(
                payments.roster(ctx),
                payments.claim(
                        ctx, paymentId, req == null ? null : req.utr(), req == null ? null : req.evidenceReceiptId()));
    }

    @POST
    @Path("/{paymentId}/confirm")
    @Operation(summary = "Receiver or admin: the money arrived. Posts the payment to the ledger.")
    public PaymentResponse confirm(@PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(payments.roster(ctx), payments.confirm(ctx, paymentId));
    }

    @POST
    @Path("/{paymentId}/dispute")
    @Operation(summary = "Receiver: the money did not arrive. An admin then confirms or cancels it.")
    public PaymentResponse dispute(
            @PathParam("groupId") String groupId,
            @PathParam("paymentId") String paymentId,
            @Valid @NotNull ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(payments.roster(ctx), payments.dispute(ctx, paymentId, req.reason()));
    }

    @POST
    @Path("/{paymentId}/cancel")
    @Operation(summary = "Withdraw a payment that is not confirmed yet")
    public PaymentResponse cancel(
            @PathParam("groupId") String groupId, @PathParam("paymentId") String paymentId, @Valid ReasonRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return PaymentResponse.of(
                payments.roster(ctx), payments.cancel(ctx, paymentId, req == null ? null : req.reason()));
    }
}
