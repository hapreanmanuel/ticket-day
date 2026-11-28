package ticketday.wallets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import ticketday.wallets.repository.WalletRepository;
import ticketday.wallets.service.PayoutService;

import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class Step4CheckThenActTest extends IsolationTest {

    private static final long EIGHTY = 8_000;

    /** Runs once, right after the next call to any method of WalletRepository returns. */
    private static final AtomicReference<Runnable> AFTER_NEXT_WALLET_CALL = new AtomicReference<>();

    /**
     * The real WalletRepository, wrapped so that a second withdrawal can start right after the first
     * one's first statement on the wallet, whichever statement that is: a fix may read and write the
     * wallet differently.
     */
    @TestConfiguration
    static class HookedWalletRepository {

        @Bean
        @Primary
        WalletRepository hookedWalletRepository() {
            return mock(WalletRepository.class, withSettings().spiedInstance(new WalletRepository()).defaultAnswer(invocation -> {
                final Object result = invocation.callRealMethod();
                final Runnable hook = AFTER_NEXT_WALLET_CALL.getAndSet(null);
                if (hook != null) {
                    hook.run();
                }
                return result;
            }));
        }
    }

    @Autowired
    PayoutService payoutService;

    @Test
    void aWithdrawalCoveredByTheBalanceGoesThrough() {
        // Given - a wallet with 100.00

        // When - 80.00 are withdrawn
        final boolean withdrawn = payoutService.withdraw(PLAYER_WITH_MONEY, EIGHTY);

        // Then - it went through, and 20.00 are left
        assertTrue(withdrawn);
        assertEquals(2_000, balanceNow(PLAYER_WITH_MONEY));
    }

    @Test
    void aWithdrawalLargerThanTheBalanceIsRefused() {
        // Given - a wallet with 100.00

        // When - 120.00 are withdrawn
        final boolean withdrawn = payoutService.withdraw(PLAYER_WITH_MONEY, 12_000);

        // Then - refused, and the balance is untouched
        assertFalse(withdrawn);
        assertEquals(HUNDRED, balanceNow(PLAYER_WITH_MONEY));
    }

    @Test
    void twoWithdrawalsAtOnceCannotSpendTheSameMoneyTwice() throws Exception {
        // Given - a wallet with 100.00, and a second withdrawal of 80.00 that starts right after the first
        // one's first statement on the wallet (it gets two seconds to finish; if it's still waiting by
        // then, the first one carries on)
        final ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            final AtomicReference<Future<Boolean>> second = new AtomicReference<>();
            AFTER_NEXT_WALLET_CALL.set(() -> {
                log.info("the first withdrawal has run its first statement on the wallet; the second one starts");
                second.set(other.submit(() -> payoutService.withdraw(PLAYER_WITH_MONEY, EIGHTY)));
                try {
                    second.get().get(2, TimeUnit.SECONDS);
                    log.info("the second withdrawal finished while the first one was still running");
                } catch (TimeoutException waiting) {
                    log.info("the second withdrawal is still waiting after 2 s; the first one carries on");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });

            // When - the first withdrawal of 80.00 runs, with the second one starting inside it
            final boolean first;
            final boolean secondWithdrawn;
            try {
                first = payoutService.withdraw(PLAYER_WITH_MONEY, EIGHTY);
                assertNotNull(second.get(), "the second withdrawal never started: the first one made no call to WalletRepository");
                secondWithdrawn = second.get().get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                if (causedByDeadlock(e)) {
                    fail("""
                            MySQL found a deadlock between the two withdrawals and rolled one of them back: each held \
                            a lock on the wallet's row that the other's write needed. Hint: there are shared locks and \
                            exclusive locks; two transactions can share one kind, and only one can hold the other. \
                            Which kind does a read take that's about to write?""");
                }
                throw e;
            }
            final long balance = balanceNow(PLAYER_WITH_MONEY);
            log.info("first withdrawal: {}, second: {}, balance now {}",
                    first ? "went through" : "refused", secondWithdrawn ? "went through" : "refused", money(balance));

            // Then - exactly one of the two went through, and 20.00 are left
            assertFalse(first && secondWithdrawn, """
                    Both withdrawals of 80.00 went through, from a wallet with 100.00, and the balance shows %s: \
                    160.00 left the wallet, and only 80.00 were taken off it. The first withdrawal checked a \
                    balance that was already being spent, then wrote a new balance computed from that stale value. \
                    Hint: under REPEATABLE READ, a plain SELECT reads the transaction's snapshot, while an UPDATE \
                    changes the current row. Either make the check read the current row and keep anyone else from \
                    changing it until you commit, or let the write itself check the condition.\
                    """.formatted(money(balance)));
            assertTrue(first || secondWithdrawn, "the wallet covered one withdrawal of 80.00, but both were refused");
            assertEquals(2_000, balance, "100.00 minus one withdrawal of 80.00");
        } finally {
            AFTER_NEXT_WALLET_CALL.set(null);
            other.shutdownNow();
        }
    }

    private static boolean causedByDeadlock(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1213) {
                return true;
            }
        }
        return false;
    }
}
