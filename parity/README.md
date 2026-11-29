# Parity with Python Graphiti

graphiti-java is correct when it does what Python Graphiti does on the same input. This folder holds the datasets,
the recordings of upstream's model answers, and the scripts that produced them. They are copied from
[graphiti-net](https://github.com/tekthar/graphiti-net)'s `parity/` folder, unchanged, so both ports replay the same
recordings.

| Path | What it is |
| --- | --- |
| `datasets/*.json` | Episodes (with reference times) and search queries |
| `python/run_upstream.py` | Runs a dataset through Python Graphiti v0.31.2 on Neo4j and writes what it produced |
| `recordings/<dataset>.upstream.json` | Upstream's entities, facts (with validity and expiry) and search results |
| `recordings/<dataset>.recording.json` | Every prompt upstream sent and the answer it got, and every embedding |
| `recordings/<dataset>-bulk.*.json` | The same, with the whole dataset ingested by one `add_episode_bulk` call (`--bulk`) |
| `python/generate_differential_fixtures.py` | Writes the [differential test](#differential-tests) fixtures from upstream's own functions |

## How the comparison works

Live model runs cost tokens, and their output drifts even at temperature 0. So upstream ran once per dataset with
`--record`, and the recordings are committed. On every build, `graphiti-tests` runs the same dataset through
graphiti-java with a replay LLM client and a replay embedder that answer only from the recording
(`graphiti-tests/src/test/java/com/tekthar/graphiti/parity`):

- A prompt is looked up by `recording_key`: the SHA-256 of the prompt messages exactly as the prompt library built
  them (`role U+241F content`, joined with `U+241E`), before the LLM client appends its language instruction or
  schema. A prompt the port words differently has no recording, and the run fails, naming the prompt and the
  closest recorded one and where they first differ. That is what keeps the word-for-word prompt port honest.
  `RecordingTest` checks that the Java key equals the Python recorder's key for every recorded call.
- An embedding is looked up by its exact input text. A text upstream never embedded fails the run.
- The port's entities, facts, invalidations and search results are then compared with `<dataset>.upstream.json`.

`ParityRunTest` fails unless every prompt and every embedding was replayed, the entity names are the same, and every
upstream fact is in the port's graph with the same source and target entity, relation name, text, `valid_at`,
`invalid_at` and expiry. Entity labels and summaries, and the order of each query's results, are compared and
printed in the test output but not asserted, as in graphiti-net: Python Graphiti stores the graph in Neo4j, the port
in memory, PostgreSQL or Active Objects, so keyword ranking can differ slightly.

Candidate lists that come from search can come back in a different order than upstream's, because keyword ranking
differs between Lucene and graphiti-java's drivers (and between upstream runs: Lucene's statistics count deleted
documents until segments merge), and records with equal scores are ordered by their random ids. The replay accepts a
prompt whose only difference is the order of an indexed candidate list (`dedupe_edges.resolve_edge`) and translates
the recorded answer's indexes; a different set of candidates still fails.

Run it with:

```bash
mvn -q -B install -DskipTests
GRAPHITI_TEST_POSTGRES='jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres' \
    mvn -B -pl graphiti-tests test -Dtest='RecordingTest,ParityRunTest'
```

Without `GRAPHITI_TEST_POSTGRES` the PostgreSQL runs are skipped. Each PostgreSQL run uses a schema of its own,
dropped afterwards; each Active Objects run uses a fresh in-memory H2 database.

## Results

| Dataset | In-memory driver | PostgreSQL driver | Active Objects driver (H2) |
| --- | --- | --- | --- |
| `customer-support` | Same 9 entities and 17 facts | Same 9 entities and 17 facts | Same 9 entities and 17 facts |
| `arabic` | Same 7 entities and 10 facts | Same 7 entities and 10 facts | Same 7 entities and 10 facts |
| `customer-support`, bulk (`addEpisodeBulk`) | Same 15 entities and 20 facts | Same 15 entities and 20 facts | Same 15 entities and 20 facts |

"Same facts" means endpoints, relation name, text, valid and invalid dates and expiry. Every prompt and every
embedding is one upstream sent, and every entity summary is identical to upstream's, on all three drivers. Search
results for the one-episode-at-a-time runs match upstream's up to swaps of adjacent near-ties. In the bulk run, the
query "What plan is Acme Robotics on?" ranks the "Pro plan" entity first and two facts that match its words ("Alice
Chen is on the Pro plan.", "Bob Martinez says he is the new billing contact for our account.") into the top five,
where upstream had other Acme Robotics facts. These records lead the keyword (BM25) ranking in graphiti-java, which
ports graphiti-net's BM25 unchanged; upstream's Lucene ranks them lower. The stored embeddings, summaries and vector
ranking behind that query are identical to upstream's.

## Datasets

| Dataset | What it checks |
| --- | --- |
| `customer-support` | A plan change, a move, a person leaving: extraction, deduplication, invalidation |
| `arabic` | Arabic text, and one person written in both Arabic and Latin script (upstream merges them) |

## Recording again

Only needed when a dataset changes or the upstream baseline moves, and then in graphiti-net and graphiti-java
alike. It needs Neo4j 5.26, Python with `graphiti-core==0.31.2`, and an OpenAI key.

```bash
docker run -d --name neo4j -p 7687:7687 -e NEO4J_AUTH=neo4j/<dev password> neo4j:5.26
```

```bash
NEO4J_PASSWORD=<dev password> LLM_MODEL=gpt-5-mini EMBEDDING_MODEL=text-embedding-3-small EMBEDDING_DIM=1024 \
  python parity/python/run_upstream.py parity/datasets/customer-support.json \
  parity/recordings/customer-support.upstream.json --record parity/recordings/customer-support.recording.json
```

For the bulk recording, add `--bulk` and write to `<dataset>-bulk.upstream.json` and
`<dataset>-bulk.recording.json`.

The recordings were made with `gpt-5-mini` for both model sizes and `text-embedding-3-small` at 1,024 dimensions;
each recording file stores its settings.

## Differential tests

The dataset runs above check whole pipelines. The differential tests check single functions: they prove that a
ported function returns exactly what upstream's own function returns, on many more inputs than hand-written tests
cover.

`python/generate_differential_fixtures.py` imports the functions from `graphiti-core` 0.31.2, runs them on inputs
generated from fixed seeds, and writes the inputs and upstream's outputs to
`graphiti-core/src/test/resources/differential/*.json`. The `*DifferentialTest` classes in
`graphiti-core/src/test/java/com/tekthar/graphiti/maintenance` load each file, call the Java port with the same
inputs and compare. graphiti-java carries the fixtures its tests read (attribute, bulk, community, deduplication,
edge and temporal utilities); the script also writes the ones only graphiti-net reads.

To regenerate, with `graphiti-core==0.31.2` installed (no database or API key needed):

```bash
python -I parity/python/generate_differential_fixtures.py
mvn -B -pl graphiti-core test -Dtest='*Differential*'
```

The script checks the installed version and writes the same files on every run.

Graphiti's live-model evaluations (graph building and question answering on LongMemEval) are run in graphiti-net,
whose `parity/` folder holds their scripts and results.
