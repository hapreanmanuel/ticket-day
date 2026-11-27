package ticketday.mytickets;

import org.junit.jupiter.api.Test;
import ticketday.mytickets.tooling.MyTicketsIndexes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Step4CoveringIndexTest extends MyTicketsTest {

    @Test
    void theTotalsCountEveryTicketAndAddUpTheStakes() {
        // Given - the heavy player's tickets, counted and summed by the test itself
        final PlayerTotals expected = jdbcClient.sql("""
                        SELECT COUNT(*) AS tickets, SUM(stake_cents) AS stake_cents
                        FROM ticket
                        WHERE player_id = :playerId""")
                .param("playerId", HEAVY_PLAYER)
                .query(PlayerTotals.class).single();

        // When - the page header's totals are loaded, for them and for a player with no tickets yet
        final PlayerTotals heavy = myTickets.totals(HEAVY_PLAYER);
        final PlayerTotals none = myTickets.totals(50_001);

        // Then - the same numbers; zero, not null, for no tickets
        assertEquals(expected, heavy);
        assertEquals(HEAVY_PLAYER_TICKETS, heavy.tickets());
        assertEquals(new PlayerTotals(0, 0), none);
    }

    @Test
    void withThePageIndexTheTotalsGoBackToTheTableForEveryTicket() {
        // Given - step 3's index, which holds player_id and sold_at, but not stake_cents
        useIndexes(MyTicketsIndexes.latestFirst());

        // When - the heavy player's totals are loaded
        final Measurement measured = measure("step 4, the heavy player's totals, " + MyTicketsIndexes.latestFirst(),
                () -> myTickets.totals(HEAVY_PLAYER));

        // Then - each of the 20,000 index entries leads to a lookup in the clustered index, several pages each
        assertEquals(HEAVY_PLAYER_TICKETS, measured.rowsExamined());
        assertFalse(measured.plan().contains("Covering"), measured.plan());
        assertTrue(measured.pageReads() >= 2 * HEAVY_PLAYER_TICKETS, "page reads: " + measured.pageReads());
    }

    @Test
    void withACoveringIndexTheTotalsReadOnlyTheIndex() {
        // Given - the index for the page and the totals, alone
        useIndexes(MyTicketsIndexes.pageAndTotals());

        // When - the heavy player's totals are loaded
        final Measurement measured = measure("step 4, the heavy player's totals, " + MyTicketsIndexes.pageAndTotals(),
                () -> myTickets.totals(HEAVY_PLAYER));

        // Then - the same 20,000 entries, read from the index alone: a few hundred pages
        assertEquals(HEAVY_PLAYER_TICKETS, measured.rowsExamined());
        assertTrue(measured.plan().contains("Covering index lookup"), measured.plan());
        assertTrue(measured.pageReads() <= 5_000, "page reads: " + measured.pageReads());
    }

    @Test
    void theCoveringIndexStillServesThePageWithoutSorting() {
        // Given - the index for the page and the totals, alone
        useIndexes(MyTicketsIndexes.pageAndTotals());

        // When - the heavy player's page is loaded
        final Measurement measured = measure("step 4, the heavy player's page, " + MyTicketsIndexes.pageAndTotals(),
                () -> myTickets.latest(HEAVY_PLAYER, PAGE_SIZE));

        // Then - as in step 3: 20 rows read, none sorted
        assertEquals(PAGE_SIZE, measured.rowsExamined());
        assertEquals(0, measured.rowsSorted());
    }
}
