package ticketday.wallets;

import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ticketday.wallets.model.SafeguardingReport;
import ticketday.wallets.repository.WalletRepository;
import ticketday.wallets.service.SafeguardingReportService;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

class Step2NonRepeatableReadTest extends IsolationTest {

    @Autowired
    SafeguardingReportService safeguardingReportService;

    /** The real repository, with a payout slipped in before or after the report's first read of the wallets. */
    @MockitoSpyBean
    WalletRepository walletRepository;

    @Test
    void theTotalAgreesWithTheWalletsListed() throws SQLException {
        try (Session payout = session("B", READ_COMMITTED)) {
            // Given - a payout of 50.00 from player 1's wallet that commits right after the report's first
            // read of the wallets
            afterFirstWalletRead(() -> {
                payout.setBalance(PLAYER_WITH_MONEY, 5_000);
                payout.commit();
            });

            // When - the safeguarding report runs
            final SafeguardingReport report = safeguardingReportService.run();
            log.info("report: total {}, wallets listed add up to {}",
                    money(report.totalHeldCents()), money(report.sumOfBalances()));

            // Then - the total and the wallets listed agree
            assertEquals(report.totalHeldCents(), report.sumOfBalances(), """
                    The report's total says %s, and the wallets it lists add up to %s: a payout of 50.00 \
                    committed between the two reads, and the report saw it in one and not in the other. Finance \
                    can't sign a report that disagrees with itself. Hint: look at what each of the report's \
                    statements reads from: a view of the data of its own, or one shared by the whole transaction.\
                    """.formatted(money(report.totalHeldCents()), money(report.sumOfBalances())));
        }
    }

    @Test
    void theReportShowsTheWalletsAsOfItsTimeStamp() throws SQLException {
        try (Session payout = session("B", READ_COMMITTED)) {
            // Given - a payout of 50.00 from player 1's wallet that commits just before the report's first
            // read of the wallets, a few milliseconds apart from anything the report does
            final AtomicReference<LocalDateTime> payoutCommitted = new AtomicReference<>();
            beforeFirstWalletRead(() -> {
                pause();
                payout.setBalance(PLAYER_WITH_MONEY, 5_000);
                payout.commit();
                payoutCommitted.set(payout.databaseTime());
                pause();
            });

            // When - the safeguarding report runs
            final SafeguardingReport report = safeguardingReportService.run();
            final boolean committedAfterTheStamp = report.asOf().isBefore(payoutCommitted.get());
            final long expected = committedAfterTheStamp ? HUNDRED : 5_000;
            log.info("report: as of {}, total {}, player 1 at {}; the payout committed by {}",
                    report.asOf(), money(report.totalHeldCents()),
                    money(report.balancesCents().get(PLAYER_WITH_MONEY)), payoutCommitted.get());

            // Then - the report shows the wallets as they were at its time stamp: with the payout if it
            // committed before the stamp, without it if it committed after
            assertEquals(expected, report.balancesCents().get(PLAYER_WITH_MONEY), """
                    The report is stamped %s and shows player 1 at %s, but the payout of 50.00 committed by %s, \
                    %s the stamp: the figures and the time stamp come from different moments. A report as of a \
                    cut-off has to show the cut-off. Hint: the time stamp reads no table, so it doesn't take the \
                    report's view of the data; the first statement that reads a table does. Either take that view \
                    as early as the stamp, or read the stamp as late as the view.\
                    """.formatted(report.asOf(), money(report.balancesCents().get(PLAYER_WITH_MONEY)),
                    payoutCommitted.get(), committedAfterTheStamp ? "after" : "before"));
            assertEquals(expected, report.totalHeldCents(), "the total as of the time stamp");
        }
    }

    private void afterFirstWalletRead(Runnable otherWork) throws SQLException {
        final AtomicBoolean done = new AtomicBoolean();
        final Answer<Object> readThenWork = invocation -> {
            final Object result = invocation.callRealMethod();
            if (done.compareAndSet(false, true)) {
                log.info("report: has read the wallets for the first time");
                otherWork.run();
            }
            return result;
        };
        doAnswer(readThenWork).when(walletRepository).totalHeld(any());
        doAnswer(readThenWork).when(walletRepository).balances(any());
    }

    private void beforeFirstWalletRead(Runnable otherWork) throws SQLException {
        final AtomicBoolean done = new AtomicBoolean();
        final Answer<Object> workThenRead = invocation -> {
            if (done.compareAndSet(false, true)) {
                log.info("report: about to read the wallets for the first time");
                otherWork.run();
            }
            return invocation.callRealMethod();
        };
        doAnswer(workThenRead).when(walletRepository).totalHeld(any());
        doAnswer(workThenRead).when(walletRepository).balances(any());
    }

    /** Keeps the payout's commit and the report's statements in different milliseconds of the clock. */
    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
