package ticketday.mytickets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ticketday.mytickets.tooling.DigestSummary;
import ticketday.mytickets.tooling.MyTicketsIndexes;
import ticketday.mytickets.tooling.StatementDigests;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class Step5PageTimeTest extends MyTicketsTest {

    private static final int LOADS = 50;

    @Autowired
    StatementDigests statementDigests;

    @Test
    void theDigestsShowTheFix() {
        // Given - the usual traffic with the migrations' indexes only, and the page's statement in the digests
        useIndexes();
        final DigestSummary before = pageDigestAfterTraffic("step 5, digests before the index");

        // When - the same traffic again, with the index from step 4
        useIndexes(MyTicketsIndexes.pageAndTotals());
        final DigestSummary after = pageDigestAfterTraffic("step 5, digests with " + MyTicketsIndexes.pageAndTotals());

        // Then - the same 105 pages, found in the same table you used to find the problem, examine at
        // least ten times fewer rows
        assertTrue(after.rowsExamined() * 10 <= before.rowsExamined(),
                "rows examined before " + before.rowsExamined() + ", after " + after.rowsExamined());
    }

    /** Empties the digests, serves the usual traffic, prints the costliest statements, and returns the page's. */
    private DigestSummary pageDigestAfterTraffic(String label) {
        emptyTheDigests();
        serveTraffic();
        final List<DigestSummary> top = statementDigests.top(5);
        printDigests(label, top);
        return top.stream()
                .filter(digest -> digest.digestText().contains(PAGE_DIGEST_MARK))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the page's statement isn't in the digests: " + top));
    }

    @Test
    void theHeavyPlayersPageLoadsAtLeastFiveTimesFasterWithTheCoveringIndex() {
        // Given - the heavy player's page and totals, loaded with the migrations' indexes only
        useIndexes();
        final long beforeMillis = loadHeavyPlayersPage("step 5, the migrations' indexes only");

        // When - the same, with the index from step 4
        useIndexes(MyTicketsIndexes.pageAndTotals());
        final long afterMillis = loadHeavyPlayersPage("step 5, " + MyTicketsIndexes.pageAndTotals());

        // Then - at least five times faster, even with every page already in memory
        assertTrue(afterMillis * 5 <= beforeMillis, "before " + beforeMillis + " ms, after " + afterMillis + " ms");
    }

    /** Loads the page and its totals LOADS times, prints the time per load, and returns the total. */
    private long loadHeavyPlayersPage(String label) {
        // one load first, so both runs find the pages they need already in the buffer pool
        myTickets.latest(HEAVY_PLAYER, PAGE_SIZE);
        myTickets.totals(HEAVY_PLAYER);
        final long start = System.nanoTime();
        for (int i = 0; i < LOADS; i++) {
            myTickets.latest(HEAVY_PLAYER, PAGE_SIZE);
            myTickets.totals(HEAVY_PLAYER);
        }
        final long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("%s%n  %,d loads of the page and its totals in %,d ms: %.1f ms each%n%n",
                label, LOADS, millis, (double) millis / LOADS);
        return millis;
    }
}
