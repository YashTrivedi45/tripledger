package app.tripledger.identity.application;

import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for users. */
public interface UserRepository {

    Optional<User> findById(ObjectId id);

    Optional<User> findByEmail(String normalizedEmail);

    /** @throws DuplicateUserException if the email or phone is already registered */
    User insert(User user);

    /** @throws DuplicateUserException if the phone is already used by someone else */
    User update(User user);

    class DuplicateUserException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String field;

        public DuplicateUserException(String field) {
            super("Duplicate " + field);
            this.field = field;
        }

        public String field() {
            return field;
        }
    }
}
