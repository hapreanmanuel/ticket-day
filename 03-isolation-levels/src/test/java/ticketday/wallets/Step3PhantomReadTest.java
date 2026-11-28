package ticketday.wallets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ticketday.wallets.repository.TicketRepository;
import ticketday.wallets.service.SettlementService;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

class Step3PhantomReadTest extends IsolationTest {

    private static final long POOL = 100_000;

    @Autowired
    SettlementService settlementService;

    /**
     * The real repository, with a last-second sale slipped in right after the count.
     */
    @MockitoSpyBean
    TicketRepository ticketRepository;

    @Test
    void thePoolGoesOnlyToTheTicketsItWasSplitAmong() throws SQLException {
        try (Session lastSecondSale = session("B", READ_COMMITTED)) {
            // Given - one winning ticket, and a last-second sale of another that commits right after the
            // settlement has counted the winners
            doAnswer(invocation -> {
                final Object winners = invocation.callRealMethod();
                log.info("settlement: counts {} winning ticket(s)", winners);
                if (lastSecondSale.tryInsertWinningTicket("SALE-LAST-SECOND")) {
                    lastSecondSale.commit();
                }
                return winners;
            }).when(ticketRepository).countWinning(any(), anyLong(), anyString());

            // When - the draw is settled with a pool of 1000.00
            final long splitAmong = settlementService.settle(DRAW_ID, WINNING_NUMBERS, POOL);
            final long ticketsPaid = jdbcClient.sql("SELECT COUNT(*) FROM ticket WHERE draw_id = 1 AND prize_cents IS NOT NULL")
                    .query(Long.class).single();
            final long paidOut = jdbcClient.sql("SELECT COALESCE(SUM(prize_cents), 0) FROM ticket WHERE draw_id = 1")
                    .query(Long.class).single();
            log.info("settlement: split the pool {} way(s), paid {} ticket(s), {} in all",
                    splitAmong, ticketsPaid, money(paidOut));

            // Then - the prizes went to the tickets the pool was split among, and add up to the pool
            assertEquals(splitAmong, ticketsPaid, """
                    The settlement split the pool of %s %d way(s), and paid %d tickets: %s paid out in all. \
                    A ticket sold after it counted the winners got a full share. Hint: the count reads the \
                    transaction's snapshot; the UPDATE that records the prizes works on the current rows. What \
                    could keep new tickets out of the range the settlement counted until it commits?\
                    """.formatted(money(POOL), splitAmong, ticketsPaid, money(paidOut)));
            assertEquals(POOL, paidOut, "the prizes add up to the pool");
        }
    }
}
