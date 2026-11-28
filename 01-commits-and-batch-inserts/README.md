# Commits and batch inserts

**A retail partner's nightly ticket file takes an hour to import.**

## Scope

- **Topics:** autocommit, the redo log and the flush on commit, JDBC batching, the driver's
  statement rewriting, transaction size, imports that can be re-run
- **Tools:** MySQL (Testcontainers), Spring Boot, `JdbcTemplate`, `TransactionTemplate`,
  JUnit 5, server status counters
- **Not covered:** `LOAD DATA INFILE`, parallel imports, JPA

## The problem

The broker sells lottery tickets in its own app, and also through retail partners: kiosks and
shops that sell the broker's tickets over the counter. Every night, each partner sends a file of
the tickets its kiosks sold for the coming draw, and the broker imports it before submitting all
tickets to the lottery operator. The import inserts one ticket at a time. It was fine at a few thousand tickets a night.
At a million, it takes over an hour, and on draw day it would miss the submission cutoff. When an
import fails halfway, nobody knows what to re-run, and running the whole file again fails on
the tickets already stored.

## What you write

`PartnerTicketImportService` gets a `JdbcTemplate` and a `TransactionTemplate`. Each method's stub
throws until you write it. The schema is given (`database/src/main/resources/db/migration`),
and the tests are given: one test class per step.

## How the tests measure

MySQL counts what it does. It keeps hundreds of **status variables**: counters built into the
MySQL server itself (not into this project), starting at zero when the server starts and only
ever growing. `SHOW GLOBAL STATUS` lists them.
Monitoring in production reads the same counters and graphs them as rates (inserts per second,
log flushes per second), so the numbers in these tests are the ones you'd look at on a real
server.

The tests use three of them. `ServerStatus`, a small helper in the `database` module, reads one
counter; a test reads it before and after the import, and the difference is what the import did.

- `Com_insert`: how many `INSERT` statements the server executed. There's one `Com_` counter per
  statement type (`Com_select`, `Com_update`, `Com_commit`, ...).
- `Binlog_cache_use`: how many transactions used the binary log cache. While a transaction runs,
  MySQL collects its changes for the binary log (the log replication reads, separate from
  InnoDB's redo log) in a per-connection cache, and writes them to the binary log when it
  commits. Every transaction that changes data uses the cache once, so the counter counts those
  transactions. Reads don't use it.
- `Innodb_os_log_fsyncs`: how many times InnoDB forced its redo log to disk with `fsync`. With
  the default `innodb_flush_log_at_trx_commit=1`, every commit waits until its changes are
  flushed. That wait is what makes a committed transaction survive a crash.

The counters are server-wide: they count every connection's work, not just the test's. That's
why the container belongs to these tests alone, and why the tests run one at a time.

The container keeps its data in memory (tmpfs). The server still calls `fsync` and counts each
call, but here a call costs almost nothing. On a real disk, the flush is the main cost of a
commit. Measured once on a desktop hard disk under Docker, 300 single-row commits took 73
seconds. MySQL also writes a binary log (for replication) and flushes it on every commit;
`Innodb_os_log_fsyncs` counts only the redo log.

## Steps

### 1. One by one

*Lesson:* in autocommit mode every `INSERT` is its own transaction, and every commit waits for
the redo log to reach the disk.

*Predict:* for 2,000 tickets, how many `INSERT`s, how many transactions, and at least how many
redo log flushes?

*Look at:* `Step1OneByOneTest`, and `JdbcTemplate.update` for the insert.

### 2. One transaction

*Lesson:* the wait belongs to the commit, not to the insert, so one transaction for the whole
file waits for the disk once. The price is all or nothing.

*Predict:* the `INSERT` count and the transaction count for 2,000 tickets. With a broken ticket
at position 1,234, how many tickets are left in the table?

*Look at:* `TransactionTemplate.executeWithoutResult`. The test also logs the redo log flushes,
without asserting them. Compare the number with step 1: it is lower, but far from one. Since
MySQL 8.0, a dedicated log flusher thread flushes whatever has been written, in the
background. One transaction doesn't stop the flushes; it stops the inserts from waiting for them.

### 3. JDBC batches

*Lesson:* a JDBC batch is a client-side API. By default, MySQL's driver still sends the
statements to the server one by one.

*Predict:* the `INSERT` count for 2,000 tickets sent in batches of 500.

*Look at:* `JdbcTemplate.batchUpdate(sql, list, batchSize, setter)`.

### 4. Rewritten batches

*Lesson:* with `rewriteBatchedStatements=true`, the driver rewrites each batch into one
multi-row `INSERT`: one statement and one round trip per batch.

*Predict:* the `INSERT` count, with the same code as step 3.

*Look at:* the connection URL in `Step4RewrittenBatchesTest`. There's nothing to write.

### 5. Chunks that can be re-run

*Lesson:* committing in chunks limits what a failure loses, and the rows already committed must
not break the re-run.

*Predict:* after a failure at ticket 1,234 with chunks of 500, how many tickets are stored? What
does a plain `INSERT` do when the fixed file is imported again?

*Look at:* the unique key `uk_ticket_channel_ref` in the migration, and MySQL's forms of
`INSERT` for rows that already exist. `INSERT IGNORE` looks like the shortest answer: try it, and
find out which test fails, and why.

### 6. Throughput

*Lesson:* measure before and after.

*Predict:* how much faster are chunks of 1,000 than one by one, for 10,000 tickets, with the
data in memory? Would the gap grow or shrink on a real disk?

*Look at:* the times `Step6ThroughputTest` logs. Try other chunk sizes.

## Investigation path

A bulk job that is slow, or slower than its row count suggests:

- **Statements per row:** compare `Com_insert` (or `Questions`) with the rows written. One
  statement per row means one round trip per row.
- **Commits per row:** compare `Innodb_os_log_fsyncs` with the rows written. A flush per row
  means autocommit, or a commit inside the loop.
- **The connection URL:** batching on the client does nothing without `rewriteBatchedStatements`.
- **Statement digests:** `performance_schema.events_statements_summary_by_digest` groups
  statements by their shape. One `INSERT` executed a million times tops the list.
- **Transaction size:** a single huge transaction holds its locks and undo for its whole length,
  and a replica applies it as one block.

Related scenarios: ordered-vs-random-keys (the order in which rows enter the clustered index),
outbox-and-idempotent-consumers (the unique key as idempotency), chunked-updates (chunking a giant
update), jpa-n-plus-1-and-batching (Hibernate batching and `IDENTITY` ids), replica-lag.

## Findings

`./mvnw test -pl 01-commits-and-batch-inserts -am` logs each step's measurements.

| Step | INSERT statements | Transactions | Redo log flushes | Time    |
|---|-------------------|--------------|------------------|---------|
| 1, one by one (2,000 tickets) | 2000              | 2000         | 2240             | 1309 ms |
| 2, one transaction | 2000              | 1            | 1033             | 1049 ms |
| 3, JDBC batches of 500 | 2000              | 1            | 914              | 892 ms  |
| 4, rewritten batches of 500 | 4                 | 1            | 64               | 225 ms  |
| 5, re-import after a failure | 4                 | 2            | 41               | 207 ms  |
| 6, one by one (10,000 tickets) | 10000             | 10000        | 10892            | 5937 ms |
| 6, chunks of 1,000 | 10                | 10           | 343              | 490 ms  |

### What surprised me

<!-- Fill in: for example the flushes in step 2, step 3 changing nothing on the server,
     INSERT IGNORE storing the broken ticket, the transaction count in step 5. -->

### Takeaway

<!-- Fill in: what you'd tell a teammate who hits this, in a few sentences. -->

<!-- The data lives in memory (tmpfs) here, so commits cost almost nothing; say what would
     change on a real disk. -->

