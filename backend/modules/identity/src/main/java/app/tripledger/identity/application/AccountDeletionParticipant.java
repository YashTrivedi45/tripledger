package app.tripledger.identity.application;

import java.util.List;
import org.bson.types.ObjectId;

/**
 * Lets other modules take part in deleting an account without identity depending on them. Each module that keeps
 * something about a user implements this as a CDI bean. All participants run inside the one deletion transaction:
 * either everything is erased or nothing is.
 */
public interface AccountDeletionParticipant {

    /**
     * Why this account cannot be deleted yet, as sentences for the user ("You are the only admin of Goa"). Empty
     * when nothing stands in the way.
     */
    List<String> blockers(ObjectId userId);

    /** Erases or detaches what this module keeps about the user. Financial and group records stay (see policy). */
    void deleteAccount(ObjectId userId);

    /** Participants run in ascending order; the group module goes last, since others look members up by user. */
    default int order() {
        return 0;
    }
}
