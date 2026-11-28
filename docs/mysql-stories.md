# MySQL stories

Companies that run MySQL at scale, the incidents and controversies around it, and what each one
teaches. Every story links its primary source.

## Meta: replacing the storage engine under a running fleet

Facebook's user database (UDB) ran on InnoDB with compression. The data was mostly social graph
edges: huge, write-heavy, and stored on flash, where space costs money. In 2016 Facebook released
**MyRocks**, a MySQL storage engine built on RocksDB (a log-structured merge tree, LSM) instead of
InnoDB's B-tree. Early tests showed half the space of compressed InnoDB, without much more CPU or
I/O.

The migration finished in August 2017. UDB's storage use halved, and the number of database
servers fell to less than half. The VLDB paper later reported a 62.3% smaller instance size. Two
details make it a good story:

- **Why it saved space:** InnoDB compresses into fixed-size pages, so a page that compresses to
  5 KB still takes 8 KB. RocksDB writes variable-size blocks.
- **How they migrated:** InnoDB and MyRocks instances could replicate to each other, so Facebook
  added MyRocks replicas, verified the data against InnoDB, and promoted them, without adding
  physical servers.

**Lesson:** MySQL's pluggable storage engine layer, the same design that costs it two logs per
commit, is what made this possible. The tradeoff behind an LSM tree is cheap writes and
compact storage, paid for with read and compaction costs.

Sources: [MyRocks announcement (2016)](https://engineering.fb.com/2016/08/31/core-infra/myrocks-a-space-and-write-optimized-mysql-database/),
[Migrating UDB from InnoDB to MyRocks (2017)](https://engineering.fb.com/2017/09/25/core-data/migrating-a-database-from-innodb-to-myrocks/),
[VLDB paper](https://www.vldb.org/pvldb/vol13/p3217-matsunobu.pdf)

## YouTube: Vitess, and why Slack took three years to adopt it

By 2010, YouTube's MySQL couldn't keep up. A proxy to pool connections and fend off "toxic"
queries became **Vitess**: a layer that sits between the application and many MySQL shards, routes
each query to the right shard, and hides resharding from the application. It went open source, and
later became a CNCF graduated project. PlanetScale, a company founded by its creators, sells it as
a service.

Slack in 2016 ran thousands of sharded MySQL hosts at hundreds of thousands of queries per second,
with sharding by workspace built into the application. Large customers outgrew a single shard. Slack
moved to Vitess, and it took about three years to move 99% of its query load.

**Lesson:** sharding is not a database feature you switch on. It's a routing layer, a choice of
shard key, cross-shard queries you can no longer write, and a migration measured in years.
Shopify (below) reached the same point from a different direction.

Sources: [CNCF: how Slack leverages Vitess (2019)](https://www.cncf.io/blog/2019/11/25/how-slack-leverages-vitess-to-keep-up-with-its-ever-growing-storage-needs/),
[Simon Willison on Slack's Vitess migration](https://simonwillison.net/2020/Dec/1/scaling-datastores-slack-vitess/),
[TechCrunch on PlanetScale (2018)](https://techcrunch.com/2018/12/13/planetscale/)

## GitHub: gh-ost, and the 43 seconds that cost 24 hours

**gh-ost (2016).** Changing a large MySQL table used to mean copying it. Tools like Percona's
`pt-online-schema-change` copy rows into a new "ghost" table while triggers mirror every write
onto it, inside the same transaction. At GitHub's write volume, those triggers added load to the
primary and caused outages, so migrations waited for quiet hours. GitHub built **gh-ost**, which
uses no triggers: it reads the binary log, the same stream replicas use, and applies changes to
the ghost table asynchronously. It can be paused, throttled on replica lag, and tested on a
replica first.

**October 21, 2018.** During routine maintenance on network equipment, GitHub's US East Coast hub
lost its link to the main East Coast data centre for 43 seconds. Orchestrator, the tool that
manages GitHub's MySQL topology and failover, did what it was designed to do: it saw the primaries
as unreachable and promoted replicas in the West Coast data centre. When the link came back, both
coasts held writes the other didn't have. Failing back would have lost data, so GitHub chose data
integrity over availability and restored from backups and replayed. Service was degraded for 24
hours and 11 minutes. No user data was lost, but a few seconds of writes needed manual
reconciliation. One fix: Orchestrator may no longer promote primaries across regions.

**Lesson:** automatic failover is a consistency decision. Promoting a replica during a network
partition can create two primaries (split brain), and a short glitch becomes a long outage. Cross-
region latency also hurt the application once its primaries were on the other coast.

Sources: [gh-ost announcement (2016)](https://github.blog/engineering/infrastructure/gh-ost-github-s-online-migration-tool-for-mysql/),
[why triggerless](https://github.com/github/gh-ost/blob/master/doc/why-triggerless.md),
[October 21 post-incident analysis](https://github.blog/2018-10-30-oct21-post-incident-analysis/)

## Shopify: pods, and moving shops without downtime

By 2015 Shopify could no longer buy a bigger database server. It split into **pods**: each pod is
a set of shops on its own fully isolated MySQL (and other datastores), so one pod failing doesn't
take down the others. That creates a new problem: a pod gets crowded, or one big merchant makes a
shard hot, and shops have to move between pods while they keep selling.

Shopify built **Ghostferry**, later open-sourced: it copies a shop's rows in batches and tails the
binary log for changes to that shop, then cuts over once the backlog of changes is small. It uses
`SELECT ... FOR UPDATE` while copying, so a row can't change mid-copy. Later, the Shop app's
backend moved to Vitess.

**Lesson:** the binary log is MySQL's universal integration point. gh-ost, Ghostferry, Vitess's
resharding, and change data capture tools such as Debezium all read it.

Sources: [A pods architecture to allow Shopify to scale](https://shopify.engineering/a-pods-architecture-to-allow-shopify-to-scale),
[Shard balancing at terabyte scale](https://shopify.engineering/mysql-database-shard-balancing-terabyte-scale),
[Scaling the Shop app with Vitess](https://shopify.engineering/horizontally-scaling-the-rails-backend-of-shop-app-with-vitess)

## Booking.com: twenty years of read replicas

Booking.com has run MySQL for over twenty years, on a fleet of thousands of servers. Most of it
reads from replicas. Two pieces of their work are well known:

- **Binlog servers:** instead of chains of intermediate primaries to feed remote sites, lightweight
  servers that only relay the binary log. Promoting a new primary then doesn't require
  reconfiguring every replica.
- **Replication lag:** their talks cover avoiding lag and stale reads without sending reads back to
  the primary, "because this does not scale". They also benchmarked parallel replication on real
  workloads.

**Lesson:** read replicas are cheap capacity and expensive correctness. Every read on a replica
needs an answer to "what if it's a second behind?" (scenario replica-lag).

Sources: [20 years of operating and scaling MySQL at Booking.com](https://downloads.mysql.com/events/mysql-global-forum/20_Years_of_Operating_and_Scaling_MySQL_at_Booking.com.pdf),
[MySQL slave scaling](https://medium.com/booking-com-infrastructure/mysql-slave-scaling-and-more-a09d88713a20),
[How Booking.com avoids and deals with replication lag](https://es.slideshare.net/JeanFranoisGagn/how-bookingcom-avoids-and-deals-with-replication-lag)

## Uber: from PostgreSQL to MySQL, and the replies

In July 2016 Uber explained why it moved from PostgreSQL to **Schemaless**, its own sharding layer
on top of MySQL. The main complaint was write amplification: in PostgreSQL, an update writes a new
row version at a new location, and every index pointing at the old location needs a new entry.
Replicas received those physical changes too. Uber also mentioned problems with replication,
upgrades and connection handling, mostly on PostgreSQL 9.2.

The replies matter as much as the post. Markus Winand, Robert Haas and Simon Riggs argued that some
points were dated or solvable. Winand noted that HOT updates (which avoid touching indexes) didn't
help Uber, because its frequent updates changed indexed columns. LWN concluded that some problems
were real, that the post was not a general verdict on PostgreSQL, and that other factors, such as
a new CTO who favoured MySQL, may have played a part.

**Lesson:** workload decides. A table with many secondary indexes and frequent updates to indexed
columns suits InnoDB's design (secondary indexes point at the primary key) better than
PostgreSQL's (indexes point at row versions). And a migration story always has more than one cause.

Sources: [Uber: Postgres to MySQL migration](https://www.uber.com/blog/postgres-to-mysql-migration/),
[Markus Winand: on Uber's choice of databases](https://use-the-index-luke.com/blog/2016-07-29/on-ubers-choice-of-databases),
[LWN coverage](https://lwn.net/Articles/696085), [InfoQ summary](https://www.infoq.com/news/2016/08/Uber-Engineering-Postgres-MySQL)

## Controversy: Oracle, and the MariaDB fork

Sun bought MySQL AB in 2008. In 2009 Oracle began buying Sun, and completed the purchase in January
2010, so the most popular open-source database came to belong to the largest vendor of a commercial
one. Monty Widenius, MySQL's co-creator, forked it as **MariaDB** (named after his younger daughter,
as MySQL was after his elder daughter, My) and campaigned publicly to "save MySQL".

The community followed in 2013. Fedora 19 made MariaDB its default MySQL implementation, RHEL 7
followed, and Wikipedia moved its main databases from a Facebook-patched MySQL 5.1 to MariaDB 5.5.
Wikimedia said the main reason wasn't performance but backing a community-governed project.

Since then, the two have drifted apart: different replication internals, optimisers and features.
They are no longer drop-in replacements, and cloud providers offer them as separate products.

**Lesson:** a database is also a governance decision. Who controls the roadmap and the licence
matters over a system's twenty-year lifetime.

Sources: [Michael Widenius](https://en.wikipedia.org/wiki/Michael_Widenius),
[Fedora: replace MySQL with MariaDB](https://fedoraproject.org/wiki/Features/ReplaceMySQLwithMariaDB),
[The Register: Red Hat ditches MySQL in RHEL 7](https://www.theregister.co.uk/2013/06/15/red_hat_to_ditch_mysql_for_mariadb_in_rhel_7/),
[Wikimedia engineering report, May 2013](https://www.mediawiki.org/wiki/Wikimedia_engineering_report/2013/May)

## Controversy: utf8 that isn't UTF-8

UTF-8 uses up to 4 bytes per character. MySQL's `utf8` stored at most 3, an optimisation that
covered the Basic Multilingual Plane, enough for most languages at the time. Emoji live outside
that plane. Applications that trusted the name broke with an error, or silently truncated text, the
moment users typed emoji. MySQL 5.5 (2010) added `utf8mb4`, real UTF-8, and 8.0 made it the
default. `utf8` is now an alias for the deprecated `utf8mb3`.

**Lesson:** check what a name actually does. A schema created before MySQL 8.0 may still carry
`utf8mb3` columns, and converting them on a large table is itself an online schema change.

Sources: [MySQL manual: utf8mb3](https://dev.mysql.com/doc/refman/8.4/en/charset-unicode-utf8mb3.html),
[MySQL blog: when to use utf8mb3 over utf8mb4](https://dev.mysql.com/blog-archive/mysql-8-0-when-to-use-utf8mb3-over-utf8mb4/)

## Current: MySQL 8.0's end of life

MySQL 8.0 reached community end of life in April 2026. Its successor is **8.4 LTS**, supported
until 2032. Every cloud provider now runs its own timeline: Azure ended standard support in May
2026, AWS RDS in July 2026, DigitalOcean schedules forced upgrades from October 2026, and Google
Cloud SQL offers paid extended support. Check Cloud SQL's current dates in its own documentation.
Many teams are upgrading right now, under deadline. The usual pitfalls: removed features and
changed defaults (8.4 disables `mysql_native_password` by default), and query plans that change
with a new optimiser.

**Lesson:** a database upgrade is a project with its own tests: replay production queries, compare
plans, upgrade a replica first, keep a way back.

Sources: [Cloud SQL database versions](https://docs.cloud.google.com/sql/docs/mysql/db-versions),
[AWS: upgrade strategies for RDS MySQL 8.0 to 8.4](https://aws.amazon.com/blogs/database/upgrade-strategies-for-amazon-rds-for-mysql-8-0-to-8-4/),
[DigitalOcean: MySQL 8.0 end of life](https://docs.digitalocean.com/release-notes/upcoming/mysql-8-eol/)
