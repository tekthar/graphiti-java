# Changelog

All notable changes to graphiti-java are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/)
(before 1.0, minor versions may change the API).

## [Unreleased]

The first version: a Java 11 port of graphiti-net 0.1.0, which follows Python Graphiti v0.31.2.

### Added

- `graphiti-core`: the `Graphiti` class with a `CompletableFuture` API on a configurable executor, and cancellation;
  episode ingestion (single and bulk), triplets, removal (strict too), search with every method, reranker and recipe,
  communities, sagas, custom entity and edge types, node and edge namespaces.
- Prompts identical to upstream's, byte for byte, and response schemas identical to Pydantic's.
- OpenAI, Azure OpenAI and OpenAI-compatible LLM, embedder and reranker clients over `java.net.http`.
- The graphiti-net additions: episode access filter, strict removal, per-group lock (pluggable for clusters), call
  context with per-call token usage, model-call gate.
- `InMemoryGraphDriver`, which can save to and load from graphiti-net's JSON file format.
- `graphiti-postgresql`: PostgreSQL and pgvector over plain JDBC with a host-supplied `DataSource`; schema name and table
  prefix; text search configuration per group; BM25 keyword ranking in SQL; DDL a host can run through its own
  migration tool. The table layout is graphiti-net's.
- `graphiti-activeobjects`: storage in Atlassian Active Objects for Jira and Confluence plugins, with in-process search
  over a cached snapshot. Built and tested against Active Objects 5.0.4 (Java 8 bytecode).
- Reusable in-process search (BM25, cosine similarity, filters) for drivers whose store cannot search.
- `Unicode15`: Unicode 15.0 character data on every JDK, so results match upstream on JDK 11 too.
- A driver conformance suite (82 tests) shipped in `graphiti-core`'s test-jar and run on every driver.
- Parity replay of upstream's recorded answers on three datasets and every driver; differential tests against
  upstream's recorded helper outputs; the first consumer's acceptance tests on every driver.
- The quickstart sample, in memory or on PostgreSQL.

[Unreleased]: https://github.com/tekthar/graphiti-java/commits/main
