package app.tripledger.payment.api;

import app.tripledger.group.application.GroupAccessService;
import app.tripledger.payment.application.UpiIdService;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/members/{memberId}/upi-id")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Settlement")
public class UpiIdResource {

    public record UpiIdRequest(@Size(max = 330) String upiVpa) {}

    /** {@code source}: GROUP (set in this group) or PROFILE (from the member's own profile); null when none. */
    public record UpiIdResponse(String upiVpa, String source) {

        static UpiIdResponse of(java.util.Optional<UpiIdService.UpiId> id) {
            return id.map(i -> new UpiIdResponse(i.upiVpa(), i.source().name())).orElse(new UpiIdResponse(null, null));
        }
    }

    private final UpiIdService upiIds;
    private final GroupAccessService access;
    private final CurrentUser currentUser;

    UpiIdResource(UpiIdService upiIds, GroupAccessService access, CurrentUser currentUser) {
        this.upiIds = upiIds;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "Where this member receives UPI payments")
    public UpiIdResponse get(@PathParam("groupId") String groupId, @PathParam("memberId") String memberId) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return UpiIdResponse.of(upiIds.get(ctx, memberId));
    }

    @PUT
    @Operation(
            summary = "The member, or an admin (e.g. for someone not on the app): set the UPI ID used in this group."
                    + " Empty removes it (the profile's UPI ID applies again).")
    public UpiIdResponse set(
            @PathParam("groupId") String groupId,
            @PathParam("memberId") String memberId,
            @Valid @NotNull UpiIdRequest req) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        return UpiIdResponse.of(upiIds.set(ctx, memberId, req.upiVpa()));
    }
}
