package app.tripledger.group.application;

import app.tripledger.group.domain.GroupRole;
import app.tripledger.group.domain.GroupStatus;
import app.tripledger.group.domain.MemberNames;
import app.tripledger.group.domain.MemberStatus;
import app.tripledger.identity.application.UserDirectory;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxPublisher;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.bson.types.ObjectId;

/** Creating, listing and administering groups. */
@ApplicationScoped
public class GroupService {

    public static final int NAME_MAX = 80;
    public static final int DESCRIPTION_MAX = 500;

    private final GroupRepository groups;
    private final MemberRepository members;
    private final UserDirectory users;
    private final AuditWriter audit;
    private final OutboxPublisher outbox;
    private final Clock clock;

    GroupService(
            GroupRepository groups,
            MemberRepository members,
            UserDirectory users,
            AuditWriter audit,
            OutboxPublisher outbox,
            Clock clock) {
        this.groups = groups;
        this.members = members;
        this.users = users;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
    }

    public record CreateCommand(
            String name,
            String description,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            boolean fundEnabled,
            BigDecimal targetPerMember,
            LocalDate fundDueDate) {}

    /** Partial update; {@code null} fields are unchanged. {@code expectedVersion} enables optimistic locking. */
    public record UpdateCommand(
            String name,
            String description,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            Boolean fundEnabled,
            BigDecimal targetPerMember,
            LocalDate fundDueDate,
            Boolean aiEnabled,
            Boolean membersSeeAllBalances,
            Long expectedVersion) {}

    /** A group as seen from the caller's membership. */
    public record GroupView(Group group, Member me) {}

    @MongoTransactional
    public GroupView create(ObjectId userId, CreateCommand cmd) {
        String name = cleanName(cmd.name());
        String currency = currency(cmd.currency() == null ? "INR" : cmd.currency());
        checkDates(cmd.startDate(), cmd.endDate());
        BigDecimal target = target(cmd.targetPerMember());
        String creatorName = users.find(userId)
                .map(UserDirectory.UserSummary::displayName)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Sign in to continue"));

        Instant now = Instant.now(clock);
        ObjectId groupId = new ObjectId();
        ObjectId memberId = new ObjectId();
        Group group = groups.insert(new Group(
                groupId,
                name,
                cleanDescription(cmd.description()),
                cmd.startDate(),
                cmd.endDate(),
                currency,
                GroupStatus.ACTIVE,
                userId,
                new Group.FundConfig(cmd.fundEnabled(), target, memberId, cmd.fundDueDate()),
                new Group.Settings(true, false),
                0,
                1,
                now,
                now,
                1));
        Member admin = members.insert(new Member(
                memberId,
                groupId,
                userId,
                MemberNames.fromProfile(creatorName),
                List.of(),
                GroupRole.ADMIN,
                MemberStatus.ACTIVE,
                1,
                now,
                null,
                now,
                now,
                1));
        audit.record(new AuditWriter.Entry(
                groupId, userId, memberId, "GROUP_CREATED", "group", groupId, Map.of("name", name)));
        return new GroupView(group, admin);
    }

    public List<GroupView> listMine(ObjectId userId) {
        Map<ObjectId, Member> memberships = members.findActiveByUser(userId).stream()
                .collect(Collectors.toMap(Member::groupId, Function.identity()));
        return groups.findByIds(memberships.keySet()).stream()
                .filter(Group::isVisible)
                .sorted(Comparator.comparing(Group::updatedAt).reversed())
                .map(g -> new GroupView(g, memberships.get(g.id())))
                .toList();
    }

    @MongoTransactional
    public Group update(GroupAccessService.MemberContext ctx, UpdateCommand cmd) {
        requireAdmin(ctx);
        Group g = ctx.group();
        if (cmd.expectedVersion() != null && cmd.expectedVersion() != g.version()) {
            throw stale();
        }
        String currency = g.currency();
        if (cmd.currency() != null && !cmd.currency().equalsIgnoreCase(g.currency())) {
            if (g.ledgerSeq() > 0) {
                throw ApiException.conflict("Currency cannot change after money has been recorded");
            }
            currency = currency(cmd.currency());
        }
        LocalDate start = cmd.startDate() != null ? cmd.startDate() : g.startDate();
        LocalDate end = cmd.endDate() != null ? cmd.endDate() : g.endDate();
        checkDates(start, end);

        Group.FundConfig fund = new Group.FundConfig(
                cmd.fundEnabled() != null ? cmd.fundEnabled() : g.fund().enabled(),
                cmd.targetPerMember() != null
                        ? target(cmd.targetPerMember())
                        : g.fund().targetPerMember(),
                g.fund().custodianMemberId(),
                cmd.fundDueDate() != null ? cmd.fundDueDate() : g.fund().dueDate());
        Group.Settings settings = new Group.Settings(
                cmd.aiEnabled() != null ? cmd.aiEnabled() : g.settings().aiEnabled(),
                cmd.membersSeeAllBalances() != null
                        ? cmd.membersSeeAllBalances()
                        : g.settings().membersSeeAllBalances());

        Group updated = new Group(
                g.id(),
                cmd.name() != null ? cleanName(cmd.name()) : g.name(),
                cmd.description() != null ? cleanDescription(cmd.description()) : g.description(),
                start,
                end,
                currency,
                g.status(),
                g.createdByUserId(),
                fund,
                settings,
                g.ledgerSeq(),
                g.memberCount(),
                g.createdAt(),
                Instant.now(clock),
                g.version());
        Group saved = groups.updateIfVersion(updated).orElseThrow(GroupService::stale);
        audit.record(new AuditWriter.Entry(
                g.id(), ctx.member().userId(), ctx.memberId(), "GROUP_UPDATED", "group", g.id(), null));
        return saved;
    }

    /** Admin lifecycle changes available before settlement exists: archive and unarchive. */
    @MongoTransactional
    public Group setStatus(GroupAccessService.MemberContext ctx, GroupStatus target) {
        requireAdmin(ctx);
        Group g = ctx.group();
        boolean allowed = (target == GroupStatus.ARCHIVED && g.status() == GroupStatus.ACTIVE)
                || (target == GroupStatus.ACTIVE && g.status() == GroupStatus.ARCHIVED);
        if (!allowed) {
            throw ApiException.conflict("Cannot change status from " + g.status() + " to " + target);
        }
        Group saved = groups.updateIfVersion(withStatus(g, target)).orElseThrow(GroupService::stale);
        audit.record(new AuditWriter.Entry(
                g.id(),
                ctx.member().userId(),
                ctx.memberId(),
                "GROUP_STATUS_CHANGED",
                "group",
                g.id(),
                Map.of("from", g.status().name(), "to", target.name())));
        return saved;
    }

    /**
     * Soft delete: the group disappears for everyone but its records are kept. (Blocking deletion while balances
     * are open is added with the ledger, Phase 5.)
     */
    @MongoTransactional
    public void delete(GroupAccessService.MemberContext ctx) {
        requireAdmin(ctx);
        Group g = ctx.group();
        groups.updateIfVersion(withStatus(g, GroupStatus.DELETED)).orElseThrow(GroupService::stale);
        audit.record(new AuditWriter.Entry(
                g.id(), ctx.member().userId(), ctx.memberId(), "GROUP_DELETED", "group", g.id(), null));
        outbox.publish(
                g.id(),
                GroupEvents.GROUP_DELETED,
                Map.of("actorMemberId", ctx.memberId().toHexString()));
    }

    private Group withStatus(Group g, GroupStatus status) {
        return new Group(
                g.id(),
                g.name(),
                g.description(),
                g.startDate(),
                g.endDate(),
                g.currency(),
                status,
                g.createdByUserId(),
                g.fund(),
                g.settings(),
                g.ledgerSeq(),
                g.memberCount(),
                g.createdAt(),
                Instant.now(clock),
                g.version());
    }

    static void requireAdmin(GroupAccessService.MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can do this");
        }
    }

    static ApiException stale() {
        return new ApiException(
                ErrorCode.PRECONDITION_FAILED, "This was changed by someone else. Reload and try again.");
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > NAME_MAX) {
            throw ApiException.invalid("name", "Enter a group name of 1-" + NAME_MAX + " characters");
        }
        return name;
    }

    private static String cleanDescription(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String d = raw.strip();
        if (d.length() > DESCRIPTION_MAX) {
            throw ApiException.invalid("description", "Description must be at most " + DESCRIPTION_MAX + " characters");
        }
        return d;
    }

    private static String currency(String code) {
        try {
            return Currency.getInstance(code.trim().toUpperCase(java.util.Locale.ROOT))
                    .getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("currency", "Unknown currency code");
        }
    }

    private static void checkDates(LocalDate start, LocalDate end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw ApiException.invalid("endDate", "End date cannot be before start date");
        }
    }

    private static BigDecimal target(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > 2) {
            throw ApiException.invalid("targetPerMember", "Enter a positive amount with at most 2 decimals");
        }
        return value.setScale(2);
    }
}
