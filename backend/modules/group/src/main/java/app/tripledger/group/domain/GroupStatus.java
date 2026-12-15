package app.tripledger.group.domain;

/** Group lifecycle. SETTLING/SETTLED are driven by the settlement phase (Phase 7). */
public enum GroupStatus {
    ACTIVE,
    SETTLING,
    SETTLED,
    ARCHIVED,
    DELETED
}
