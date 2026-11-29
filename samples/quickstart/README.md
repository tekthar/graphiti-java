# Quickstart

The graphiti-java version of Python Graphiti's
[`examples/quickstart/quickstart_neo4j.py`](https://github.com/getzep/graphiti/blob/v0.31.2/examples/quickstart/quickstart_neo4j.py),
step for step:

1. Add four episodes: two text, two JSON.
2. Search for facts with hybrid search.
3. Rerank the same search by graph distance to a center node.
4. Search for entities with the `NODE_HYBRID_SEARCH_RRF` recipe.

The graph is kept in memory, or in PostgreSQL when `GRAPH_JDBC_URL` is set. No graph database is needed.

## Run it

From the repository root, after `mvn install -DskipTests`:

```bash
export OPENAI_API_KEY=sk-...
mvn -q -f samples/quickstart/pom.xml exec:java
```

With PostgreSQL and pgvector (the database must exist; the sample creates the extension, a `graphiti_quickstart`
schema and its tables):

```bash
export GRAPH_JDBC_URL="jdbc:postgresql://localhost:5432/graphiti?user=postgres&password=postgres"
mvn -q -f samples/quickstart/pom.xml exec:java
```

The sample clears its graph at the start of each run, so the output stays comparable. In PostgreSQL it only touches
the `graphiti_quickstart` schema.

## Settings

| Variable | Default | Purpose |
| --- | --- | --- |
| `OPENAI_API_KEY` | (required) | The OpenAI key, read by the OpenAI clients |
| `OPENAI_BASE_URL` | OpenAI | An OpenAI-compatible endpoint |
| `GRAPH_JDBC_URL` | none: in memory | PostgreSQL JDBC URL |
| `LLM_MODEL` | `gpt-5-mini` | The model for extraction |
| `SMALL_LLM_MODEL` | `LLM_MODEL` | The model for simpler prompts |
| `EMBEDDING_MODEL` | `text-embedding-3-small` | The embedding model |
| `EMBEDDING_DIM` | `1024` | Embedding size; must match the PostgreSQL schema |
| `RERANKER_MODEL` | `gpt-4.1-mini` | The model the reranker asks |

## Output

A run in memory with `gpt-5-mini` printed, among other results (ids shortened):

```text
Searching for: 'Who was the California Attorney General?'
...
Fact: Harris was in office as Attorney General of the United States from 2011-01-03 to 2017-01-03
Valid from: 2011-01-03 00:00:00Z
Valid until: 2017-01-03 00:00:00Z
---
Fact: Gavin Newsom is Governor of California
...
Node Name: Kamala Harris
Content Summary: Kamala Harris is the Attorney General of California. Kamala Harris was previously the district attor...
Node Labels: Entity
...
Tokens used: 16865 input, 1050 output.
```

Model output varies from run to run.
