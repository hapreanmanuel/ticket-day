package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Step4RewrittenBatchesTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "rewriteBatchedStatements=true");
    }

    @Test
    void theDriverTurnsEachBatchIntoOneMultiRowInsert() {
        // Given - a file of 2,000 tickets
        final PartnerFile file = partnerFile(2_000);

        // When - the same code as step 3 runs, with rewriteBatchedStatements=true on the connection
        final Measurement measured = measure("step 4, rewritten batches",
                () -> partnerTicketImportService.importInBatches(file, 500));

        // Then - all stored in a single transaction, with one INSERT per batch of 500
        assertEquals(2_000, ticketCount());
        assertEquals(1, measured.transactions());
        assertEquals(4, measured.inserts());
    }
}
