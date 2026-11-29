# PostgreSQL storage

`graphiti-postgresql` keeps the graph in nine ordinary tables in a PostgreSQL database you already run, over plain
JDBC, with [pgvector](https://github.com/pgvector/pgvector) for vector search and keyword search ranked with Lucene's
BM25, as upstream's Neo4j indexes rank it, in plain SQL. No graph database, no search extension and no ORM is needed.
It is a port of graphiti-net's `GraphitiNet.PostgreSql`, with the same tables, so one database can serve both.

The module depends on `graphiti-core` only (Jackson, SLF4J). The PostgreSQL JDBC driver and the connection pool come
from the host: Jira, Confluence or your application hands the driver a `javax.sql.DataSource`.

## Requirements

- PostgreSQL 13 or later (tested on 16) with the pgvector extension (0.5 or later, for HNSW indexes). Most managed
  services offer it: Azure Database for PostgreSQL, Amazon RDS and Aurora, Google Cloud SQL, Supabase, Neon.
- A role that may create the extension once (`CREATE EXTENSION vector`), or an administrator who has created it.
- A JDBC driver for PostgreSQL on the host's class path (`org.postgresql:postgresql`, 42.2 or later), behind the
  `DataSource`.

## Quick start

```java
import com.tekthar.graphiti.AddEpisodeRequest;
import com.tekthar.graphiti.Graphiti;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.driver.postgresql.PostgresDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresGraphOptions;

DataSource dataSource = ...; // the host's pool, configured by the administrator

PostgresDriver driver = new PostgresDriver(dataSource, PostgresGraphOptions.builder()
        .schema("graphiti")          // default "graphiti"
        .tablePrefix("")             // default none, e.g. "AO_1A2B3C_" or "graph_"
        .embeddingDimension(1536)    // default 1024; must match your embedder
        .defaultTextSearchConfig("simple") // default "simple"; see "Languages" below
        .build());

driver.graphOps().buildIndicesAndConstraints(false); // once, or at every start-up: idempotent

Graphiti graphiti = Graphiti.builder(driver)
        .llmClient(llmClient)
        .embedder(embedder)                // its dimension must match embeddingDimension
        .crossEncoder(reranker)
        .build();                          // every operation returns a CompletableFuture

graphiti.addEpisode(AddEpisodeRequest.builder("note-1", text, "meeting notes", OffsetDateTime.now())
        .groupId("team-a")
        .build()).join();
List<EntityEdge> facts = graphiti.search("Who owns the billing service?",
        SearchOptions.builder().groupIds(List.of("team-a")).build()).join();
```

`graphiti.buildIndicesAndConstraints()` does the same as the `graphOps()` call, as a future.

The driver borrows a connection from the data source for each operation and closes (returns) it when done, so one
driver instance can be shared by the whole application. `close()` does nothing: the pool belongs to the host.

Connections are used as the pool hands them out. With auto-commit on (the usual pool default), reads run as they are
and writes (saves, deletes with their edges, `addNodesAndEdgesBulk`, schema builds) run in a transaction the driver
commits, then auto-commit is switched back on. With auto-commit off, every operation runs in a transaction the driver
commits (or rolls back) itself. Keyword searches run in a `REPEATABLE READ, READ ONLY` transaction set with
`SET TRANSACTION`, so the connection's session settings are never changed. Hand the driver plain pooled connections,
not connections bound to a transaction the host manages.

Database errors surface as `PostgresDriverException` (a `GraphitiException`), with the JDBC `SQLException` as cause
and its SQLSTATE in `getSqlState()`.

## Creating the schema

Two ways, which produce the same tables:

### `buildIndicesAndConstraints`

`driver.graphOps().buildIndicesAndConstraints(false)` creates the `vector` extension, the schema, any missing tables
with their indexes, any index or full-text column a newer version added to an existing table, and the full-text
statistics, and leaves existing data alone (rows missing their full-text columns, from an earlier version or written
outside the driver, are indexed). It runs in one transaction under an advisory lock, the same one graphiti-net takes,
so several application instances (Java or .NET) may call it at start-up. `buildIndicesAndConstraints(true)` drops the
tables first: **all graph data is lost**.

The schema is created with `DO ... IF NOT EXISTS (SELECT 1 FROM pg_namespace ...) THEN CREATE SCHEMA`, so a role
without `CREATE` on the database works as long as the schema already exists.

### Your own migrations

Hosts that own their schema (Flyway, Liquibase, a plugin upgrade task) run the DDL themselves:

```java
List<String> statements = GraphitiSchemaSql.createSchema(options); // same options as the driver
String script = GraphitiSchemaSql.createSchemaScript(options);     // the same, as one ";\n"-separated script
```

`createSchema` returns, in order: `CREATE EXTENSION IF NOT EXISTS vector`, the schema, the nine tables
(`CREATE TABLE IF NOT EXISTS`), their indexes (`CREATE INDEX IF NOT EXISTS`) and the full-text statistics (the
`search_statistics` table, its trigger functions and triggers, and a recount). Every statement is idempotent, so the
list can be a repeatable migration, or run again after an upgrade. For example, with Flyway's Java migrations:

```java
public class V1__Graphiti extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        try (Statement statement = context.getConnection().createStatement()) {
            for (String sql : GraphitiSchemaSql.createSchema(GraphConfig.OPTIONS)) {
                statement.execute(sql);
            }
        }
    }
}
```

The trigger functions use dollar quoting (`$graphiti$`) and contain semicolons; run the statements one by one as
above, or make sure the tool that runs the script understands dollar-quoted bodies (Flyway's SQL parser does; in
Liquibase, run each statement in its own `sql` change with `splitStatements: false`, or use a Java change).

Pieces for later migrations:

- `GraphitiSchemaSql.searchStatistics(options)`: only the full-text statistics, graphiti-net's
  `GraphitiSchemaSql.SearchStatistics`. Run it again after anything that recreates the graph tables. Without its
  triggers, keyword search throws an `IllegalStateException` saying so, rather than ranking on wrong statistics.
- `GraphitiSchemaSql.dropTables(options)`: drops the tables and the trigger functions, for an uninstall.

The upgrade of tables from before BM25 ranking (graphiti-net's generated `search_vector` column) is done by
`buildIndicesAndConstraints` only.

## Schema

All tables live in `schema`, named `tablePrefix` + the name below; index names are `ix_` + prefixed table name +
columns, primary keys `pk_` + prefixed table name. Ids are `text` primary keys with the `C` collation, so paging by id
is ordinal. Every table has a `group_id` column and index.

| Table | Holds | Notable columns and indexes |
| --- | --- | --- |
| `episodes` | Episodes | `content`, `source`, `source_description`, `valid_at`, `entity_edges text[]`, `episode_metadata jsonb`; full-text over content, source and source description |
| `entities` | Entities | `name` (indexed with `group_id` for exact-name lookups), `summary`, `labels text[]` (GIN), `attributes jsonb` (GIN `jsonb_path_ops`, for attribute-value lookups), `name_embedding vector(N)` (HNSW, cosine); full-text over name and summary |
| `communities` | Communities | `name`, `summary`, `name_embedding vector(N)` (HNSW); full-text over name |
| `sagas` | Sagas | `name` (indexed with `group_id`), summary bookkeeping |
| `entity_edges` | Facts | `source_node_uuid`, `target_node_uuid`, `name`, `fact`, `episodes text[]`, the four temporal columns (indexed), `attributes jsonb`, `fact_embedding vector(N)` (HNSW); full-text over name and fact |
| `episodic_edges` | Episode mentions entity | |
| `community_edges` | Community has member | |
| `has_episode_edges` | Saga has episode | |
| `next_episode_edges` | Episode chain | |
| `search_statistics` | Keyword-ranking statistics | Kept by triggers (see below) |

Every edge table has `source_node_uuid`, `target_node_uuid`, an index on (source, target) and one on target. Edges
reference nodes by id without foreign keys, as in a graph database: deleting a node deletes every edge touching it
(in one transaction), and edges may be saved in any order within a bulk save.

The searchable tables (`episodes`, `entities`, `communities`, `entity_edges`) have four full-text columns, which the
driver computes when it writes a row:

- `text_search_config regconfig`, the row's text search configuration, from its group;
- `search_terms jsonb`, each term of the searchable fields mapped to its frequency in each field (packed into one
  number, 20 bits per field);
- `search_keys text[]`, each field's distinct terms as `field:term` (for example `1:alice`), with a GIN index;
- `search_lengths integer[]`, the number of terms in each field.

Three statement-level triggers on each of them keep `search_statistics` current.

### Sharing a database with graphiti-net

The tables, columns, types, nullability, collations, defaults, index names and definitions, the full-text column
formats, the statistics triggers and the schema advisory lock are graphiti-net's, so the Java and .NET drivers can
read and write the same schema (with the same schema, prefix and embedding dimension, and the same text search
configuration per group). Values are stored the same way: timestamps as `timestamptz` in UTC, episode source as its
stored name (`message`, `json`, `text`, `fact_triple`), attributes and metadata as JSON objects (Java timestamps inside
attributes are written as ISO 8601 strings with a `+HH:MM` offset, as .NET writes a `DateTimeOffset`). graphiti-net's EF Core
migrations history table, if any, is not touched. Column order within a table may differ from an EF Core-created one,
which does not matter to either driver.

## Embedding size

The vector size is part of the schema (`vector(N)`), set by `embeddingDimension`; the default 1024 matches upstream's
`EMBEDDING_DIM`. Set it to your embedder's size, for example **1536 for OpenAI `text-embedding-3-small`** (3072 for
`text-embedding-3-large`, which pgvector's HNSW cannot index as `vector`: use a smaller `dimensions` setting on the
embedding request). Saving a vector of another size fails. Changing the size means a new migration (or
`buildIndicesAndConstraints(true)`) and re-embedding.

Vectors are sent to pgvector as text (`[0.1,0.2,...]`, each float in Java's shortest round-trip form) cast with
`CAST(? AS vector)`, and read back as `real[]`, so no pgvector Java library is needed and values round-trip exactly.

## Search

- **Vector search** is cosine similarity, `1 - (embedding <=> query) / 2` (Neo4j's `(1 + cosine) / 2`), keeping
  results scoring strictly above `minScore`, as upstream. By default it is exact over the rows matching the group and
  filters, which is what upstream's Neo4j query does and stays fast per group up to tens of thousands of rows. Set
  `approximateVectorSearch(true)` to let the HNSW indexes answer instead: much faster on large graphs, but pgvector
  applies the filters after the index scan, so a selective filter can return fewer than `limit` results (raise
  `hnsw.ef_search` to compensate).
- **Breadth-first search** is a recursive CTE following facts from source to target (and an episode's mentions), up
  to `maxDepth` hops, as upstream's Neo4j queries.
- **Filters** (`SearchFilters`) become parameterised SQL: date filters with their AND/OR groups, `IS_NULL` /
  `IS_NOT_NULL`, labels, edge types, ids and property filters on the `jsonb` attributes. Every value is a JDBC
  parameter; the only identifiers written into SQL are the validated, quoted schema and table names.

### Keyword search and ranking

Upstream searches Neo4j full-text indexes: Lucene, the `standard-no-stop-words` analyzer, the query's terms OR-ed,
results ranked by BM25. The driver does the same in SQL and returns **the same records in the same order as the
in-memory driver** for the same data; tests compare the two on a mixed corpus.

- **Terms.** Text is split like Lucene's `StandardTokenizer` (`FullText.tokenize` in `graphiti-core`, shared by both
  drivers) and lower-cased: `ADDED_TO_WORKSPACE`, `can't`, `u.s.a` and `1,000` are one term each; there are no stop
  words and no stemming. The splitting happens in Java, because PostgreSQL's own parser splits differently. A record
  matches when it contains **any** query term, like Lucene's default `OR`.
- **Score.** Lucene's BM25 with its defaults, `k1 = 1.2` and `b = 0.75`: for each field the index covers (entities:
  name, summary; facts: name, fact; episodes: content, source, source description; communities: name) and each query
  term (a repeated term counts again), `idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * length / averageLength))` with
  `idf = ln(1 + (N - df + 0.5) / (df + 0.5))`, summed. Ties go to the smaller uuid. The inverse document frequencies
  and average lengths are computed in Java with the in-memory driver's own expressions and sent as parameters;
  PostgreSQL performs the rest of the arithmetic in the same order, so scores are identical to the bit and ties break
  the same way.
- **Statistics** cover the whole table, every group, as one Lucene index covers every group, and are per field: `N`,
  the rows whose field has any term; the fields' total length; and, per query term, its document frequency. Document
  frequencies are counted from the GIN index on `search_keys` for just the query's terms (no row is read). Row counts
  and lengths come from `search_statistics`, which the triggers update in the writing transaction: writers only insert
  small delta rows (so concurrent writers never wait on one another), and now and then a trigger folds a table's
  deltas into one row under a try-lock. A search reads its statistics and its rows in one repeatable-read snapshot, so
  the statistics always match exactly the rows it scores, whatever is written concurrently.
- **Speed.** Candidates come from the GIN index; each candidate's frequencies are decoded once and its score is one
  SQL expression. A query mixing rare and common terms first scores only the rows with its rare terms; a term adds at
  most `idf * (k1 + 1)` per field however often it repeats, so when those rows already fill the limit with scores
  above what the common terms alone could reach, they are the answer, exactly as a full pass would rank them
  (Lucene's MaxScore), and the many rows holding only common terms are never read.

Differences from Neo4j that remain: Lucene stores field lengths in one byte (lossy) and computes in single precision,
and its statistics count deleted documents until segments merge, so upstream's own scores drift slightly between
runs; graphiti-java computes exactly, in double precision.

### Languages

The text search configuration decides how terms are normalised. Under the default, `simple`, the tokenizer's terms are
indexed as they are, which is exactly upstream's analyzer. Under a language configuration (`english`, `german`,
`arabic` and others: `SELECT cfgname FROM pg_ts_config`), each term is passed through PostgreSQL's
`to_tsvector(config, term)`, which stems it (so "runs" finds "running") or drops it as a stop word, and the query's
terms are normalised the same way. BM25 then works on those lexemes exactly as above: dropped stop words don't count
towards a field's length, and statistics are still per table, across every group and language.

Each group can have its own language:

```java
PostgresGraphOptions options = PostgresGraphOptions.builder()
        .defaultTextSearchConfig("simple")
        .textSearchConfigs(Map.of("tenant-cairo", "arabic"))
        .textSearchConfigSelector(groupId -> groupId.startsWith("en-") ? "english" : null) // null: fall back
        .build();
```

The selector wins, then the map, then the default. Configuration names are validated (an identifier, optionally
schema-qualified such as `pg_catalog.arabic`). Each row stores the configuration it was written with and is matched
against the query normalised with that same configuration, so a search across groups with different languages works.
A group's configuration must not change once it has data; re-save its rows if it does.

## Options

| Builder method | Default | Meaning |
| --- | --- | --- |
| `schema` | `graphiti` | The database schema holding the tables (a plain identifier). |
| `tablePrefix` | none | Prefix for every table, index and trigger function (letters, digits, underscores; at most 40). |
| `embeddingDimension` | 1024 | `vector(N)` size. |
| `defaultTextSearchConfig` | `simple` | Text search configuration for groups with no other entry. |
| `textSearchConfigs` | none | Configuration per group id. |
| `textSearchConfigSelector` | none | Function from group id to configuration, or `null` to fall back. |
| `approximateVectorSearch` | `false` | Let HNSW indexes answer similarity searches (approximate). |
| `bulkBatchSize` | 500 | Rows per JDBC batch in bulk saves. |

`build()` validates every setting and throws `IllegalArgumentException` for an unsafe identifier or an out-of-range
value.

## Performance notes

- Reads never select embeddings or search columns. Vector and graph searches are one round trip each; keyword
  searches a few (statistics, then scoring, inside one read-only snapshot).
- Saves are batched upserts (`INSERT ... ON CONFLICT (uuid) DO UPDATE`), `bulkBatchSize` rows per JDBC batch, in one
  transaction per call. A bulk save keeps only the last of several records with the same id, so it also works with
  pools that rewrite batches into multi-row inserts (`reWriteBatchedInserts=true`). `addNodesAndEdgesBulk` writes
  everything in one transaction.
- HNSW indexes make inserts slower (each insert updates the graph index). For a large backfill into an empty graph,
  you can drop the HNSW indexes, load, and recreate them with a generous `maintenance_work_mem`.
- Give PostgreSQL enough `shared_buffers` to hold the vector indexes you search.

## Testing

The tests in `graphiti-postgresql/src/test` run the shared driver conformance suite twice (once against one shared
schema at 1024 dimensions with exact vector search, once with a fresh, prefixed schema per test and approximate
search) plus PostgreSQL-specific tests: schema creation and upgrades, host-run DDL, concurrent schema builds, the
table layout shared with graphiti-net, languages, BM25 parity with the in-memory driver, statistics under concurrent
writes. They read a JDBC URL from `GRAPHITI_TEST_POSTGRES` and work in schemas of their own, dropped afterwards; when
the variable is unset or the server unreachable, they are skipped.

```bash
mvn -q -B -pl graphiti-core install -DskipTests
GRAPHITI_TEST_POSTGRES='jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres' \
    mvn -q -B -pl graphiti-postgresql test
```
