package app.tripledger.platform.mongo;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.bson.types.ObjectId;

/**
 * Per-group queue for write transactions on this instance (striped, so memory stays fixed). Correctness never depends
 * on it: MongoDB's transactions still detect every conflict, including those with other instances. It only turns a
 * burst of same-group writes from a retry storm into a short queue.
 *
 * <p>Phase 10 load test, 10 people posting to one 100-member trip at once: without it ~4 postings/s and p95 ≈ 9 s;
 * see docs/phases/PHASE-10.md for the numbers with it.
 */
final class GroupWriteLocks {

    private static final int STRIPES = 1024;

    /** Beyond this the transaction runs without the lock and relies on conflict retries. */
    private static final Duration MAX_WAIT = Duration.ofSeconds(10);

    private static final ReentrantLock[] LOCKS = new ReentrantLock[STRIPES];

    static {
        for (int i = 0; i < STRIPES; i++) {
            LOCKS[i] = new ReentrantLock(true);
        }
    }

    private GroupWriteLocks() {}

    /** Returns the held lock, or null when none was taken (no group, or waited too long). */
    static ReentrantLock acquire(ObjectId groupId) {
        if (groupId == null) {
            return null;
        }
        ReentrantLock lock = LOCKS[Math.floorMod(groupId.hashCode(), STRIPES)];
        try {
            return lock.tryLock(MAX_WAIT.toMillis(), TimeUnit.MILLISECONDS) ? lock : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
