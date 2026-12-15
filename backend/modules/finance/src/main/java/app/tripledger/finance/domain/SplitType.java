package app.tripledger.finance.domain;

/** How an expense is divided between its participants (docs/ARCHITECTURE.md §4.5). */
public enum SplitType {
    /** Same share for everyone; leftover paise go one each to participants chosen by a deterministic rotation. */
    EQUAL,
    /** An amount per participant; must add up to the total exactly. */
    EXACT,
    /** A percentage per participant; must add up to 100. */
    PERCENTAGE,
    /** Weights (e.g. 2 for a couple); shares are proportional. */
    SHARES
}
