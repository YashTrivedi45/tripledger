package app.tripledger.group.application;

import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.GroupScoped;
import jakarta.enterprise.context.ApplicationScoped;
import org.bson.types.ObjectId;

/**
 * The single gate for group-scoped access, used by every module. A caller who is not an active member gets 404 —
 * the same answer as for a group that does not exist — so group ids cannot be probed.
 */
@ApplicationScoped
public class GroupAccessService {

    private final GroupRepository groups;
    private final MemberRepository members;

    GroupAccessService(GroupRepository groups, MemberRepository members) {
        this.groups = groups;
        this.members = members;
    }

    /** The caller's membership in a group they can see. */
    public record MemberContext(Group group, Member member) implements GroupScoped {

        public ObjectId groupId() {
            return group.id();
        }

        public ObjectId memberId() {
            return member.id();
        }

        public boolean isAdmin() {
            return member.isAdmin();
        }

        public boolean isCustodian() {
            return member.id().equals(group.fund().custodianMemberId());
        }
    }

    public MemberContext requireMember(String rawGroupId, ObjectId userId) {
        return requireMember(Ids.parse(rawGroupId, "Group"), userId);
    }

    public MemberContext requireMember(ObjectId groupId, ObjectId userId) {
        Group group = groups.findById(groupId).filter(Group::isVisible).orElseThrow(GroupAccessService::notFound);
        Member member =
                members.findByUser(groupId, userId).filter(Member::isActive).orElseThrow(GroupAccessService::notFound);
        return new MemberContext(group, member);
    }

    public MemberContext requireAdmin(String rawGroupId, ObjectId userId) {
        MemberContext ctx = requireMember(rawGroupId, userId);
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can do this");
        }
        return ctx;
    }

    /**
     * The membership of an active member, for background work done on that member's behalf (for example, reading
     * a message they sent). Empty when the group is gone or the member is no longer active.
     */
    public java.util.Optional<MemberContext> memberContext(ObjectId groupId, ObjectId memberId) {
        return groups.findById(groupId)
                .filter(Group::isVisible)
                .flatMap(g -> members.findById(groupId, memberId)
                        .filter(Member::isActive)
                        .map(m -> new MemberContext(g, m)));
    }

    /**
     * The membership of one of the group's admins, for scheduled work that acts for the group as a whole (e.g.
     * reminders). Empty when the group is gone or has no active admin.
     */
    public java.util.Optional<MemberContext> adminContext(ObjectId groupId) {
        return groups.findById(groupId)
                .filter(Group::isVisible)
                .flatMap(g -> members.listByGroup(groupId, false).stream()
                        .filter(Member::isAdmin)
                        .min(java.util.Comparator.comparingInt(Member::joinOrder))
                        .map(m -> new MemberContext(g, m)));
    }

    private static ApiException notFound() {
        return ApiException.notFound("Group");
    }
}
