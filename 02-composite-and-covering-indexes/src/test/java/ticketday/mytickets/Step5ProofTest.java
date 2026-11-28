package ticketday.mytickets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ticketday.mytickets.tooling.DigestSummary;
import ticketday.mytickets.tooling.MyTicketsIndexes;
import ticketday.mytickets.tooling.StatementDigestRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class Step5ProofTest extends MyTicketsTest {

    private static final int LOADS = 50;

    @Autowired
    StatementDigestRepository statementDigestRepository;

    @Test
    void theDigestsShowTheFix() {
        // Given - the usual traffic with the migrations' indexes only, and the ticket list's statement in the digests
        useIndexes();
        final DigestSummary before = listDigestAfterTraffic("step 5, digests before the index");

        // When - the same traffic again, with the index from step 4
        useIndexes(MyTicketsIndexes.listAndTotals());
        final DigestSummary after = listDigestAfterTraffic("step 5, digests with " + MyTicketsIndexes.listAndTotals());

        // Then - the same 105 lists, found in the same table you used to find the problem, examine at
        // least ten times fewer rows
        assertTrue(after.rowsExamined() * 10 <= before.rowsExamined(),
                "rows examined before " + before.rowsExamined() + ", after " + after.rowsExamined());
    }

    /** Empties the digests, serves the usual traffic, logs the costliest statements, and returns the ticket list's. */
    private DigestSummary listDigestAfterTraffic(String label) {
        emptyTheDigests();
        serveTraffic();
        final List<DigestSummary> top = statementDigestRepository.top(5);
        logDigests(label, top);
        return top.stream()
                .filter(digest -> digest.digestText().contains(LIST_DIGEST_MARK))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the ticket list's statement isn't in the digests: " + top));
    }

    @Test
    void theHeavyPlayersTicketListLoadsAtLeastFiveTimesFasterWithTheCoveringIndex() {
        // Given - the heavy player's ticket list and totals, loaded with the migrations' indexes only
        useIndexes();
        final long beforeMillis = loadHeavyPlayersList("step 5, the migrations' indexes only");

        // When - the same, with the index from step 4
        useIndexes(MyTicketsIndexes.listAndTotals());
        final long afterMillis = loadHeavyPlayersList("step 5, " + MyTicketsIndexes.listAndTotals());

        // Then - at least five times faster, even with every page already in memory
        assertTrue(afterMillis * 5 <= beforeMillis, "before " + beforeMillis + " ms, after " + afterMillis + " ms");
    }

    /** Loads the ticket list and its totals LOADS times, logs the time per load, and returns the total. */
    private long loadHeavyPlayersList(String label) {
        // one load first, so both runs find the pages they need already in the buffer pool
        ticketRepository.latest(HEAVY_PLAYER, LIST_SIZE);
        ticketRepository.totals(HEAVY_PLAYER);
        final long start = System.nanoTime();
        for (int i = 0; i < LOADS; i++) {
            ticketRepository.latest(HEAVY_PLAYER, LIST_SIZE);
            ticketRepository.totals(HEAVY_PLAYER);
        }
        final long millis = (System.nanoTime() - start) / 1_000_000;
        log.info("{}: {} loads of the ticket list and its totals in {} ms, {} ms each",
                label, String.format("%,d", LOADS), String.format("%,d", millis), String.format("%.1f", (double) millis / LOADS));
        return millis;
    }
}
