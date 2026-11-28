package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Step1OneByOneTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "");
    }

    @Test
    void everyTicketInTheFileIsStored() {
        // Given - a file of 2,000 tickets
        final PartnerFile file = partnerFile(2_000);

        // When - it is imported one ticket at a time
        partnerTicketImportService.importOneByOne(file);

        // Then - all 2,000 are in the table
        assertEquals(2_000, ticketCount());
    }

    @Test
    void everyTicketIsItsOwnTransactionAndItsOwnLogFlush() {
        // Given - a file of 2,000 tickets
        final PartnerFile file = partnerFile(2_000);

        // When - it is imported one ticket at a time
        final Measurement measured = measure("step 1, separate transaction for each ticket", () -> partnerTicketImportService.importOneByOne(file));

        // Then - one INSERT and one transaction per ticket, and at least one redo log flush per ticket
        assertEquals(2_000, measured.inserts());
        assertEquals(2_000, measured.transactions());
        assertTrue(measured.logFlushes() >= 2_000, "redo log flushes: " + measured.logFlushes());
    }
}
