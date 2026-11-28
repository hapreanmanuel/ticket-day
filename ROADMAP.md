# Roadmap

The scenarios still to build, in the order they're meant to be built. Each is named after its
lesson and gets its number when it's built. Built scenarios are listed in the README.

Order follows what each scenario needs: the schema and test harness grow from one scenario to the
next, and some lessons rest on earlier ones.

## Locking and isolation

Needs wallets in the schema and a harness that runs two transactions side by side.

1. **isolation-levels:** a draw's settlement and live sales disagree about the same wallets and
   tickets. Dirty, non-repeatable and phantom reads, each produced under one isolation level and
   prevented under another; InnoDB's read views at REPEATABLE READ and READ COMMITTED; locking reads
   (`FOR UPDATE`, `FOR SHARE`) reading the latest rows; the trap of checking with a snapshot read and
   then writing to current rows.
2. **gap-locks-and-deadlocks:** "reserve the number if it's free" deadlocks under load. Gap and
   next-key locks under REPEATABLE READ, reading a deadlock report.
3. **locks-on-scanned-rows:** checkout waits while a cleanup runs. InnoDB locks every index record
   it scans, so a missing index turns a small update into a table lock.
4. **hot-rows:** draw-day purchases queue up behind one counter. A single hot row serialises every
   transaction; split or aggregate it. Needs a harness for concurrent threads.

## Indexes and the optimizer

Reuses the million generated tickets from composite-and-covering-indexes.

5. **keyset-pagination:** page 5000 of the backoffice ticket list times out. `OFFSET` reads and
   discards every skipped row; keyset pagination seeks to the position.
6. **optimizer-ignores-the-index:** a finance query ignores its index. Functions on columns,
   implicit conversions, collations, and the optimizer's estimates.

## Transactions in the application

7. **long-transactions-and-undo:** everything slows down while the monthly report runs. A long
   transaction holds its read view, undo can't be purged, and every read walks longer version
   chains.
8. **chunked-updates:** settlement stalls checkout and the replicas lag. One giant `UPDATE` holds
   locks and undo for minutes; chunk it by key range.
9. **connection-pool-exhaustion:** checkout fails with pool timeouts when the payment provider is
   slow. `@Transactional` around a remote call, HikariCP sizing and timeouts.
10. **outbox-and-idempotent-consumers:** a bought ticket never reaches the lottery operator, or
    reaches it twice. Dual writes, the outbox drained with `SKIP LOCKED`, idempotent consumers,
    Google Pub/Sub through its emulator and the real client library.
11. **scheduled-jobs-on-every-instance:** SEPA payouts go out twice. `@Scheduled` runs on every
    instance; a database lease picks one, and a unique key is the last guard.
12. **jpa-n-plus-1-and-batching:** the backoffice list sends 500 queries, and batch inserts don't
    batch. N+1 with Hibernate, and `IDENTITY` ids switching off insert batching on MySQL.

## Operating a growing database

13. **online-ddl-and-metadata-locks:** adding a column froze checkout. `INSTANT`, `INPLACE` and
    `COPY`, and the metadata lock queue behind one long transaction.
14. **replica-lag:** a player pays and sees the old balance. Asynchronous replicas and
    read-your-writes. Needs a replica container.
15. **ordered-vs-random-keys:** inserts slow down as the table grows. Random UUIDs against ordered
    keys in a clustered index: page splits and buffer pool misses.
16. **partitioning:** deleting last year's tickets takes all night. Partition pruning and dropping
    partitions. Needs more data than the in-memory test container holds.

## Diagnosis

17. **diagnosis:** checkout p95 doubled on draw day. Only the symptom and the tools, no topic and no
    steps: two causes from earlier scenarios hide in one flow.
