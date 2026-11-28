package ticketday.wallets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ticketday.wallets.model.SafeguardingReport;
import ticketday.wallets.service.SafeguardingReportService;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Step1DirtyReadTest extends IsolationTest {

    @Autowired
    SafeguardingReportService safeguardingReportService;

    @Test
    void theReportCountsOnlyMoneyTheWalletsReallyHold() {
        try (Session topUp = session("B", READ_COMMITTED)) {
            // Given - a card top-up of 50.00 to the player who had nothing, not committed yet: the card
            // issuer hasn't answered
            topUp.setBalance(PLAYER_WITHOUT_MONEY, 5_000);

            // When - the safeguarding report runs; then the issuer declines the card, and the top-up rolls back
            final long start = System.nanoTime();
            final SafeguardingReport report = safeguardingReportService.run();
            final long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();
            log.info("report: {} held, player 2 at {}; took {} ms while B held its lock",
                    money(report.totalHeldCents()), money(report.balancesCents().get(PLAYER_WITHOUT_MONEY)), millis);
            topUp.rollback();

            // Then - the report shows the 100.00 the wallets hold, and nothing for player 2
            assertEquals(HUNDRED, report.totalHeldCents(), """
                    The report says %s held, and the wallets hold %s: it counted a top-up of 50.00 that \
                    hadn't committed, and was then declined. The regulator now has a figure for money the \
                    broker never had. Hint: the report's connection decides how much of other transactions' \
                    unfinished work it sees. The report took %d ms; is that setting buying anything?\
                    """.formatted(money(report.totalHeldCents()), money(HUNDRED), millis));
            assertEquals(0, report.balancesCents().get(PLAYER_WITHOUT_MONEY), "player 2's top-up never happened");
        }
    }
}
