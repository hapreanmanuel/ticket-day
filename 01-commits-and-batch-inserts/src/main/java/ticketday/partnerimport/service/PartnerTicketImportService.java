package ticketday.partnerimport.service;

import ticketday.partnerimport.model.PartnerFile;
import ticketday.partnerimport.model.PartnerTicket;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Imports a retail partner's ticket file into the ticket table, with the partner as the sales channel.
 */
@Service
public class PartnerTicketImportService {

    private static final String INSERT_TICKET = "INSERT INTO ticket (draw_id, sales_channel, channel_ref, numbers, stake_cents, sold_at) " +
            "VALUES (?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public PartnerTicketImportService(JdbcTemplate jdbcTemplate, TransactionTemplate transactionTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Step 1: one INSERT per ticket, each committed on its own.
     */
    public void importOneByOne(PartnerFile file) {
        throw new UnsupportedOperationException("Step 1");
    }

    /**
     * Step 2: one INSERT per ticket, all in one transaction.
     */
    public void importInOneTransaction(PartnerFile file) {
        throw new UnsupportedOperationException("Step 2");
    }

    /**
     * Steps 3 and 4: JDBC batches of batchSize, all in one transaction.
     */
    public void importInBatches(PartnerFile file, int batchSize) {
        throw new UnsupportedOperationException("Step 3");
    }

    /**
     * Step 5: one transaction per chunk of chunkSize tickets; importing a file again is safe.
     */
    public void importInChunks(PartnerFile file, int chunkSize) {
        throw new UnsupportedOperationException("Step 5");
    }
}
