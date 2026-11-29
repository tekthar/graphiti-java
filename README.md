# graphiti-java

[![CI](https://github.com/tekthar/graphiti-java/actions/workflows/ci.yml/badge.svg)](https://github.com/tekthar/graphiti-java/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

**Temporal knowledge graphs for AI agents, in Java 11+.**

graphiti-java is a rewrite in Java of [Graphiti](https://github.com/getzep/graphiti), the open-source Python library
from Zep, by way of [graphiti-net](https://github.com/tekthar/graphiti-net), the team's C# rewrite. It turns raw data,
such as chat messages, documents and JSON, into a knowledge graph an AI agent can query. The graph updates the moment
new data arrives, remembers when each fact was true, and traces every fact back to the input it came from.

It needs no graph database: the graph lives in PostgreSQL, in your host's Atlassian Active Objects tables (Jira and
Confluence plugins), or in memory.

> **Graphiti is a brand of Zep Software, Inc.** graphiti-java is an independent, community-built rewrite of Graphiti
> in Java. It is not affiliated with, endorsed by, or sponsored by Zep Software, Inc. For the original Python library,
> go to [getzep/graphiti](https://github.com/getzep/graphiti).

## Status

**`0.1.0-SNAPSHOT`**, not yet released. The API follows Python Graphiti v0.31.2 and graphiti-net 0.1.0, and may still
change before 1.0.

| Area | State |
| --- | --- |
| `addEpisode`: extraction, deduplication, fact resolution, invalidation, summaries | Works; replayed against upstream's recorded answers on every commit |
| `addEpisodeBulk`, `addTriplet`, `removeEpisode` (strict too), `clearData`, `retrieveEpisodes` | Works |
| Search: every method, reranker and recipe, filters, center-node rerank, episode access filter | Works |
| Communities, sagas (`summarizeSaga`), custom entity and edge types | Works |
| Storage: PostgreSQL + pgvector over JDBC, Atlassian Active Objects, in memory | Works; one conformance suite of 82 tests on every driver |
| Providers: OpenAI, Azure OpenAI, OpenAI-compatible endpoints | Works, through `java.net.http`; no SDK dependency |
| Parity with upstream (3 recorded datasets) | Every dataset matches on every driver ([parity](parity/README.md)) |
| First consumer's acceptance criteria | Tested on every driver ([acceptance](docs/acceptance.md)) |
| JDKs | Built for Java 11; tested on JDK 11, 17 and 21 |

## Modules

| Artifact | What it holds | Runtime dependencies |
| --- | --- | --- |
| `com.tekthar.graphiti:graphiti-core` | The library: ingestion, search, prompts, OpenAI providers, the in-memory driver | Jackson databind, SLF4J API |
| `com.tekthar.graphiti:graphiti-postgresql` | PostgreSQL storage over plain JDBC, with pgvector. You supply the `DataSource` | graphiti-core |
| `com.tekthar.graphiti:graphiti-activeobjects` | Storage in Atlassian Active Objects, for Jira and Confluence plugins | graphiti-core; Active Objects and SAL from the host |

Not yet published to a Maven repository: build with `mvn install` and depend on the snapshot.

```xml
<dependency>
  <groupId>com.tekthar.graphiti</groupId>
  <artifactId>graphiti-core</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## Quickstart

The same flow as upstream's `examples/quickstart/quickstart_neo4j.py`. Set `OPENAI_API_KEY`, then:

```java
OpenAIClient llm = new OpenAIClient(LLMConfig.builder().model("gpt-5-mini").smallModel("gpt-5-mini").build());

// In production: new PostgresDriver(dataSource, options), or new ActiveObjectsGraphDriver(ao) in a Jira plugin.
try (Graphiti graphiti = Graphiti.builder(new InMemoryGraphDriver())
        .llmClient(llm)
        .embedder(new OpenAIEmbedder())
        .crossEncoder(new OpenAIRerankerClient(null, llm))
        .build()) {
    graphiti.buildIndicesAndConstraints().join();

    graphiti.addEpisode(AddEpisodeRequest.builder("Freakonomics Radio 0",
                    "Kamala Harris is the Attorney General of California. "
                            + "She was previously the district attorney for San Francisco.",
                    "podcast transcript", OffsetDateTime.now(ZoneOffset.UTC))
            .source(EpisodeType.TEXT)
            .build()).join();

    // Facts, by hybrid search.
    List<EntityEdge> facts = graphiti.search("Who was the California Attorney General?").join();
    for (EntityEdge fact : facts) {
        System.out.println(fact.getFact() + " (valid from " + fact.getValidAt() + ")");
    }

    // The same search, reranked by graph distance to an entity.
    List<EntityEdge> reranked = graphiti.search("Who was the California Attorney General?",
            SearchOptions.builder().centerNodeUuid(facts.get(0).getSourceNodeUuid()).build()).join();

    // Entities, with a search recipe.
    SearchResults nodes = graphiti.search("California Governor",
            SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF.toBuilder().limit(5).build()).join();
}
```

Every operation returns a `CompletableFuture`. It runs on the executor you give the builder (`.executor(...)`), and
cancelling the future stops the pipeline between steps. The full version is in [samples/quickstart](samples/quickstart).

Python Graphiti users will find the same names in camelCase: `add_episode` is `addEpisode`, `search_` is
`search(query, config)`, `NODE_HYBRID_SEARCH_RRF` is `SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF`. Methods with many
optional parameters take a request builder, such as `AddEpisodeRequest`.

## Storage

| Driver | Module | Use it for |
| --- | --- | --- |
| `PostgresDriver` | `graphiti-postgresql` | Production. Nine tables in a PostgreSQL database you already run, through your own `DataSource`; pgvector for vectors, BM25 keyword search in SQL. Schema name and table prefix of your choice; run the DDL yourself (Flyway, Liquibase) or let the driver create it. The table layout is graphiti-net's. See [docs/postgresql.md](docs/postgresql.md). |
| `ActiveObjectsGraphDriver` | `graphiti-activeobjects` | Jira and Confluence plugins (Data Center and Server): the graph lives in entity tables your plugin declares, in the host's database, with no extra infrastructure. Search runs in Java over a cached snapshot; sized for thousands to tens of thousands of records per instance. See [docs/activeobjects.md](docs/activeobjects.md). |
| `InMemoryGraphDriver` | `graphiti-core` | Zero-install: tests, demos, small apps. Can save to and load from a JSON file (graphiti-net's format). |

Other drivers implement `com.tekthar.graphiti.driver.GraphDriver` (its javadoc lists the contract) and extend the
`DriverConformanceSuite` from `graphiti-core`'s test-jar.

## Running inside Jira or Confluence

graphiti-java targets Java 11 bytecode so it runs on Jira 9 and Confluence 8 as well as newer releases. Two storage
choices fit a plugin:

- **Active Objects** (no extra database): declare the nine entity types in `atlassian-plugin.xml` and pass the injected
  `ActiveObjects` to `ActiveObjectsGraphDriver`. Best for graphs of up to tens of thousands of records.
- **PostgreSQL over JDBC**: an administrator configures a pgvector-enabled database and your plugin hands its pooled
  `DataSource` to `PostgresDriver`. Search runs in SQL, so it scales further.

On Data Center, plug in a cluster-wide `GroupLock` (for example over `ClusterLockService`) so one group is ingested on
one node at a time. [docs/activeobjects.md](docs/activeobjects.md) covers the plugin descriptor, OSGi packaging,
caching and clustering.

## Providers

| Provider | Classes |
| --- | --- |
| OpenAI | `OpenAIClient`, `OpenAIEmbedder`, `OpenAIRerankerClient` (the defaults; read `OPENAI_API_KEY`) |
| Azure OpenAI | `AzureOpenAILLMClient`, `AzureOpenAIEmbedderClient` |
| OpenAI-compatible endpoints | `OpenAIGenericClient`, or `LLMConfig.builder().baseUrl(...)` / `OPENAI_BASE_URL` |
| Anything else | Extend `LLMClient`, `EmbedderClient` and `CrossEncoderClient` |

The library's default model is upstream's, which may not be available on every account: pass a model in `LLMConfig`,
as above.

## graphiti-net additions

Opt-in or additive. With the defaults, behaviour matches upstream.

| Addition | What it does |
| --- | --- |
| Episode access filter (`EpisodeAccessFilter`) | Search hides facts, entities and episodes behind episodes the caller may not read, before the limit, so the limit is filled from visible results |
| Strict removal (`removeEpisode(uuid, true)`) | Leaves no text from the episode in the graph: facts, attributes, summaries, communities and saga summaries |
| One write at a time per group (`GroupLock`) | Two episodes added to one group at once cannot both create the same entity; plug in a cluster lock for several nodes |
| Call context (`GraphitiCallContext`) | Every model call knows its operation, group, episode, metadata and prompt, so a host can route or audit it; token usage per call |
| Model-call gate (`ModelCallGate`) | Asked before each LLM, embedding and rerank call; a refusal stops the operation, and the episode can be processed later |

## Parity

Python Graphiti on the same input is the definition of correct. See [parity/README.md](parity/README.md).

- **Replay on every commit.** Upstream's prompts and model answers were recorded once; graphiti-java replays them and
  must produce the same entities, facts, validity dates and invalidations. Every dataset matches on every driver: in
  memory, on PostgreSQL and on Active Objects.
- **Prompts byte for byte.** Every prompt renders exactly as upstream's, and every response schema matches Pydantic's.
- **Differential tests** compare deduplication, edge resolution, temporal logic, bulk and community helpers with
  upstream's recorded outputs.
- **Unicode 15 on every JDK.** Text handling uses Unicode 15.0 data, as Python 3.12 does, even on JDK 11 (Unicode 10);
  see [scripts/unicode](scripts/unicode/README.md).

The port follows **Graphiti [v0.31.2](https://github.com/getzep/graphiti/releases/tag/v0.31.2)**.

## Documentation

- [PostgreSQL storage](docs/postgresql.md): `DataSource`, options, running the DDL yourself, languages, keyword ranking.
- [Active Objects storage](docs/activeobjects.md): Jira and Confluence plugins, entities, caching, clustering.
- [Custom types](docs/custom-types.md): your own entity and edge types as Java classes.
- [Acceptance tests](docs/acceptance.md): each requirement of the first consumer and the test that checks it.
- [Porting conventions](docs/porting.md): how graphiti-net maps to Java, for contributors.

## Building

```bash
mvn install
```

This builds every module and runs the tests that need no database. With PostgreSQL and pgvector running, set
`GRAPHITI_TEST_POSTGRES` (a JDBC URL with user and password) to run the PostgreSQL driver, parity and acceptance tests
on it as well, and `GRAPHITI_AO_TEST_POSTGRES_URL` for the Active Objects driver on PostgreSQL. See
[CONTRIBUTING.md](CONTRIBUTING.md).

## Contributing

Issues and pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first, especially the porting rules.
Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md).

## Licence

[Apache License 2.0](LICENSE), the same licence as Graphiti. Parts of graphiti-java are translations of Graphiti's
Python source, prompts and tests; see [NOTICE](NOTICE) and [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Trademarks

"Graphiti" and "Zep" are trademarks of Zep Software, Inc. This project uses the names only to say which project it
rewrites and aims to be compatible with. The Apache License does not grant permission to use Zep's trademarks.
