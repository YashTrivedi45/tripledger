package app.tripledger.app.finance;

import static app.tripledger.app.finance.FinanceTestSupport.addPlaceholders;
import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expenseBody;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.paidBy;
import static app.tripledger.app.finance.FinanceTestSupport.postExpense;
import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Everyone in a trip adding expenses at the same instant: every posting takes the group's next ledger sequence, so the
 * transactions conflict. Same-group writes queue on the instance and conflicting transactions back off and retry
 * (Phase 10, finding F8), so every posting succeeds once, the sequence has no gaps, and the ledger reconciles.
 */
@QuarkusTest
class ConcurrentPostingTest {

    @Test
    void simultaneousPostingsToOneTripAllLandOnceAndReconcile() throws Exception {
        var admin = TestUsers.register("Yash");
        String groupId = createFundGroup(admin, "Rush hour");
        List<String> payers = new ArrayList<>(
                addPlaceholders(admin, groupId, "Ankit", "Kedar", "Mihir", "Priya", "Riya", "Sameer", "Tanvi", "Vikram")
                        .values());

        int postings = 24;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(12);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < postings; i++) {
                String payer = payers.get(i % payers.size());
                String amount = (100 + i) + ".37"; // paise remainders spread over 9 people
                results.add(pool.submit(() -> {
                    start.await();
                    return postExpense(admin, groupId, expenseBody(amount, "Snack", List.of(paidBy(payer))))
                            .statusCode(201)
                            .extract()
                            .path("status");
                }));
            }
            start.countDown();
            for (var r : results) {
                assertThat(r.get()).isEqualTo("CONFIRMED"); // an admin's entry for others is confirmed at once
            }
        } finally {
            pool.shutdownNow();
        }

        List<Integer> seqs = admin.req()
                .get(g(groupId) + "/ledger?limit=200")
                .then()
                .statusCode(200)
                .extract()
                .path("seq");
        assertThat(seqs)
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(1, postings).boxed().toList());

        boolean ok = admin.req()
                .get(g(groupId) + "/reconciliation")
                .then()
                .statusCode(200)
                .extract()
                .path("ok");
        assertThat(ok).isTrue();
    }
}
