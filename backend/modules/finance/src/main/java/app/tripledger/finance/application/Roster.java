package app.tripledger.finance.application;

import app.tripledger.group.application.Member;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;

/** The group's members (removed ones included, for names on old records), in join order. */
public final class Roster {

    private final Map<ObjectId, Member> byId = new LinkedHashMap<>();

    public Roster(List<Member> members) {
        members.stream()
                .sorted(java.util.Comparator.comparingInt(Member::joinOrder))
                .forEach(m -> byId.put(m.id(), m));
    }

    public Optional<Member> find(ObjectId id) {
        return Optional.ofNullable(byId.get(id));
    }

    public String name(ObjectId id) {
        return id == null ? "the fund" : find(id).map(Member::displayName).orElse("someone");
    }

    /** Members who take part in new splits, in join order. */
    public List<Member> active() {
        return byId.values().stream().filter(Member::isActive).toList();
    }

    public List<Member> all() {
        return List.copyOf(byId.values());
    }

    /** Position in join order, for stable sorting. */
    public int order(ObjectId id) {
        return find(id).map(Member::joinOrder).orElse(Integer.MAX_VALUE);
    }
}
