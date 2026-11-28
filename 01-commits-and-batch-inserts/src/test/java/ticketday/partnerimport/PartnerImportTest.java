package ticketday.partnerimport;

import ticketday.partnerimport.service.PartnerTicketImportService;
import ticketday.partnerimport.model.PartnerFile;
import ticketday.partnerimport.model.PartnerTicket;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import ticketday.database.ServerStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What every step's test class shares: one draw, an empty ticket table before each test, partner
 * files to import, and the server counters. Each subclass sets its own connection URL.
 */
@SpringBootTest
abstract class PartnerImportTest {

    static final long DRAW_ID = 1;
    static final String PARTNER = "KIOSK_NORD";

    final Logger log = LoggerFactory.getLogger(getClass());

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    PartnerTicketImportService partnerTicketImportService;

    ServerStatus serverStatus;

    @BeforeEach
    void startWithOneDrawAndNoTickets() {
        serverStatus = new ServerStatus(jdbcClient);
        jdbcClient.sql("DELETE FROM ticket").update();
        jdbcClient.sql("DELETE FROM draw").update();
        jdbcClient.sql("""
                INSERT INTO draw (draw_id, game, draw_at, sales_close_at)
                VALUES (:drawId, 'LOTTO_6_49', '2026-11-28 19:25:00', '2026-11-28 19:00:00')""")
                .param("drawId", DRAW_ID)
                .update();
    }

    /** A file of distinct tickets, KN-1 to KN-count. */
    static PartnerFile partnerFile(int count) {
        final List<PartnerTicket> tickets = new ArrayList<>(count);
        final Instant firstSale = Instant.parse("2026-11-27T08:00:00Z");
        for (int i = 1; i <= count; i++) {
            tickets.add(new PartnerTicket("KN-" + i, "03 11 19 27 38 45", 120, firstSale.plusSeconds(i)));
        }
        return new PartnerFile(PARTNER, DRAW_ID, tickets);
    }

    /** The same file, with the ticket at a 1-based position carrying numbers too long for the column. */
    static PartnerFile withBrokenTicketAt(PartnerFile file, int position) {
        final List<PartnerTicket> tickets = new ArrayList<>(file.tickets());
        final PartnerTicket good = tickets.get(position - 1);
        tickets.set(position - 1, new PartnerTicket(
                good.partnerRef(), "03 11 19 27 38 45 SUPERZAHL 7 SPIEL77", good.stakeCents(), good.soldAt()));
        return new PartnerFile(file.partner(), file.drawId(), tickets);
    }

    /** What the server counted while one import ran, and how long it took. */
    record Measurement(long inserts, long transactions, long logFlushes, long millis) {
    }

    /**
     * Runs the import, logs what the server counted during it, and returns the numbers. The line
     * is logged even when the test passes: compare it with your prediction, and with the other steps.
     */
    Measurement measure(String label, Runnable importRun) {
        final long insertsBefore = serverStatus.read("Com_insert");
        final long transactionsBefore = serverStatus.read("Binlog_cache_use");
        final long logFlushesBefore = serverStatus.read("Innodb_os_log_fsyncs");
        final long start = System.nanoTime();

        importRun.run();

        final Measurement measurement = new Measurement(
                serverStatus.read("Com_insert") - insertsBefore,
                serverStatus.read("Binlog_cache_use") - transactionsBefore,
                serverStatus.read("Innodb_os_log_fsyncs") - logFlushesBefore,
                (System.nanoTime() - start) / 1_000_000);
        log.info("""
                {}
                  INSERT statements  {}
                  transactions       {}
                  redo log flushes   {}
                  time               {} ms""", label,
                String.format("%,8d", measurement.inserts()), String.format("%,8d", measurement.transactions()),
                String.format("%,8d", measurement.logFlushes()), String.format("%,8d", measurement.millis()));
        return measurement;
    }

    long ticketCount() {
        return jdbcClient.sql("SELECT COUNT(*) FROM ticket").query(Long.class).single();
    }

    long distinctRefCount() {
        return jdbcClient.sql("SELECT COUNT(DISTINCT channel_ref) FROM ticket").query(Long.class).single();
    }
}
