package app.tripledger.group.domain;

/**
 * ACTIVE members take part in splits (including placeholders without an app account). INACTIVE members are excluded
 * from new splits but keep their balances. REMOVED members no longer belong to the group.
 */
public enum MemberStatus {
    ACTIVE,
    INACTIVE,
    REMOVED
}
