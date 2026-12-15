package app.tripledger.group.application;

import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.InviteCodes;
import app.tripledger.group.domain.MemberNames;
import app.tripledger.group.domain.MemberStatus;
import app.tripledger.identity.application.UserDirectory;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.id.Ids;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import app.tripledger.platform.ratelimit.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Invite codes and joining. Joining can claim a placeholder member (someone the admin added before they installed
 * the app), so their records stay theirs.
 */
@ApplicationScoped
public class InvitationService {

    public static final int DEFAULT_MAX_USES = 50;
    public static final int MAX_USES_LIMIT = 500;
    public static final int DEFAULT_EXPIRY_DAYS = 14;
    public static final int MAX_EXPIRY_DAYS = 90;

    private final GroupRepository groups;
    private final MemberRepository members;
    private final InvitationRepository invitations;
    private final MemberService memberService;
    private final GroupAccessService access;
    private final UserDirectory users;
    private final RateLimiter rateLimiter;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    InvitationService(
            GroupRepository groups,
            MemberRepository members,
            InvitationRepository invitations,
            MemberService memberService,
            GroupAccessService access,
            UserDirectory users,
            RateLimiter rateLimiter,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.groups = groups;
        this.members = members;
        this.invitations = invitations;
        this.memberService = memberService;
        this.access = access;
        this.users = users;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record CreateCommand(Integer maxUses, Integer expiresInDays, String placeholderMemberId) {}

    /** What someone holding a code may see before joining. */
    public record Preview(
            Group group,
            Invitation invitation,
            String invitedByName,
            List<Member> claimablePlaceholders,
            boolean alreadyMember) {}

    @MongoTransactional
    public Invitation create(GroupAccessService.MemberContext ctx, CreateCommand cmd) {
        GroupService.requireAdmin(ctx);
        if (!ctx.group().acceptsNewMembers()) {
            throw ApiException.conflict("This group is not accepting new members");
        }
        int maxUses = cmd.maxUses() == null ? DEFAULT_MAX_USES : cmd.maxUses();
        int days = cmd.expiresInDays() == null ? DEFAULT_EXPIRY_DAYS : cmd.expiresInDays();
        if (maxUses < 1 || maxUses > MAX_USES_LIMIT) {
            throw ApiException.invalid("maxUses", "Between 1 and " + MAX_USES_LIMIT);
        }
        if (days < 1 || days > MAX_EXPIRY_DAYS) {
            throw ApiException.invalid("expiresInDays", "Between 1 and " + MAX_EXPIRY_DAYS);
        }
        ObjectId placeholderId = null;
        if (cmd.placeholderMemberId() != null) {
            Member placeholder = memberService.get(ctx, cmd.placeholderMemberId());
            if (!placeholder.isPlaceholder() || !placeholder.isActive()) {
                throw ApiException.conflict("That member has already joined with the app");
            }
            placeholderId = placeholder.id();
            maxUses = 1; // a personal invite can be used once
        }

        Instant now = Instant.now(clock);
        for (int attempt = 0; ; attempt++) {
            try {
                Invitation inv = invitations.insert(new Invitation(
                        new ObjectId(),
                        ctx.groupId(),
                        InviteCodes.generate(),
                        ctx.memberId(),
                        placeholderId,
                        maxUses,
                        0,
                        now.plus(Duration.ofDays(days)),
                        Invitation.Status.ACTIVE,
                        now));
                audit.record(new AuditWriter.Entry(
                        ctx.groupId(),
                        ctx.member().userId(),
                        ctx.memberId(),
                        "INVITATION_CREATED",
                        "invitation",
                        inv.id(),
                        null));
                return inv;
            } catch (RuntimeException e) {
                if (attempt >= 2 || MongoErrors.duplicateKey(e).isEmpty()) {
                    throw e;
                }
            }
        }
    }

    public List<Invitation> list(GroupAccessService.MemberContext ctx) {
        GroupService.requireAdmin(ctx);
        return invitations.listByGroup(ctx.groupId());
    }

    @MongoTransactional
    public void revoke(GroupAccessService.MemberContext ctx, String rawInvitationId) {
        GroupService.requireAdmin(ctx);
        ObjectId id = Ids.parse(rawInvitationId, "Invitation");
        invitations.findById(ctx.groupId(), id).orElseThrow(() -> ApiException.notFound("Invitation"));
        invitations.revoke(ctx.groupId(), id);
        audit.record(new AuditWriter.Entry(
                ctx.groupId(), ctx.member().userId(), ctx.memberId(), "INVITATION_REVOKED", "invitation", id, null));
    }

    public Preview preview(ObjectId userId, String rawCode) {
        Invitation inv = usableInvitation(userId, rawCode);
        Group group =
                groups.findById(inv.groupId()).filter(Group::acceptsNewMembers).orElseThrow(this::invalidCode);
        List<Member> current = members.listByGroup(group.id(), false);
        boolean alreadyMember = current.stream().anyMatch(m -> userId.equals(m.userId()) && m.isActive());
        String inviter = current.stream()
                .filter(m -> m.id().equals(inv.createdByMemberId()))
                .map(Member::displayName)
                .findFirst()
                .orElse(null);
        List<Member> placeholders = current.stream()
                .filter(m -> m.isActive() && m.isPlaceholder())
                .filter(m -> inv.placeholderMemberId() == null || m.id().equals(inv.placeholderMemberId()))
                .toList();
        return new Preview(group, inv, inviter, placeholders, alreadyMember);
    }

    /**
     * Joins the group. Idempotent for existing members. {@code claimMemberId} takes over a placeholder;
     * {@code displayName} overrides the profile name for a new member.
     */
    @MongoTransactional
    public GroupAccessService.MemberContext accept(
            ObjectId userId, String rawCode, String claimMemberId, String displayName) {
        Invitation inv = usableInvitation(userId, rawCode);
        Group group =
                groups.findById(inv.groupId()).filter(Group::acceptsNewMembers).orElseThrow(this::invalidCode);
        Instant now = Instant.now(clock);

        var existing = members.findByUser(group.id(), userId);
        if (existing.isPresent() && existing.get().isActive()) {
            return access.requireMember(group.id(), userId); // already in: nothing to do
        }
        if (inv.placeholderMemberId() != null) {
            if (claimMemberId != null
                    && !claimMemberId.equals(inv.placeholderMemberId().toHexString())) {
                throw ApiException.conflict("This invite is for a specific member");
            }
            claimMemberId = inv.placeholderMemberId().toHexString();
        }
        if (!invitations.tryUse(inv.id(), now)) {
            throw invalidCode();
        }

        Member joined;
        String action;
        if (claimMemberId != null) {
            Member placeholder = members.findById(group.id(), Ids.parse(claimMemberId, "Member"))
                    .filter(m -> m.isActive() && m.isPlaceholder())
                    .orElseThrow(() -> ApiException.conflict("That member has already been claimed"));
            if (existing.isPresent()) {
                throw ApiException.conflict("You were a member of this group before; ask an admin to restore you");
            }
            joined = memberService.save(new Member(
                    placeholder.id(),
                    group.id(),
                    userId,
                    placeholder.displayName(),
                    placeholder.aliases(),
                    placeholder.role(),
                    placeholder.status(),
                    placeholder.joinOrder(),
                    now,
                    null,
                    placeholder.createdAt(),
                    now,
                    placeholder.version()));
            action = "MEMBER_CLAIMED_PLACEHOLDER";
        } else if (existing.isPresent()) {
            // Rejoining keeps the same memberId, so earlier financial records stay attached to the person.
            Member old = existing.get();
            MemberService.NameIndex.of(members.listByGroup(group.id(), false), old.id())
                    .claim(old.displayName(), old.aliases());
            joined = memberService.save(new Member(
                    old.id(),
                    group.id(),
                    userId,
                    old.displayName(),
                    old.aliases(),
                    GroupRole.MEMBER,
                    MemberStatus.ACTIVE,
                    old.joinOrder(),
                    now,
                    null,
                    old.createdAt(),
                    now,
                    old.version()));
            groups.adjustMemberCount(group.id(), 1);
            action = "MEMBER_REJOINED";
        } else {
            if (group.memberCount() >= MemberService.MAX_MEMBERS_PER_GROUP) {
                throw ApiException.conflict("This group is full");
            }
            String name = displayName != null
                    ? MemberNames.clean(displayName)
                    : MemberNames.fromProfile(users.find(userId)
                            .map(UserDirectory.UserSummary::displayName)
                            .orElse(null));
            if (name == null) {
                throw ApiException.invalid(
                        "displayName", "Enter a name of 1-" + MemberNames.MAX_LENGTH + " characters");
            }
            MemberService.NameIndex.of(members.listByGroup(group.id(), false), null)
                    .claim(name, List.of());
            joined = memberService.insert(new Member(
                    new ObjectId(),
                    group.id(),
                    userId,
                    name,
                    List.of(),
                    GroupRole.MEMBER,
                    MemberStatus.ACTIVE,
                    groups.nextJoinOrder(group.id()),
                    now,
                    null,
                    now,
                    now,
                    1));
            groups.adjustMemberCount(group.id(), 1);
            action = "MEMBER_JOINED";
        }
        audit.record(new AuditWriter.Entry(
                group.id(), userId, joined.id(), action, "member", joined.id(), Map.of("invitationId", inv.id())));
        Map<String, Object> event = MemberService.payload(joined, null);
        if (claimMemberId != null) {
            event.put("claimedPlaceholder", true);
        }
        outbox.publish(group.id(), GroupEvents.MEMBER_JOINED, event);
        return new GroupAccessService.MemberContext(groups.findById(group.id()).orElseThrow(), joined);
    }

    private Invitation usableInvitation(ObjectId userId, String rawCode) {
        rateLimiter.check("invite:" + userId, 30, Duration.ofMinutes(1));
        String code = InviteCodes.normalize(rawCode);
        if (code == null) {
            throw invalidCode();
        }
        return invitations
                .findByCode(code)
                .filter(i -> i.isUsable(Instant.now(clock)))
                .orElseThrow(this::invalidCode);
    }

    private ApiException invalidCode() {
        return new ApiException(ErrorCode.NOT_FOUND, "This invite code is invalid or has expired");
    }
}
