package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertTrue;

class Step6ThroughputTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "rewriteBatchedStatements=true");
    }

    @Test
    void chunkedMultiRowInsertsAreAtLeastFiveTimesFasterThanOneByOne() {
        // Given - a file of 10,000 tickets
        final PartnerFile file = partnerFile(10_000);

        // When - it is imported one by one, then (into an empty table again) in chunks of 1,000
        final long oneByOneMillis = measure("step 6, one by one",
                () -> partnerTicketImportService.importOneByOne(file)).millis();
        jdbcClient.sql("DELETE FROM ticket").update();
        final long chunkedMillis = measure("step 6, chunks of 1,000",
                () -> partnerTicketImportService.importInChunks(file, 1_000)).millis();

        // Then - the chunked import is at least five times faster, even with the data in memory
        assertTrue(chunkedMillis * 5 <= oneByOneMillis,
                "one by one " + oneByOneMillis + " ms, chunked " + chunkedMillis + " ms");
    }
}
