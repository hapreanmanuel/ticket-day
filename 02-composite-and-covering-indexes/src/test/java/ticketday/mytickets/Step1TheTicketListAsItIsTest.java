package ticketday.mytickets;

import ticketday.mytickets.model.TicketSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Step1TheTicketListAsItIsTest extends MyTicketsTest {

    @BeforeEach
    void onlyTheMigrationsIndexes() {
        useIndexes();
    }

    @Test
    void theTicketListShowsThePlayersNewestTicketsFirst() {
        // Given - a heavy player, whose tickets were bought 5 at a time, so 5 share each sold_at

        // When - a list of 7 is loaded: one whole purchase, and part of the one before
        final List<TicketSummary> tickets = ticketRepository.latest(HEAVY_PLAYER, 7);

        // Then - newest first, the higher ticket id first among tickets bought together
        assertEquals(7, tickets.size());
        assertEquals(tickets.stream()
                        .sorted(Comparator.comparing(TicketSummary::soldAt)
                                .thenComparing(TicketSummary::ticketId)
                                .reversed())
                        .toList(),
                tickets);
        // and these are the newest 7: exactly 6 of the player's tickets come before the last one shown
        final TicketSummary last = tickets.getLast();
        assertEquals(6, jdbcClient.sql("""
                        SELECT COUNT(*) FROM ticket
                        WHERE player_id = :playerId AND (sold_at, ticket_id) > (:soldAt, :ticketId)""")
                .param("playerId", HEAVY_PLAYER)
                .param("soldAt", last.soldAt())
                .param("ticketId", last.ticketId())
                .query(Long.class).single());
    }

    @Test
    void aTypicalPlayersTicketListReadsOnlyTheirOwnFewTickets() {
        // Given - a player with 20 tickets, and the index on player_id the migration created

        // When - their ticket list is loaded
        final Measurement measured = measure("step 1, a typical player's ticket list",
                () -> ticketRepository.latest(TYPICAL_PLAYER, LIST_SIZE));

        // Then - the server examined about as many rows as it sent
        assertEquals(LIST_SIZE, measured.rowsSent());
        assertTrue(measured.rowsExamined() <= 2 * TYPICAL_PLAYER_TICKETS, "rows examined: " + measured.rowsExamined());
    }

    @Test
    void aHeavyPlayersTicketListReadsAndSortsAllTheirTicketsToShowTwenty() {
        // Given - a player with 20,000 tickets

        // When - their list of 20 is loaded
        final Measurement measured = measure("step 1, a heavy player's ticket list",
                () -> ticketRepository.latest(HEAVY_PLAYER, LIST_SIZE));

        // Then - the index on player_id is used, and still every one of their tickets is read, then sorted
        assertEquals(LIST_SIZE, measured.rowsSent());
        assertTrue(measured.rowsExamined() >= HEAVY_PLAYER_TICKETS, "rows examined: " + measured.rowsExamined());
        assertTrue(measured.plan().contains("Index lookup on ticket using ix_ticket_player"), measured.plan());
        assertTrue(measured.plan().contains("Sort"), measured.plan());
    }
}
