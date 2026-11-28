# The cost of a commit

Background for the partner import: what a commit costs, why engines pay it differently, and the
designs behind those differences.

## Why a commit is expensive

A database promises that a committed transaction survives a crash. Memory doesn't survive a
crash, and writing every changed data page to disk at commit would be far too slow: the pages
are scattered, and a single row change dirties a whole 16 KB page. Every serious engine solves
this the same way, with a **write-ahead log**. At commit, the engine appends a compact record of
the change to a sequential log file and forces that file to disk with `fsync`. The data pages
stay in memory and reach disk later, in the background. After a crash, the engine replays the
log.

So the price of durability is one forced, sequential log write per commit, and the commit waits
for it. On a spinning disk that's milliseconds (about 240 ms per commit was measured on one
desktop hard disk under Docker, an extreme case); on a good SSD, tens to hundreds of microseconds; across a network to replicated storage,
as in the cloud, somewhere in between. Every commit pays it, which is why "commits per second"
and not "rows per second" is often the real limit of a write-heavy system.

Two ways out exist, and every engine uses both:

- **Group commit.** Many transactions committing at the same moment share one `fsync`. Under
  concurrency the cost per commit falls; a single thread committing in a loop gets no help.
- **Fewer commits.** Put more work in each transaction. This is the lever the application holds,
  and the one the partner import is about.

## The same idea in each engine

Every engine has a write-ahead log, under its own name, and every engine makes a commit wait for
it. They differ in what the log is called, how the wait shows up in their monitoring, and how
you can skip the wait.

| | MySQL (InnoDB) | PostgreSQL | Oracle | SQL Server |
|---|---|---|---|---|
| The log | redo log, plus the server's binary log | WAL (one log for recovery and replication) | redo log | transaction log |
| Who writes it | InnoDB's dedicated log writer and log flusher threads | the WAL writer and the committing backend | LGWR, a background process | the log writer |
| A slow commit shows up as | redo log fsync waits in `performance_schema` | the `WALSync` wait event | the "log file sync" wait event | the `WRITELOG` wait type |
| Skipping the wait | a server setting: `innodb_flush_log_at_trx_commit` | a setting, per session or transaction: `synchronous_commit` | part of the statement: `COMMIT WRITE BATCH NOWAIT` | per database, then per commit: delayed durability |
| Driver batching | `rewriteBatchedStatements=true` | `reWriteBatchedInserts=true` | array binding, native | `useBulkCopyForBatchInsert` |
| Bulk load | `LOAD DATA INFILE` | `COPY` | SQL*Loader, direct path | `BULK INSERT`, bcp |

The terms:

- **WAL** (write-ahead log): the general name of the technique, and PostgreSQL's name for its log.
- **Redo log:** the name InnoDB and Oracle use. It records how to redo each change after a crash.
- **LGWR** (Log Writer): Oracle's background process that writes the redo log from memory to the
  log files. A committing session waits for LGWR, and Oracle reports that wait as "log file
  sync".
- **Wait event** (SQL Server: wait type): what a session is waiting for, as the engine's
  monitoring reports it. Adding up the waits shows where the time goes.
- **AWR** (Automatic Workload Repository): Oracle's built-in performance report. An application
  that commits row by row shows up in it with "log file sync" as the top wait event: the same
  symptom as step 1, seen through Oracle's monitoring.

**Skipping the wait.** Each engine can let a commit return before its log record is on disk. The
row above shows where that choice is made, and the difference matters:

- **MySQL:** one setting for the whole server. `1` (the default) flushes at every commit. `2`
  hands the log to the operating system at commit and flushes it about once a second, so a crash
  of MySQL alone loses nothing, but a power cut can lose the last second. `0` writes and flushes
  about once a second.
- **PostgreSQL:** can be set per session or per transaction (`SET LOCAL synchronous_commit =
  off`), so only the transactions that can afford it skip the wait.
- **Oracle:** chosen in the `COMMIT` statement itself, or as a default through the `COMMIT_WAIT`
  and `COMMIT_LOGGING` parameters.
- **SQL Server:** "delayed durability" is first allowed for the database (`ALTER DATABASE ... SET
  DELAYED_DURABILITY = ALLOWED`, or `FORCED` for every transaction), then requested per commit
  (`COMMIT WITH (DELAYED_DURABILITY = ON)`).

None of these corrupt anything. They risk losing the last commits, up to about a second's worth,
in a crash. That's acceptable for a replica that can be rebuilt, or for analytics; it's not
acceptable for a wallet balance or a sold lottery ticket.

## What's different in MySQL

**Two logs, not one.** MySQL is split into a server layer (parsing, optimising, replication) and
pluggable storage engines (InnoDB being the one that matters). Replication lives in the server
layer and uses its own log, the **binary log**. InnoDB's redo log is for crash recovery. A commit
must land in both, consistently, so MySQL runs an internal two-phase commit between them: prepare
in InnoDB, write the binlog, commit in InnoDB. With both `innodb_flush_log_at_trx_commit=1` and
`sync_binlog=1` (both defaults, and the binary log is on by default since 8.0), a commit forces
two logs to disk.

PostgreSQL, Oracle and SQL Server have one log that serves both recovery and replication. MySQL's
split is the price of its pluggable-engine design, and it has a history: for years, turning on the
binary log broke group commit, so enabling replication serialised every commit (MySQL bug
#13669, "Group commit is broken in 5.0", filed in 2005). Binary log group commit arrived in MySQL
5.6.

**The driver doesn't batch by default.** In JDBC, `addBatch` and `executeBatch` look like one call.
MySQL's Connector/J, by default, still sends each statement separately: one round trip and one
statement per row. With `rewriteBatchedStatements=true` it rewrites the batch into a multi-row
`INSERT ... VALUES (...), (...), ...`. PostgreSQL's driver has the same opt-in
(`reWriteBatchedInserts`). Oracle's driver sends a batch as one array natively. This one flag is a
classic finding in Java services on MySQL, and it hides at the next layer too: Hibernate's
`hibernate.jdbc.batch_size` produces JDBC batches, which the driver then sends row by row unless
the flag is set.

**The redo log has its own threads.** Since MySQL 8.0, dedicated threads write and flush the
redo log continuously, and committing threads wait for them rather than doing the I/O themselves.
That's why step 2 still shows hundreds of flushes for a single transaction: the flushes go on in
the background, and only a commit has to wait for one.

## Design tradeoffs between engines

Durability is solved alike everywhere. Where engines really differ is in how they store rows and
versions, and those choices show up in every later scenario.

**Where the row lives.** InnoDB stores every table as a B-tree ordered by the primary key: the
leaf pages hold the rows themselves (a clustered index, like Oracle's index-organized tables).
Secondary indexes store the primary key, not a physical address. PostgreSQL, Oracle by default,
and SQL Server tables without a clustered index keep rows in a heap, with indexes pointing at a
physical location.

- InnoDB: primary key lookups and range scans are cheap. A secondary index lookup costs a second
  B-tree descent. The primary key's order decides where every insert lands (scenario ordered-vs-random-keys).
- Heap: inserts go wherever there's room, and every index points straight at the row. Moving a
  row means updating every index that points at it.

**How versions are kept (MVCC).** Readers shouldn't block writers, so engines keep old versions of
rows.

- InnoDB and Oracle update the row **in place** and copy the old version to an **undo log**. A
  reader that needs the old version rebuilds it from undo. Long transactions keep undo alive, and
  everyone pays for the longer version chains (scenario long-transactions-and-undo). Oracle's "snapshot too old"
  (ORA-01555) is the same mechanism hitting its limit.
- PostgreSQL writes a **new copy** of the row on every update and leaves the old one in the table
  until `VACUUM` removes it. There's no undo to rebuild from, but the table bloats, and unless the
  update qualifies as a HOT update, every index gets a new entry too.
- SQL Server locks by default; with read committed snapshot isolation it keeps versions in
  `tempdb`.

**Uber's 2016 switch** is the best-known public story about these tradeoffs. Uber's engineering
blog explained moving from PostgreSQL to MySQL, citing write amplification (an update touching
every index, because indexes point at physical row versions) and replication that shipped those
physical changes to replicas. MySQL's secondary indexes point at the primary key, so an update
that doesn't change an indexed column leaves them alone; its row-based binlog ships logical
changes. PostgreSQL contributors answered that parts of the critique were dated or addressed by
HOT updates and tuning. It's a good case to know in both directions: neither engine is "better".
Each layout makes some workloads cheap and others expensive.

**The log as the database.** Amazon Aurora (MySQL- and PostgreSQL-compatible) took the write-ahead
log to its conclusion: the database instance ships only redo records over the network, to a
storage layer that keeps six copies across three zones and builds the data pages itself. A commit
waits for four of the six copies to acknowledge. Google Cloud SQL is
closer to classic MySQL on replicated persistent disks, so the commit-cost lessons here apply
almost directly.

**Durability failing underneath.** In 2018, PostgreSQL developers found that on Linux, when an
`fsync` fails, the kernel can drop the dirty pages and clear the error, so a retried `fsync`
reports success for data that was never written ("fsyncgate"). PostgreSQL changed to crash on an
`fsync` failure and recover from its WAL instead of retrying. The lesson for any engine: the
durability promise is only as good as the layer beneath it.

## Key points

- Bulk writes are limited by commits and round trips, not by rows: fewer, larger transactions,
  multi-row statements, and the driver flag.
- Transaction size is a tradeoff: too small pays a flush per row, too large holds locks and undo
  for its whole length and replicates as one block. Chunks of a few hundred to a few thousand rows
  are the usual middle.
- A re-runnable import needs a natural key in a unique constraint. `INSERT IGNORE` hides more than
  duplicates.
- MySQL commits to two logs, and its default driver doesn't batch: both are MySQL-specific, and
  both come up in performance work on Java services.
