/**
 * Tooling for the scenario, not part of the app: code the tests use to diagnose the "My tickets"
 * queries and to try indexes on them. The app's own code is the parent package.
 *
 * <p>In a real system this work lives elsewhere: statement digests are read by monitoring
 * ({@code mysqld_exporter}, Cloud SQL Query Insights, the {@code sys} schema's views), and indexes
 * are created by schema migrations.
 */
package ticketday.mytickets.tooling;
