package app.tripledger.group.domain;

import java.util.Optional;

/**
 * Invariants about who may hold which role. Pure functions so they can be tested without a database.
 *
 * <ul>
 *   <li>A group always has at least one active admin.
 *   <li>The fund custodian must be an active admin with an app account (they physically hold the money) and cannot
 *       be removed or demoted until custody is handed over.
 *   <li>Placeholder members (no app account yet) cannot be admins.
 * </ul>
 */
public final class MembershipRules {

    private MembershipRules() {}

    public record MemberFacts(boolean isAdmin, boolean isCustodian, boolean hasAccount, int activeAdminCount) {}

    /** Returns why the member cannot be removed (or leave), if they cannot. */
    public static Optional<String> cannotRemove(MemberFacts m) {
        if (m.isCustodian()) {
            return Optional.of("The common-fund custodian cannot leave or be removed. Hand over fund custody first.");
        }
        if (m.isAdmin() && m.activeAdminCount() <= 1) {
            return Optional.of("The group needs at least one admin. Make someone else admin first.");
        }
        return Optional.empty();
    }

    /** Returns why the role change is not allowed, if it is not. */
    public static Optional<String> cannotChangeRole(MemberFacts m, GroupRole newRole) {
        if (newRole == GroupRole.ADMIN && !m.hasAccount()) {
            return Optional.of("Only members who have joined with the app can be admins.");
        }
        if (newRole == GroupRole.MEMBER && m.isAdmin()) {
            if (m.isCustodian()) {
                return Optional.of("The common-fund custodian must stay admin. Hand over fund custody first.");
            }
            if (m.activeAdminCount() <= 1) {
                return Optional.of("The group needs at least one admin. Make someone else admin first.");
            }
        }
        return Optional.empty();
    }
}
