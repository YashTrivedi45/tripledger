package app.tripledger.app.group;

import static app.tripledger.app.group.GroupTestSupport.GROUPS;
import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Many people joining at the same instant all update the same group document. MongoDB aborts all but one of the
 * conflicting transactions; {@code @MongoTransactional} retries them, so every join succeeds and the counters stay
 * exact.
 */
@QuarkusTest
class ConcurrentJoinTest {

    @Test
    void simultaneousJoinsAllSucceedWithExactCounters() throws Exception {
        var admin = TestUsers.register("Yash");
        String groupId = GroupTestSupport.createGroup(admin, "Rush");
        String code = GroupTestSupport.invite(admin, groupId);
        int people = 10;
        List<TestUsers.Session> joiners = IntStream.range(0, people)
                .mapToObj(i -> TestUsers.register("Friend " + i))
                .toList();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(people);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (var joiner : joiners) {
                Callable<Integer> join = () -> {
                    start.await();
                    return joiner.req()
                            .body(Map.of())
                            .post("/api/v1/invitations/" + code + "/accept")
                            .statusCode();
                };
                results.add(pool.submit(join));
            }
            start.countDown();
            for (var r : results) {
                assertThat(r.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }

        int memberCount =
                admin.req().get(GROUPS + "/" + groupId).then().extract().path("memberCount");
        assertThat(memberCount).isEqualTo(people + 1);
        List<Integer> joinOrders = admin.req()
                .get(GROUPS + "/" + groupId + "/members")
                .then()
                .extract()
                .path("joinOrder");
        assertThat(joinOrders)
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(1, people + 1).boxed().toList());
        int uses = admin.req()
                .get(GROUPS + "/" + groupId + "/invitations")
                .then()
                .extract()
                .path("[0].uses");
        assertThat(uses).isEqualTo(people);
    }
}
