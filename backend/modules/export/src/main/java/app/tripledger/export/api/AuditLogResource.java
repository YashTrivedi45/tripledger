package app.tripledger.export.api;

import app.tripledger.group.application.GroupAccessService;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.platform.audit.AuditReader;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.security.CurrentUser;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/groups/{groupId}/audit-logs")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Export")
public class AuditLogResource {

    public record AuditEntryResponse(
            String id,
            String actorMemberId,
            String actor,
            String actorType,
            String action,
            String entityType,
            String entityId,
            Map<String, Object> details,
            Instant at) {}

    public record AuditPage(List<AuditEntryResponse> items, String nextBefore) {}

    private final AuditReader audit;
    private final GroupAccessService access;
    private final MemberService members;
    private final CurrentUser currentUser;

    AuditLogResource(AuditReader audit, GroupAccessService access, MemberService members, CurrentUser currentUser) {
        this.audit = audit;
        this.access = access;
        this.members = members;
        this.currentUser = currentUser;
    }

    @GET
    @Operation(summary = "Admin: the group's audit trail, newest first")
    public AuditPage list(
            @PathParam("groupId") String groupId,
            @QueryParam("before") String before,
            @QueryParam("limit") @DefaultValue("50") int limit) {
        var ctx = access.requireMember(groupId, currentUser.userId());
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can see the audit log");
        }
        if (before != null && !before.isBlank() && !ObjectId.isValid(before)) {
            throw ApiException.invalid("before", "Use the nextBefore value of the previous page");
        }
        ObjectId cursor = before == null || before.isBlank() ? null : new ObjectId(before);
        int size = Math.max(1, Math.min(limit, 200));
        Map<ObjectId, String> names = members.list(ctx, true).stream()
                .collect(Collectors.toMap(Member::id, Member::displayName, (a, b) -> a));
        var page = audit.page(ctx.groupId(), cursor, size);
        List<AuditEntryResponse> items = page.stream()
                .map(e -> new AuditEntryResponse(
                        e.id().toHexString(),
                        hex(e.actorMemberId()),
                        e.actorMemberId() == null ? null : names.getOrDefault(e.actorMemberId(), "Former member"),
                        e.actorType(),
                        e.action(),
                        e.entityType(),
                        hex(e.entityId()),
                        e.details(),
                        e.createdAt()))
                .toList();
        String next = page.size() == size ? page.get(page.size() - 1).id().toHexString() : null;
        return new AuditPage(items, next);
    }

    private static String hex(ObjectId id) {
        return id == null ? null : id.toHexString();
    }
}
