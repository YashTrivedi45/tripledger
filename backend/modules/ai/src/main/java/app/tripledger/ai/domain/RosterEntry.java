package app.tripledger.ai.domain;

import java.util.List;

/** A member the model and the resolver may refer to. Removed members are never in the roster. */
public record RosterEntry(String id, String displayName, List<String> aliases, boolean active) {

    public RosterEntry {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
    }
}
