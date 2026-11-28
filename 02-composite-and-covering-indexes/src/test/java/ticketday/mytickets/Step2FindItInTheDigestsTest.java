package ticketday.mytickets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ticketday.mytickets.tooling.DigestSummary;
import ticketday.mytickets.tooling.StatementDigestRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Step2FindItInTheDigestsTest extends MyTicketsTest {

    /** A backoffice export: it sends every row it reads, so it costs time but wastes nothing. */
    private static final String EXPORT =
            "SELECT ticket_id, draw_id, stake_cents FROM ticket WHERE ticket_id <= :lastId";
    /** Reads 2,000 rows to send one: very wasteful per row, but it ran once and cost almost nothing. */
    private static final String CHEAP_BUT_WASTEFUL = "SELECT MAX(stake_cents) FROM ticket WHERE ticket_id <= 2000";
    /** An update sends no rows by nature: rows sent says nothing about whether it wastes work. */
    private static final String UPDATE = "UPDATE player SET email = email WHERE player_id = 2";

    @Autowired
    StatementDigestRepository statementDigestRepository;

    @BeforeEach
    void onlyTheMigrationsIndexes() {
        useIndexes();
    }

    @Test
    void theHeavyPlayersTicketListTopsTheDigestsThoughAnotherStatementRunsMoreOften() {
        // Given - the digest table emptied
        emptyTheDigests();

        // When - the app serves its usual traffic
        serveTraffic();
        final List<DigestSummary> top = statementDigestRepository.top(5);

        // Then - the ticket list's statement comes first: one shape for all 105 lists, whichever the player
        logDigests("step 2, the costliest statements", top);
        final DigestSummary first = top.getFirst();
        assertTrue(first.digestText().contains(LIST_DIGEST_MARK), first.digestText());
        assertEquals(105, first.executions());
        assertTrue(first.rowsExamined() >= 5 * HEAVY_PLAYER_TICKETS, "rows examined: " + first.rowsExamined());
        // and the detail view, run more often, is in the list too, below it
        assertTrue(top.stream().anyMatch(digest -> digest.executions() == 300), top.toString());
    }

    @Test
    void theStatementWorthFixingIsTheWastefulOneNotTheCostliest() {
        // Given - the usual traffic, plus five runs of a backoffice export that reads and sends 300,000 tickets,
        // one cheap statement that reads 2,000 rows to send one, and one update, which sends no rows at all
        emptyTheDigests();
        serveTraffic();
        for (int i = 0; i < 5; i++) {
            jdbcClient.sql(EXPORT).param("lastId", 300_000).query().listOfRows();
        }
        jdbcClient.sql(CHEAP_BUT_WASTEFUL).query().listOfRows();
        jdbcClient.sql(UPDATE).update();
        final List<DigestSummary> top = statementDigestRepository.top(10);
        logDigests("step 2, with the export", top);

        // When - you choose the statement to fix first
        final DigestSummary chosen = statementDigestRepository.worthFixing(top).orElseThrow();

        // Then - the export costs the most time, but it sends every row it reads: an index can't make it read less.
        // The cheap statement wastes more per row but costs almost nothing, and the update sends no rows by nature.
        // The ticket list reads about fifty rows for each one it shows, and costs the most of the wasteful ones: that's the one
        assertFalse(top.getFirst().digestText().contains(LIST_DIGEST_MARK), "expected the export on top: " + top);
        assertTrue(top.stream().anyMatch(digest -> digest.digestText().startsWith("SELECT MAX")), top.toString());
        assertTrue(top.stream().anyMatch(digest -> digest.digestText().startsWith("UPDATE")), top.toString());
        assertTrue(chosen.digestText().contains(LIST_DIGEST_MARK), "chosen: " + chosen.digestText());
        log.info("step 2, worth fixing first: {}", chosen.digestText());
    }
}
