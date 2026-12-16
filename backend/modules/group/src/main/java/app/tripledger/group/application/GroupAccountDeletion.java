package app.tripledger.group.application;

import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.GroupStatus;
import app.tripledger.identity.application.AccountDeletionParticipant;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;

/**
 * Account deletion, group side. Each of the person's memberships becomes a name-only member (like a placeholder):
 * the name stays on expenses, balances and the settlement plan, and other members can still record what is paid to
 * or by them. The person loses all access.
 *
 * <p>Blocked while someone else would be stranded: the person is the only admin of a group in which another member
 * has an app account (make them admin first), or holds the common fund of a live trip (ACTIVE or SETTLING: they have
 * the group's cash). The detached member is always a plain member: placeholders cannot be admins.
 */
@ApplicationScoped
class GroupAccountDeletion implements AccountDeletionParticipant {

    private final MemberRepository members;
    private final GroupRepository groups;
    private final AuditWriter audit;
    private final Clock clock;

    GroupAccountDeletion(MemberRepository members, GroupRepository groups, AuditWriter audit, Clock clock) {
        this.members = members;
        this.groups = groups;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public int order() {
        return 100; // last: the others look the person's members up by user id
    }

    @Override
    public List<String> blockers(ObjectId userId) {
        List<String> out = new ArrayList<>();
        for (Member m : members.findActiveByUser(userId)) {
            Optional<Group> found = groups.findById(m.groupId()).filter(Group::isVisible);
            if (found.isEmpty()) {
                continue;
            }
            Group g = found.get();
            List<Member> others = members.listByGroup(g.id(), false).stream()
                    .filter(x -> x.isActive() && !x.isPlaceholder() && !x.id().equals(m.id()))
                    .toList();
            if (m.isAdmin() && others.stream().noneMatch(Member::isAdmin) && !others.isEmpty()) {
                out.add("You are the only admin of \"" + g.name() + "\": make another member admin first.");
            }
            if (live(g) && g.fund().enabled() && m.id().equals(g.fund().custodianMemberId())) {
                out.add("You hold the common fund of \"" + g.name() + "\": settle up that trip first.");
            }
        }
        return out;
    }

    @Override
    public void deleteAccount(ObjectId userId) {
        Instant now = Instant.now(clock);
        for (Member m : members.findAllByUser(userId)) {
            Member detached = new Member(
                    m.id(),
                    m.groupId(),
                    null,
                    m.displayName(),
                    m.aliases(),
                    GroupRole.MEMBER,
                    m.status(),
                    m.joinOrder(),
                    m.joinedAt(),
                    m.leftAt(),
                    m.createdAt(),
                    now,
                    m.version());
            members.updateIfVersion(detached)
                    .orElseThrow(() -> ApiException.conflict("A group changed at the same time; please try again"));
            audit.record(new AuditWriter.Entry(
                    m.groupId(),
                    null,
                    m.id(),
                    "MEMBER_ACCOUNT_DELETED",
                    "member",
                    m.id(),
                    Map.of("note", "The member's app account was deleted; their trip records stay.")));
        }
    }

    private static boolean live(Group g) {
        return g.status() == GroupStatus.ACTIVE || g.status() == GroupStatus.SETTLING;
    }
}
