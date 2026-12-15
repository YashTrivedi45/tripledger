package app.tripledger.group.application;

import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.MemberNames;
import app.tripledger.group.domain.MemberStatus;
import app.tripledger.group.domain.MembershipRules;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.types.ObjectId;

/** Listing, adding (placeholders), editing and removing group members. */
@ApplicationScoped
public class MemberService {

    public static final int MAX_MEMBERS_PER_GROUP = 200;
    private static final int MAX_BATCH = 50;

    private final GroupRepository groups;
    private final MemberRepository members;
    private final Instance<MemberRemovalGuard> removalGuards;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    MemberService(
            GroupRepository groups,
            MemberRepository members,
            Instance<MemberRemovalGuard> removalGuards,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.groups = groups;
        this.members = members;
        this.removalGuards = removalGuards;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record NewMember(String displayName, List<String> aliases) {}

    /** Partial update; {@code null} fields are unchanged. */
    public record UpdateCommand(String displayName, List<String> aliases, GroupRole role, Long expectedVersion) {}

    public List<Member> list(GroupAccessService.MemberContext ctx, boolean includeRemoved) {
        return members.listByGroup(ctx.groupId(), includeRemoved && ctx.isAdmin());
    }

    /**
     * Every member the group ever had, removed ones included, in join order. For other modules that show names on
     * historical records (e.g. an expense paid by someone who later left); not filtered by the caller's role.
     */
    public List<Member> roster(GroupAccessService.MemberContext ctx) {
        return members.listByGroup(ctx.groupId(), true);
    }

    public Member get(GroupAccessService.MemberContext ctx, String rawMemberId) {
        return members.findById(ctx.groupId(), Ids.parse(rawMemberId, "Member"))
                .orElseThrow(() -> ApiException.notFound("Member"));
    }

    /**
     * Admin adds people who haven't joined the app yet (e.g. all 14 trip members up front). They can take part in
     * expenses immediately and later claim their place through an invite.
     */
    @MongoTransactional
    public List<Member> addPlaceholders(GroupAccessService.MemberContext ctx, List<NewMember> requested) {
        GroupService.requireAdmin(ctx);
        if (requested == null || requested.isEmpty() || requested.size() > MAX_BATCH) {
            throw ApiException.invalid("members", "Add between 1 and " + MAX_BATCH + " members at a time");
        }
        if (ctx.group().memberCount() + requested.size() > MAX_MEMBERS_PER_GROUP) {
            throw ApiException.conflict("A group can have at most " + MAX_MEMBERS_PER_GROUP + " members");
        }
        NameIndex names = NameIndex.of(members.listByGroup(ctx.groupId(), false), null);
        Instant now = Instant.now(clock);
        List<Member> created = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            NewMember nm = requested.get(i);
            String field = "members[" + i + "]";
            String name = MemberNames.clean(nm.displayName());
            if (name == null) {
                throw ApiException.invalid(
                        field + ".displayName", "Enter a name of 1-" + MemberNames.MAX_LENGTH + " characters");
            }
            List<String> aliases = MemberNames.cleanAliases(nm.aliases(), name);
            if (aliases == null) {
                throw ApiException.invalid(
                        field + ".aliases", "Up to " + MemberNames.MAX_ALIASES + " aliases of 1-40 characters");
            }
            names.claim(name, aliases);
            Member m = insert(new Member(
                    new ObjectId(),
                    ctx.groupId(),
                    null,
                    name,
                    aliases,
                    GroupRole.MEMBER,
                    MemberStatus.ACTIVE,
                    groups.nextJoinOrder(ctx.groupId()),
                    now,
                    null,
                    now,
                    now,
                    1));
            created.add(m);
        }
        groups.adjustMemberCount(ctx.groupId(), created.size());
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                "MEMBERS_ADDED",
                "group",
                ctx.groupId(),
                Map.of("count", created.size())));
        outbox.publish(
                ctx.groupId(),
                GroupEvents.MEMBERS_ADDED,
                Map.of(
                        "actorMemberId", ctx.memberId().toHexString(),
                        "names", created.stream().map(Member::displayName).toList()));
        return created;
    }

    @MongoTransactional
    public Member update(GroupAccessService.MemberContext ctx, String rawMemberId, UpdateCommand cmd) {
        Member target = get(ctx, rawMemberId);
        boolean self = target.id().equals(ctx.memberId());
        if (!ctx.isAdmin() && (!self || cmd.role() != null)) {
            throw ApiException.forbidden("Only group admins can change other members or roles");
        }
        if (!target.isActive()) {
            throw ApiException.conflict("This member is no longer active in the group");
        }
        if (cmd.expectedVersion() != null && cmd.expectedVersion() != target.version()) {
            throw GroupService.stale();
        }

        String name = target.displayName();
        if (cmd.displayName() != null) {
            name = MemberNames.clean(cmd.displayName());
            if (name == null) {
                throw ApiException.invalid(
                        "displayName", "Enter a name of 1-" + MemberNames.MAX_LENGTH + " characters");
            }
        }
        List<String> aliases = MemberNames.cleanAliases(cmd.aliases() != null ? cmd.aliases() : target.aliases(), name);
        if (aliases == null) {
            throw ApiException.invalid("aliases", "Up to " + MemberNames.MAX_ALIASES + " aliases of 1-40 characters");
        }
        NameIndex.of(members.listByGroup(ctx.groupId(), false), target.id()).claim(name, aliases);

        GroupRole role = target.role();
        if (cmd.role() != null && cmd.role() != target.role()) {
            MembershipRules.cannotChangeRole(facts(ctx.group(), target), cmd.role())
                    .ifPresent(reason -> {
                        throw ApiException.conflict(reason);
                    });
            role = cmd.role();
        }

        Member updated = save(new Member(
                target.id(),
                target.groupId(),
                target.userId(),
                name,
                aliases,
                role,
                target.status(),
                target.joinOrder(),
                target.joinedAt(),
                target.leftAt(),
                target.createdAt(),
                Instant.now(clock),
                target.version()));
        if (role != target.role()) {
            audit.record(new AuditWriter.Entry(
                    ctx.groupId(),
                    ctx.member().userId(),
                    ctx.memberId(),
                    "MEMBER_ROLE_CHANGED",
                    "member",
                    target.id(),
                    Map.of("from", target.role().name(), "to", role.name())));
        } else {
            audit.record(new AuditWriter.Entry(
                    ctx.groupId(),
                    ctx.member().userId(),
                    ctx.memberId(),
                    "MEMBER_UPDATED",
                    "member",
                    target.id(),
                    null));
        }
        return updated;
    }

    /** Removes a member (admin) or leaves the group (self). */
    @MongoTransactional
    public void remove(GroupAccessService.MemberContext ctx, String rawMemberId) {
        Member target = get(ctx, rawMemberId);
        boolean self = target.id().equals(ctx.memberId());
        if (!ctx.isAdmin() && !self) {
            throw ApiException.forbidden("Only group admins can remove other members");
        }
        if (target.status() == MemberStatus.REMOVED) {
            return;
        }
        MembershipRules.cannotRemove(facts(ctx.group(), target)).ifPresent(reason -> {
            throw ApiException.conflict(reason);
        });
        for (MemberRemovalGuard guard : removalGuards) {
            guard.vetoRemoval(ctx.groupId(), target.id()).ifPresent(reason -> {
                throw ApiException.conflict(reason);
            });
        }
        Instant now = Instant.now(clock);
        save(new Member(
                target.id(),
                target.groupId(),
                target.userId(),
                target.displayName(),
                target.aliases(),
                GroupRole.MEMBER,
                MemberStatus.REMOVED,
                target.joinOrder(),
                target.joinedAt(),
                now,
                target.createdAt(),
                now,
                target.version()));
        groups.adjustMemberCount(ctx.groupId(), -1);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(),
                ctx.member().userId(),
                ctx.memberId(),
                self ? "MEMBER_LEFT" : "MEMBER_REMOVED",
                "member",
                target.id(),
                null));
        outbox.publish(
                ctx.groupId(), self ? GroupEvents.MEMBER_LEFT : GroupEvents.MEMBER_REMOVED, payload(target, ctx));
    }

    /** Event payload describing a member (and who acted). */
    static Map<String, Object> payload(Member m, GroupAccessService.MemberContext actor) {
        Map<String, Object> p = new HashMap<>();
        p.put("memberId", m.id().toHexString());
        p.put("displayName", m.displayName());
        if (m.userId() != null) {
            p.put("userId", m.userId().toHexString());
        }
        if (actor != null) {
            p.put("actorMemberId", actor.memberId().toHexString());
        }
        return p;
    }

    MembershipRules.MemberFacts facts(Group group, Member m) {
        return new MembershipRules.MemberFacts(
                m.isAdmin(), m.id().equals(group.fund().custodianMemberId()), !m.isPlaceholder(), (int)
                        members.countActiveAdmins(group.id()));
    }

    Member insert(Member m) {
        try {
            return members.insert(m);
        } catch (MemberRepository.DuplicateNameException e) {
            throw nameTaken(m.displayName());
        }
    }

    Member save(Member m) {
        try {
            return members.updateIfVersion(m).orElseThrow(GroupService::stale);
        } catch (MemberRepository.DuplicateNameException e) {
            throw nameTaken(m.displayName());
        }
    }

    static ApiException nameTaken(String name) {
        return new ApiException(
                ErrorCode.CONFLICT,
                "Someone in this group is already called \"" + name + "\". Use a different name.",
                Map.of("reason", "display-name-taken"));
    }

    /**
     * Names and aliases already used in a group, compared by {@link MemberNames#key}. Every member's name and
     * aliases must be distinct from every other member's, so a chat mention resolves to exactly one person.
     */
    static final class NameIndex {
        private final Map<String, ObjectId> owners = new HashMap<>();

        static NameIndex of(List<Member> active, ObjectId exclude) {
            NameIndex idx = new NameIndex();
            for (Member m : active) {
                if (m.isActive() && !m.id().equals(exclude)) {
                    idx.owners.put(MemberNames.key(m.displayName()), m.id());
                    m.aliases().forEach(a -> idx.owners.put(MemberNames.key(a), m.id()));
                }
            }
            return idx;
        }

        void claim(String name, List<String> aliases) {
            if (owners.containsKey(MemberNames.key(name))) {
                throw nameTaken(name);
            }
            Set<String> mine = new HashSet<>();
            for (String a : aliases) {
                String k = MemberNames.key(a);
                if (owners.containsKey(k)) {
                    throw new ApiException(
                            ErrorCode.CONFLICT,
                            "\"" + a + "\" is already used for another member",
                            Map.of("reason", "alias-taken"));
                }
                mine.add(k);
            }
            ObjectId placeholder = new ObjectId();
            owners.put(MemberNames.key(name), placeholder);
            mine.forEach(k -> owners.put(k, placeholder));
        }
    }
}
