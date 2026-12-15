package app.tripledger.group.api;

import app.tripledger.group.application.Group;
import app.tripledger.group.application.GroupService;
import app.tripledger.group.application.Invitation;
import app.tripledger.group.application.InvitationService;
import app.tripledger.group.application.Member;
import app.tripledger.group.domain.InviteCodes;
import app.tripledger.platform.error.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** JSON shapes of the group API. Money is a decimal string, as everywhere in the API. */
public final class GroupResponses {

    /** Deep-link scheme the mobile app registers (app.json {@code scheme}). */
    static final String JOIN_LINK_PREFIX = "tripledger://join/";

    private GroupResponses() {}

    public record FundResponse(boolean enabled, String targetPerMember, String custodianMemberId, LocalDate dueDate) {}

    public record SettingsResponse(boolean aiEnabled, boolean membersSeeAllBalances) {}

    public record MyMembership(String memberId, String role, boolean isCustodian) {}

    public record GroupResponse(
            String id,
            String name,
            String description,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            String status,
            int memberCount,
            FundResponse fund,
            SettingsResponse settings,
            MyMembership me,
            Instant createdAt,
            Instant updatedAt,
            long version) {

        static GroupResponse from(Group g, Member me) {
            return new GroupResponse(
                    g.id().toHexString(),
                    g.name(),
                    g.description(),
                    g.startDate(),
                    g.endDate(),
                    g.currency(),
                    g.status().name(),
                    g.memberCount(),
                    new FundResponse(
                            g.fund().enabled(),
                            money(g.fund().targetPerMember()),
                            hex(g.fund().custodianMemberId()),
                            g.fund().dueDate()),
                    new SettingsResponse(g.settings().aiEnabled(), g.settings().membersSeeAllBalances()),
                    me == null
                            ? null
                            : new MyMembership(
                                    me.id().toHexString(),
                                    me.role().name(),
                                    me.id().equals(g.fund().custodianMemberId())),
                    g.createdAt(),
                    g.updatedAt(),
                    g.version());
        }

        static GroupResponse from(GroupService.GroupView v) {
            return from(v.group(), v.me());
        }
    }

    public record MemberResponse(
            String id,
            String displayName,
            List<String> aliases,
            String role,
            String status,
            boolean isPlaceholder,
            boolean isCustodian,
            int joinOrder,
            Instant joinedAt,
            Instant leftAt,
            long version) {

        static MemberResponse from(Member m, Group g) {
            return new MemberResponse(
                    m.id().toHexString(),
                    m.displayName(),
                    m.aliases(),
                    m.role().name(),
                    m.status().name(),
                    m.isPlaceholder(),
                    m.id().equals(g.fund().custodianMemberId()),
                    m.joinOrder(),
                    m.joinedAt(),
                    m.leftAt(),
                    m.version());
        }
    }

    public record InvitationResponse(
            String id,
            String code,
            String displayCode,
            String link,
            String placeholderMemberId,
            int maxUses,
            int uses,
            Instant expiresAt,
            String status,
            Instant createdAt) {

        static InvitationResponse from(Invitation i) {
            return new InvitationResponse(
                    i.id().toHexString(),
                    i.code(),
                    InviteCodes.display(i.code()),
                    JOIN_LINK_PREFIX + i.code(),
                    hex(i.placeholderMemberId()),
                    i.maxUses(),
                    i.uses(),
                    i.expiresAt(),
                    effectiveStatus(i),
                    i.createdAt());
        }

        private static String effectiveStatus(Invitation i) {
            if (i.status() == Invitation.Status.REVOKED) {
                return "REVOKED";
            }
            if (i.uses() >= i.maxUses()) {
                return "USED_UP";
            }
            return Instant.now().isBefore(i.expiresAt()) ? "ACTIVE" : "EXPIRED";
        }
    }

    public record PlaceholderSummary(String memberId, String displayName) {}

    /** What an invite shows before joining: no member list or money, only what is needed to decide. */
    public record InvitationPreview(
            String groupId,
            String groupName,
            LocalDate startDate,
            LocalDate endDate,
            int memberCount,
            String invitedBy,
            Instant expiresAt,
            boolean reservedForPlaceholder,
            List<PlaceholderSummary> claimablePlaceholders,
            boolean alreadyMember) {

        static InvitationPreview from(InvitationService.Preview p) {
            return new InvitationPreview(
                    p.alreadyMember() ? p.group().id().toHexString() : null,
                    p.group().name(),
                    p.group().startDate(),
                    p.group().endDate(),
                    p.group().memberCount(),
                    p.invitedByName(),
                    p.invitation().expiresAt(),
                    p.invitation().placeholderMemberId() != null,
                    p.claimablePlaceholders().stream()
                            .map(m -> new PlaceholderSummary(m.id().toHexString(), m.displayName()))
                            .toList(),
                    p.alreadyMember());
        }
    }

    static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2).toPlainString();
    }

    /** Parses a decimal-string amount from a request; {@code null} stays {@code null}. */
    static BigDecimal parseMoney(String field, String raw) {
        if (raw == null) {
            return null;
        }
        if (!raw.strip().matches("^\\d{1,12}(\\.\\d{1,2})?$")) {
            throw ApiException.invalid(field, "Enter an amount like 2500 or 2500.50");
        }
        return new BigDecimal(raw.strip());
    }

    static String hex(org.bson.types.ObjectId id) {
        return id == null ? null : id.toHexString();
    }
}
