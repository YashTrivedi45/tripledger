package app.tripledger.group.application;

import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for group members. */
public interface MemberRepository {

    /** @throws DuplicateNameException if an active member of the group already has this name */
    Member insert(Member member);

    Optional<Member> findById(ObjectId groupId, ObjectId memberId);

    Optional<Member> findByUser(ObjectId groupId, ObjectId userId);

    /** Active memberships of a user across all groups. */
    List<Member> findActiveByUser(ObjectId userId);

    /** Every membership of the user, removed ones included (for account deletion). */
    List<Member> findAllByUser(ObjectId userId);

    List<Member> listByGroup(ObjectId groupId, boolean includeRemoved);

    /**
     * Replaces the member if its stored version equals {@code member.version()}.
     *
     * @throws DuplicateNameException if the new name clashes with another active member
     */
    Optional<Member> updateIfVersion(Member member);

    long countActiveAdmins(ObjectId groupId);

    class DuplicateNameException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public DuplicateNameException() {
            super("Duplicate member name in group");
        }
    }
}
