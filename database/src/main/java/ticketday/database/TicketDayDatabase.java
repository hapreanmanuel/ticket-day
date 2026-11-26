package ticketday.database;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.mysql.MySQLContainer;

import java.util.Map;

/**
 * One MySQL container for every test class in a module, started on first use and stopped when the
 * JVM exits. CPU and memory are fixed, and the data lives in memory, so measurements compare
 * across runs and machines.
 */
public final class TicketDayDatabase {

    private static final long TWO_CPUS = 2_000_000_000L;
    private static final long TWO_GIGABYTES = 2L * 1024 * 1024 * 1024;

    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            // the server status counters the scenarios read are server-wide; root sees all of them
            .withUsername("root")
            // Testcontainers' default MySQL config switches it off to start faster; the scenarios read it
            .withCommand("--performance-schema=ON")
            // data in memory: the host's disk no longer decides the numbers; the server still calls
            // fsync as it would on disk, and counts each call
            .withTmpFs(Map.of("/var/lib/mysql", "rw"))
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withNanoCPUs(TWO_CPUS)
                    .withMemory(TWO_GIGABYTES));

    static {
        MYSQL.start();
    }

    private TicketDayDatabase() {
    }

    /** Points Spring's data source at the container; urlParameters go after the '?', or "" for none. */
    public static void register(DynamicPropertyRegistry registry, String urlParameters) {
        final String url = urlParameters.isEmpty()
                ? MYSQL.getJdbcUrl()
                : MYSQL.getJdbcUrl() + (MYSQL.getJdbcUrl().contains("?") ? "&" : "?") + urlParameters;
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }
}
