# Active Objects driver (Jira and Confluence plugins)

`graphiti-activeobjects` stores the graph in [Atlassian Active Objects](https://developer.atlassian.com/server/framework/atlassian-sdk/active-objects/)
(AO), so graphiti-java can run inside a Jira or Confluence plugin (Server / Data Center) with no database of its own:
the tables live in the host's database (PostgreSQL, MySQL, Oracle, SQL Server, H2...), AO creates and migrates them,
and they are part of the host's backups.

```java
GraphDriver driver = new ActiveObjectsGraphDriver(activeObjects);
```

Search runs in process on a cached snapshot of the graph, because AO has no vector or full-text search. That suits
graphs of a few thousand to tens of thousands of records per plugin instance; see [Search, scale and caching](#search-scale-and-caching).

## Choosing between Active Objects and PostgreSQL

| | Active Objects (`graphiti-activeobjects`) | PostgreSQL over JDBC (`graphiti-postgresql`) |
| --- | --- | --- |
| Database | the host's, whatever it is | a PostgreSQL with pgvector that you run and connect to |
| Setup for the admin | none: install the plugin | a database, credentials, network access, a `DataSource` |
| Schema | created and migrated by AO from the plugin descriptor | created by the driver |
| Vector and keyword search | in process, over a snapshot of the whole graph held in memory | in the database (pgvector, SQL full-text) |
| Scale | thousands to tens of thousands of records | millions |
| Data Center | each node caches its own snapshot; other nodes' writes show up in search after the cache's maximum age | every node sees every write at once |
| Backups, export | part of the host's database and its AO backup | yours to arrange |

Choose Active Objects when the plugin must work out of the box on any Jira or Confluence installation and the graph
per instance stays modest (a project's or a space's knowledge, an assistant's memory). Choose PostgreSQL when the
graph is large, search latency matters at scale, or the plugin can rely on an external database.

## Tables

AO prefixes each table with `AO_` and six hex digits derived from the plugin key (`AO_0A1B2C_GR_EPISODE` below). Names
are short so the prefixed names, sequences, triggers and indexes stay within Oracle's 30-character limit (the
Atlassian name converters reject longer names), and no column name is a reserved word or keyword in any database AO
supports (`NAME`, `SOURCE` and `ATTRIBUTES` are PostgreSQL keywords, hence `NODE_NAME`, `SOURCE_TYPE`, `ATTRS`).

| Entity interface | Table | Holds |
| --- | --- | --- |
| `AoEpisode` | `GR_EPISODE` | episodes |
| `AoEntity` | `GR_ENTITY` | entities |
| `AoFact` | `GR_FACT` | facts (entity edges) |
| `AoMention` | `GR_MENTION` | episode-to-entity links |
| `AoCommunity` | `GR_COMMUNITY` | communities |
| `AoMember` | `GR_MEMBER` | community memberships |
| `AoSaga` | `GR_SAGA` | sagas |
| `AoSagaEpisode` | `GR_SAGA_EP` | saga-to-episode links |
| `AoNextEpisode` | `GR_NEXT_EP` | the episode chain |

Every table has AO's integer `ID` primary key and `UUID`, `GROUP_ID` and `CREATED_AT`; node tables add `NODE_NAME`
and `LABELS`, edge tables `SOURCE_UUID` and `TARGET_UUID`. `UUID`, `GROUP_ID`, `SOURCE_UUID` and `TARGET_UUID` are
`VARCHAR(255)` with an index, and are the only columns the driver puts in a `WHERE` clause.

| Value | Stored as |
| --- | --- |
| Timestamps | `BIGINT` microseconds since the epoch, UTC (microsecond precision on every database) |
| Names, summaries, content, fact text | unlimited text (`@StringLength(UNLIMITED)`: `CLOB`, `TEXT`, `NVARCHAR(MAX)`...) |
| Labels, `entity_edges`, a fact's episodes | a JSON array in unlimited text |
| Attributes, episode metadata | a JSON object in unlimited text (`NULL` for no episode metadata) |
| Embeddings | `f32:` and the base64 of the float32 values, little-endian, in unlimited text (about 5.5 KB for 1024 dimensions) |
| Episode type | its storage name (`message`, `json`, `text`, `fact_triple`) |

Only portable AO queries are used: simple `WHERE` clauses on the indexed columns, with `IN` lists of at most 500
values (Oracle allows 1000 items, SQL Server 2100 parameters). Ordering, paging by id and exact string comparison are
done in Java, so results do not depend on the database's collation or on MySQL's case-insensitive comparisons.

A save deletes any row with the record's id and inserts it again, in one transaction. `UUID` is indexed but not
unique, so two transactions inserting the same new id at the same moment can leave two rows; reads then return the
newer one (highest `ID`) and the next save of that record replaces both.

Oracle stores an empty string as `NULL`: required text that comes back `NULL` reads as `""`, and the group id `""`
also matches `NULL`. An optional id (a saga's first or last episode) saved as `""` reads back as `null` there.

## Declaring the tables

The plugin declares the nine entity types (also listed in `ActiveObjectsGraphDriver.ENTITY_TYPES`) in its
`atlassian-plugin.xml`, and imports the `ActiveObjects` component:

```xml
<ao key="graphiti-ao">
    <description>graphiti-java knowledge graph</description>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoEpisode</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoEntity</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoFact</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoMention</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoCommunity</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoMember</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoSaga</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoSagaEpisode</entity>
    <entity>com.tekthar.graphiti.driver.activeobjects.AoNextEpisode</entity>
</ao>

<!-- Only without Atlassian Spring Scanner; with it, use @ComponentImport (below). -->
<component-import key="ao" interface="com.atlassian.activeobjects.external.ActiveObjects"/>
```

The plugin can declare its own entities in the same `<ao>` module. AO creates the tables when the plugin first uses
AO, and adds columns and indexes itself when a later version of this driver declares more. Do not rename the
interfaces or tables: AO would create new, empty tables.

## Wiring

With Atlassian Spring Scanner, inject `ActiveObjects` into a component and build the driver once; it is thread-safe
and holds the search cache, so share one instance:

```java
@Named
public class KnowledgeGraph {
    private final ActiveObjectsGraphDriver driver;

    @Inject
    public KnowledgeGraph(@ComponentImport ActiveObjects activeObjects) {
        // Search snapshots are reloaded after this driver's writes and at least once a minute.
        this.driver = new ActiveObjectsGraphDriver(activeObjects);
    }

    public GraphDriver driver() {
        return driver;
    }
}
```

Hand `driver()` to `Graphiti` as any other `GraphDriver`, with the LLM client and embedder. Every `Graphiti`
operation returns a `CompletableFuture` and runs on the executor you give it (by default graphiti-core's worker pool);
on Data Center, give it a cluster-wide group lock (see below):

```java
Graphiti graphiti = Graphiti.builder(knowledgeGraph.driver())
        .llmClient(llmClient)
        .embedder(embedder)
        .crossEncoder(reranker)
        .groupLock(clusterGroupLock)       // Data Center; the default serialises per JVM only
        .executor(pluginExecutor)          // optional; e.g. a pool the plugin shuts down on disable
        .build();

AddEpisodeResults added = graphiti.addEpisode(
        AddEpisodeRequest.builder("issue-123", text, "Jira issue", referenceTime)
                .groupId("project-abc")
                .source(EpisodeType.TEXT)
                .build()).join();
```

Do not call the driver (or `Graphiti`) before AO is ready: AO starts asynchronously after the plugin is enabled, and calls block until
it is. Calling from the plugin's enable phase can therefore stall it; start ingestion from a request, a job or an
event listener instead.

`buildIndicesAndConstraints(false)` does nothing (AO manages the schema); with `true` it deletes every record and keeps
the tables. Each driver call runs in its own `executeInTransaction`; called inside the plugin's own AO transaction, it
joins it (SAL's `TransactionTemplate`), and the search cache is then invalidated before that outer transaction commits,
so a search that loads in between can cache the old data until the next write or the cache's maximum age.

`close()` does nothing; AO belongs to the plugin.

## Search, scale and caching

AO cannot do vector similarity or BM25, so the driver's `searchOps()` is graphiti-core's
`InProcessSearchOperations`, the same code the in-memory driver uses: BM25 ranked like Lucene (statistics over every
group, as upstream's single Lucene index), exact cosine similarity and breadth-first traversal. It runs on a snapshot
of the whole graph (entities, facts, episodes, mentions, communities and sagas, embeddings included), loaded with one
query per table:

- **Every search reads the snapshot**, not the tables. Gets, lookups and maintenance (`getByUuid`, `retrieveEpisodes`,
  community helpers and so on) always query the tables and are never stale.
- **Writes through the driver invalidate it** (a version counter bumped after each write transaction), so on a single
  node search always sees the driver's own writes.
- **A maximum age bounds staleness** for writes the driver cannot see: other Data Center nodes, other driver
  instances, direct table changes. The default is one minute (`DEFAULT_SEARCH_CACHE_MAX_AGE`).
  `new ActiveObjectsGraphDriver(ao, null)` keeps a snapshot until this driver writes (single node, nothing else
  writes); `Duration.ZERO` loads the graph for every search (no cache; correct everywhere, slow).
  `invalidateSearchCache()` drops the snapshot on demand, for example on a cluster message from another node.
- One load runs at a time; searches arriving meanwhile wait for it, then share it.

Cost: a load reads every row, so it takes roughly as long as reading the tables (tens of milliseconds for a few
thousand records, seconds for a hundred thousand). The snapshot holds every embedding in memory: about 4 KB per
entity, fact and community at 1024 dimensions, plus the text, so 10,000 facts and 5,000 entities take some 60-100 MB
of heap. Each search then scans the snapshot (BM25 and cosine over every candidate), linear in its size. Ingestion
alternates writes and searches, so it reloads the snapshot at least once per episode: fine for thousands of records,
slow beyond a few tens of thousands. Past that, use the PostgreSQL driver.

## Data Center

- Each node has its own driver and snapshot. Writes on node A reach node B's searches after B's maximum age, or at
  once if the plugin broadcasts a cluster message (`ClusterMessagingService`) on which B calls
  `invalidateSearchCache()`. Record reads are always current.
- Each node holds its own snapshot in its own heap.
- graphiti-core's default group lock (`InProcessGroupLock.SHARED`) serialises ingestion per group within one JVM
  only. Two nodes ingesting the same group can deduplicate against stale snapshots and create duplicate entities, so
  plug in a cluster-wide `GroupLock` backed by `ClusterLockService` (`Graphiti` acquires and releases it on the same
  thread, as cluster locks require), and have the lock holder invalidate the other nodes' caches:

  ```java
  GroupLock clusterGroupLock = (groupId, token) -> {
      ClusterLock lock = clusterLockService.getLockForName("graphiti.group." + groupId);
      try {
          while (!lock.tryLock(1, TimeUnit.SECONDS)) {
              token.throwIfCancellationRequested();
          }
      } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new CancellationException("Interrupted while waiting for the group lock.");
      }
      return lock::unlock;
  };
  ```
- Concurrent saves of the same record from two nodes: the last transaction wins (see duplicate rows above).

## OSGi and packaging

- **Java 11 or later.** graphiti-java is built for Java 11 and uses `java.net.http`, so the host JVM must be 11+
  (Jira 9 and later, Confluence 8 and later; Jira 8 on Java 8 cannot run it). `java.*` packages always come from the
  JVM in OSGi, so `java.net.http` needs no import.
- **Embed graphiti-core, graphiti-activeobjects and Jackson** in the plugin jar (compile scope, so AMPS bundles them
  under `META-INF/lib`). The hosts' own Jackson versions vary and are not always exported, so do not import
  `com.fasterxml.jackson.*` from the host: let the embedded copy be used.
- **Import from the host**, as `provided` dependencies: `com.atlassian.activeobjects.external`, `net.java.ao`,
  `net.java.ao.schema` (AO), `com.atlassian.sal.api.transaction` (SAL) and `org.slf4j` (both hosts export SLF4J). With
  AMPS's `<Import-Package>`, list these and end with `*;resolution:=optional` for anything optional that bnd finds in
  the embedded jars.
- AO creates proxies of the entity interfaces with the plugin's class loader, so the interfaces must be in a jar the
  plugin embeds (they are in `graphiti-activeobjects`), and the `<ao>` module must name them.
- The library compiles and is tested against AO 5.0.4 and SAL 4.4 (Java 8 bytecode; AO 6.x and later are Java 17
  bytecode), on JDK 11 and JDK 21. It uses only AO API that is the same in AO 3.2,
  5.0, 6.1, 7.0 and 8.0 (checked against their `ActiveObjects` interface): `find` with `Query`, `create` from maps,
  `deleteWithSQL` and `executeInTransaction`.

## Testing

`ActiveObjectsDriverConformanceTest` runs the driver conformance suite against real AO
(`EntityManagerBuilder` with the Atlassian name converters and the `AO_` prefix, wrapped in the AO test library's
`TestActiveObjects`) over an in-memory H2 database, a fresh one per test; `ActiveObjectsSharedDriverConformanceTest`
runs it against one shared, pre-filled database. Set `GRAPHITI_AO_TEST_POSTGRES_URL` (a JDBC URL; also
`GRAPHITI_AO_TEST_POSTGRES_USER`, `GRAPHITI_AO_TEST_POSTGRES_PASSWORD`) to run the suite on PostgreSQL too, which
checks AO's identifier quoting. `ActiveObjectsSchemaTest` checks the names against the Atlassian converters and every
AO provider's reserved words, and `ActiveObjectsGraphDriverTest` covers storage encodings, duplicate rows and the
search cache.

Not verified here: MySQL, Oracle and SQL Server (only H2 and PostgreSQL were run), and running inside a real Jira or
Confluence (plugin descriptor, OSGi wiring, AO's asynchronous start, SAL transactions, Data Center).
