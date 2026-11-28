# Scaling a database past one primary

What teams do, in order, when one database stops being enough. Each step buys capacity with
complexity, so the usual advice is to climb only as far as the numbers force. The numbers below
are orders of magnitude: real limits depend on row size, transaction shape and hardware.

## The ladder

1. **Scale up:** a bigger machine, until RAM, write contention or operations run out.
2. **Read replicas:** copies that serve reads; lag and read-your-writes are the price.
3. **Partitioning:** big tables split into pieces on the same server, for size and retention,
   not CPU.
4. **Split by domain:** each domain (users, wallet, tickets) gets its own database; transactions
   across domains are lost.
5. **Sharding:** the domain that outgrows its database is split by a business key across several
   primaries; cross-shard work and resharding are the price.
6. **Distributed SQL:** the database shards and replicates itself; the price is write latency and
   a younger ecosystem.

The steps compound. After step 4, each domain climbs on its own: the users database may stay on
one primary with replicas, while tickets is sharded eight ways, each shard with its own primary
and replicas. Three domains, one of them in eight shards, each primary with two replicas, is
already 30 servers.

## 1. Scale up

The largest managed MySQL instances reach roughly 100+ vCPUs and hundreds of GB to a few TB of
RAM; providers publish their current limits. A well-tuned single primary handles thousands to
tens of thousands of small write transactions per second.

**When it stops being enough**, whichever comes first:

- The working set outgrows RAM: once the hot data doesn't fit in the buffer pool, reads go to
  disk.
- Writes hit a ceiling: commit flushes, hot rows, lock contention. More CPUs don't help one hot
  row.
- Operations get slow: at several TB, a restore takes hours and copying a table for a schema
  change takes days. This limit often arrives before the throughput limit.

**Working around it:**

- Keep the working set small: archive cold data, select only needed columns, use covering
  indexes.
- Remove write contention: batch writes (scenario commits-and-batch-inserts), split hot rows into several counters
  (scenario hot-rows).
- Keep operations fast: online schema change tools (gh-ost, `pt-online-schema-change`), physical
  backups instead of dumps, partitioning (step 3).

## 2. Read replicas

Most applications are 80–95% reads, so replicas take most of the load off the primary. Lag is
usually under a second, and can jump to minutes behind one large transaction (scenario chunked-updates).
Writes don't get cheaper: every replica replays every write.

**The costs:** stale reads, and read-your-writes: a user who just changed something must see the
change.

**Working around it:**

- Route reads that must be fresh to the primary: the user's own data, for a few seconds after
  they write (scenario replica-lag).
- Wait for the replica to catch up: with GTIDs (global transaction ids), the application reads
  the id of its last write and the replica waits for it (`WAIT_FOR_EXECUTED_GTID_SET`). Proxies
  such as ProxySQL can do this per query.
- Reduce lag at the source: small transactions, and parallel replication on the replica
  (`replica_parallel_workers`).

## 3. Partitioning

One server, but a big table split into pieces, usually by date. Queries on recent data touch only
recent partitions, and removing a month of old data is dropping a partition in seconds instead of
a `DELETE` running for hours. Worth it from hundreds of millions of rows, or hundreds of GB, in
one table (scenario partitioning).

**The costs:** the partition key must be part of every unique key, the primary key included; a
query that doesn't filter by the partition key reads every partition.

**Working around it:** choose the key that matches the main access path and the retention rule
(the draw date for tickets), include it in the primary key, and filter by it in every frequent or latency-critical query.

## 4. Split by domain

Each domain gets its own database, often its own service. Often this alone is enough, and later
steps apply only to the domain that outgrows its share.

**The costs:** no joins and no transactions across domains. "Debit the wallet and create the
ticket" in one transaction becomes two writes in two databases.

**Working around it:**

- Transactions: the outbox pattern with idempotent consumers (scenario outbox-and-idempotent-consumers), and sagas: a sequence
  of local transactions, each with a compensating step if a later one fails (refund the wallet if
  the ticket can't be created).
- Joins: compose in the application through APIs, or keep a read model: a copy of the data
  another domain needs, kept up to date from events or change data capture (CDC: streaming
  changes from the binary log, with tools such as Debezium).
- Reporting: move it to a separate store fed by CDC, such as a data warehouse.

## 5. Sharding

The same tables split across several primaries by a business key (`customer_id`, `user_id`), each
shard holding non-overlapping data. The routing lives in the application, or in middleware such as
Vitess (MySQL) or Citus (PostgreSQL).

**The costs:** queries and transactions across shards, resharding when a shard fills up, hot
shards when one key is much bigger than the rest, and ids that must be unique across shards.

**Working around it:**

- Cross-shard work: pick the key so that whatever is read together lives together (all of a
  user's tickets and wallet on the user's shard). Keep scatter-gather queries rare, and send
  reporting to a warehouse.
- Resharding: create many logical shards up front (say 1,024) mapped onto a few servers, and move
  logical shards instead of splitting data. Vitess's keyspace ranges and Shopify's pods work this
  way.
- Hot shards: move a big tenant to a shard of its own.
- Ids: generate them without a central counter, for example time-ordered UUIDs (UUIDv7) or
  Snowflake-style ids (time, machine and sequence bits), instead of `AUTO_INCREMENT`.

## 6. Distributed SQL

One logical database spread over many nodes. Data is split into ranges automatically; each range
is copied to three or more nodes, which agree on every write through a consensus protocol (Raft);
any node accepts any query; transactions across ranges are coordinated by the database; ranges
split and move on their own. Google Spanner (2012) started it; CockroachDB and YugabyteDB speak
PostgreSQL's protocol, TiDB speaks MySQL's. Spanner is cloud-only; the others also run on your own
servers.

**The costs:** every write waits for a consensus round trip (milliseconds within a region, far
more across regions); SQL compatibility has gaps; the ecosystem and the pool of experts are
smaller; it usually costs more.

**Working around it:**

- Latency: keep data close to its users (geo-partitioning: a range's leader lives in the user's
  region), allow slightly stale reads from a nearby copy (follower reads), keep transactions small
  and within one range where possible.
- Hot ranges: avoid sequential keys, which send every insert to the same range; use random or
  hash-distributed keys.
