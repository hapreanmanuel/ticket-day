package ticketday.mytickets;

import ticketday.mytickets.model.PlayerTotals;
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

        // When - the screen header's totals are loaded, for them and for a player with no tickets yet
        final PlayerTotals heavy = ticketRepository.totals(HEAVY_PLAYER);
        final PlayerTotals none = ticketRepository.totals(50_001);

        // Then - the same numbers; zero, not null, for no tickets
        assertEquals(expected, heavy);
        assertEquals(HEAVY_PLAYER_TICKETS, heavy.tickets());
        assertEquals(new PlayerTotals(0, 0), none,
                "a player with no tickets has zero tickets and a zero stake. Hint: in SQL, a sum over no rows isn't 0");
    }

    @Test
    void withTheTicketListIndexTheTotalsGoBackToTheTableForEveryTicket() {
        // Given - step 3's index, which holds player_id and sold_at, but not stake_cents
        useIndexes(MyTicketsIndexes.latestFirst());

        // When - the heavy player's totals are loaded
        final Measurement measured = measure("step 4, the heavy player's totals, " + MyTicketsIndexes.latestFirst(),
                () -> ticketRepository.totals(HEAVY_PLAYER));

        // Then - each of the 20,000 index entries leads to a lookup in the clustered index, several pages each
        assertEquals(HEAVY_PLAYER_TICKETS, measured.rowsExamined());
        assertFalse(measured.plan().contains("Covering"), measured.plan());
        assertTrue(measured.pageReads() >= 2 * HEAVY_PLAYER_TICKETS, "page reads: " + measured.pageReads());
    }

    @Test
    void withACoveringIndexTheTotalsReadOnlyTheIndex() {
        // Given - the index for the ticket list and the totals, alone
        useIndexes(MyTicketsIndexes.listAndTotals());

        // When - the heavy player's totals are loaded
        final Measurement measured = measure("step 4, the heavy player's totals, " + MyTicketsIndexes.listAndTotals(),
                () -> ticketRepository.totals(HEAVY_PLAYER));

        // Then - the same 20,000 entries, read from the index alone: a few hundred pages
        assertEquals(HEAVY_PLAYER_TICKETS, measured.rowsExamined());
        assertTrue(measured.plan().contains("Covering index lookup"), """
                The plan says "Index lookup", not "Covering index lookup": for each of the player's tickets, the \
                server still goes back to the clustered index for something the index doesn't hold. Hint: compare \
                the columns totals() reads with the columns in your index.
                """ + measured.plan());
        assertTrue(measured.pageReads() <= 5_000, measured.pageReads() + """
                 page reads for one player's totals, a few for every ticket they own. Hint: the plan logged \
                above shows where they go.""");
    }

    @Test
    void theCoveringIndexStillServesTheTicketListWithoutSorting() {
        // Given - the index for the ticket list and the totals, alone
        useIndexes(MyTicketsIndexes.listAndTotals());

        // When - the heavy player's ticket list is loaded
        final Measurement measured = measure("step 4, the heavy player's ticket list, " + MyTicketsIndexes.listAndTotals(),
                () -> ticketRepository.latest(HEAVY_PLAYER, LIST_SIZE));

        // Then - as in step 3: 20 rows read, none sorted
        assertEquals(0, measured.rowsSorted(), measured.rowsSorted() + """
                 rows sorted: this index replaces step 3's, and the ticket list no longer comes out of it in order. \
                Hint: the server skips the sort only when the columns right after the equality column are the \
                ORDER BY's columns, in its order and directions. It reasons from the index definition, never from \
                how the data happens to correlate. Compare the Sort line in the plan with your index, column by \
                column, and remember which column InnoDB adds to every secondary index, and where.""");
        assertEquals(LIST_SIZE, measured.rowsExamined());
    }
}
