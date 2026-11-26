package ticketday.mytickets;

import org.junit.jupiter.api.Test;
import ticketday.mytickets.tooling.MyTicketsIndexes;

import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class Step3ColumnOrderTest extends MyTicketsTest {

    /** The same two columns as the page's index, the other way round. */
    private static final String SOLD_AT_FIRST = "CREATE INDEX ix_ticket_sold_at_player ON ticket (sold_at, player_id)";

    @Test
    void withTheRightIndexAHeavyPlayersPageReadsTwentyRowsAndSortsNone() {
        // Given - the index for the page
        useIndexes(MyTicketsIndexes.latestFirst());

        // When - the heavy player's page is loaded
        final Measurement measured = measure("step 3, a heavy player's page, " + MyTicketsIndexes.latestFirst(),
                () -> myTickets.latest(HEAVY_PLAYER, PAGE_SIZE));

        // Then - the index hands over the newest 20 in page order, ties included: nothing else is read or sorted
        assertEquals(PAGE_SIZE, measured.rowsExamined());
        assertEquals(0, measured.rowsSorted());
        assertFalse(measured.plan().contains("Sort"), measured.plan());
    }

    @Test
    void withTheRightIndexATypicalPlayersPageStaysCheap() {
        // Given - the index for the page
        useIndexes(MyTicketsIndexes.latestFirst());

        // When - a typical player's page is loaded
        final Measurement measured = measure("step 3, a typical player's page, " + MyTicketsIndexes.latestFirst(),
                () -> myTickets.latest(TYPICAL_PLAYER, PAGE_SIZE));

        // Then - still no more rows than the player has
        assertTrue(measured.rowsExamined() <= TYPICAL_PLAYER_TICKETS, "rows examined: " + measured.rowsExamined());
    }

    @Test
    void theReceiptViewShowsNewestPurchasesFirstAndEachPurchaseInFillInOrder() {
        // Given - a heavy player, whose tickets were bought 5 at a time, and the receipt view's index
        useIndexes(MyTicketsIndexes.purchaseOrder());

        // When - a page of 7 is loaded in the receipt view's order
        final List<TicketSummary> page = myTickets.latestInPurchaseOrder(HEAVY_PLAYER, 7);

        // Then - newest purchase first, and within a purchase, the lower ticket id first
        assertEquals(7, page.size());
        assertEquals(page.stream()
                        .sorted(Comparator.comparing(TicketSummary::soldAt).reversed()
                                .thenComparing(TicketSummary::ticketId))
                        .toList(),
                page);
        assertEquals(myTickets.latest(HEAVY_PLAYER, 5).getFirst().soldAt(), page.getFirst().soldAt());
    }

    @Test
    void theReceiptViewReadsTwentyRowsAndSortsNoneWithItsOwnIndex() {
        // Given - the receipt view's index
        useIndexes(MyTicketsIndexes.purchaseOrder());

        // When - the heavy player's receipt view is loaded
        final Measurement measured = measure("step 3, a heavy player's receipt view, " + MyTicketsIndexes.purchaseOrder(),
                () -> myTickets.latestInPurchaseOrder(HEAVY_PLAYER, PAGE_SIZE));

        // Then - like the page with its index: 20 rows read, nothing sorted
        assertEquals(PAGE_SIZE, measured.rowsExamined());
        assertEquals(0, measured.rowsSorted());
        assertFalse(measured.plan().contains("Sort"), measured.plan());
    }

    @Test
    void theSameColumnsTheOtherWayRound() {
        // Given - the page's two columns, sale time first, next to the migration's index on player_id
        useIndexes(SOLD_AT_FIRST);

        // When - the heavy player's page and a typical player's page are loaded
        final Measurement heavy = measure("step 3, a heavy player's page, " + SOLD_AT_FIRST,
                () -> myTickets.latest(HEAVY_PLAYER, PAGE_SIZE));
        final Measurement typical = measure("step 3, a typical player's page, " + SOLD_AT_FIRST,
                () -> myTickets.latest(TYPICAL_PLAYER, PAGE_SIZE));

        // Then - write your expectations as assertions, before you run this test. With this index, does
        // the server read the heavy player's tickets and the typical player's the same way? Assert what
        // you believe about each plan: which index it works through, whether it scans, and which of the
        // two players costs more rows.
        // Hints: a Measurement holds the plan as text, and whether the statement scanned a whole index.
        // The optimizer plans each statement anew, from what its statistics say about the value it's given.
        fail("Write the Then: your expectations for both players");
    }
}
