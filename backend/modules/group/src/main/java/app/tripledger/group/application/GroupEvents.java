package app.tripledger.group.application;

/**
 * Outbox event types published by the group module. Payload keys: {@code memberId}, {@code userId} (may be absent
 * for placeholders), {@code displayName}, {@code actorMemberId}, and for {@link #MEMBERS_ADDED} {@code names}.
 */
public final class GroupEvents {

    public static final String MEMBER_JOINED = "group.member-joined";
    public static final String MEMBERS_ADDED = "group.members-added";
    public static final String MEMBER_LEFT = "group.member-left";
    public static final String MEMBER_REMOVED = "group.member-removed";
    public static final String GROUP_DELETED = "group.deleted";

    private GroupEvents() {}
}
