# Acceptance tests

[AbpAgent](https://github.com/tekthar/abp-agent), graphiti-net's first consumer, set its requirements in
[tekthar/graphiti-net#1](https://github.com/tekthar/graphiti-net/issues/1) and
[tekthar/graphiti-net#2](https://github.com/tekthar/graphiti-net/issues/2). graphiti-java ports graphiti-net's
acceptance tests for them, and runs every criterion on the Active Objects driver as well, since Jira and Confluence
plugins are graphiti-java's main target. This page maps each "done when" criterion, and each other requirement of #1,
to the test that checks it.

## How the tests work

The tests are in the test-only module [graphiti-tests](../graphiti-tests), package `com.tekthar.graphiti.acceptance`.
Each one:

- uses only the public API: `addEpisode`, `search`, `removeEpisode`, `getNodes()` and `getEdges()`;
- runs with a scripted model (`Fakes.ScriptedLlm`) that answers each prompt by name with fixed JSON for the episode
  text in the prompt. The library's own extraction, entity and fact deduplication, contradiction handling, temporal
  invalidation and summary code runs on those answers. The embedder (`Fakes.WordHashEmbedder`) is a deterministic
  bag-of-words hash;
- runs three times (a JUnit parameterized test over the drivers):
  - on `InMemoryGraphDriver`;
  - on `PostgresDriver`, in a schema of its own, dropped afterwards. It is skipped unless `GRAPHITI_TEST_POSTGRES`
    holds a reachable JDBC URL, such as `jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres`
    (PostgreSQL with pgvector);
  - on `ActiveObjectsGraphDriver`, over a real Active Objects `EntityManager` with the Atlassian plugin's name
    converters, on a fresh in-memory H2 database.

Run them with:

```bash
mvn -q -B install -DskipTests
GRAPHITI_TEST_POSTGRES='jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres' \
    mvn -B -pl graphiti-tests test
```

Status: **pass** means the test passes on that driver as of the commit that added this page. No library change was
needed to meet any criterion.

## #1: done when

| Criterion | Test | In memory | PostgreSQL | Active Objects |
| --- | --- | --- | --- | --- |
| A test adds episodes to two groups, filters one episode out, and gets back neither the fact that episode supports nor a summary built from it. | `Issue1Test.episodesInTwoGroupsWithOneFilteredOutReturnNeitherItsFactNorASummaryBuiltFromIt` | pass | pass | pass |
| After a strict removal, no text from the removed episode is left in any fact or summary. | `Issue1Test.afterAStrictRemovalNoTextFromTheRemovedEpisodeIsLeftInAnyFactOrSummary` | pass | pass | pass |
| Two concurrent adds to one group make one entity. | `Issue1Test.twoConcurrentAddsToOneGroupMakeOneEntity` (control: `Issue1Test.controlWithoutTheGroupLockTwoConcurrentAddsCanMakeTwoEntities`) | pass | pass | pass |
| A model call receives the episode's group id and metadata, and an `addEpisode` reports the tokens it used. | `Issue1Test.aModelCallReceivesTheEpisodesGroupIdAndMetadataAndAddEpisodeReportsItsTokens` | pass | pass | pass |
| An Arabic episode can be found by keyword search. | `Issue1Test.anArabicEpisodeCanBeFoundByKeywordSearch` | pass | pass | pass |

What each test shows:

- **Filtering.** The test adds two episodes to group A and one to group B, then searches both groups with an
  `EpisodeAccessFilter` that hides one of A's episodes. The hidden episode's fact doesn't come back, and neither do
  any entities whose summary was built from it: Alice, whose summary has the hidden fact appended, and Riverside
  Club. No communities come back while a filter is set. The other facts from both groups still come back. A control
  search without the filter returns the hidden fact and Alice's summary.
- **Strict removal.** The removed episode states two facts. A later episode restates one of them, so that fact lists
  both episodes and carries the removed episode's wording. After `removeEpisode(uuid, true)`:
  - no fact or entity name or summary contains the removed episode's words or facts;
  - the entity that only the removed episode mentioned is deleted;
  - Alice's and Carol's summaries are rebuilt from the remaining episodes only.

  The same test with `strict` set to `false` fails, as it should.
- **Concurrent adds.** The scripted model holds the first add inside entity extraction while the second add starts,
  so both calls are in flight at once. With the default group lock, the second waits, and the group ends with one
  Alice that both episodes mention. The control test passes `NoGroupLock.INSTANCE` and lets both adds into
  extraction together. It gets two Alices, so the one-entity result comes from the lock.
- **Call context and tokens.** Every LLM call in the add sees operation `add_episode`, the group id, the episode id
  and the episode's metadata in `GraphitiCallContext.current()`. The embedding calls see the group id.
  `AddEpisodeResults.getTokenUsage()` and `getTokenUsageByPrompt()` equal the tokens of that add's own calls. The
  test runs an earlier add on the same instance first, and its tokens aren't counted.
- **Arabic.** On PostgreSQL the group uses the `arabic` text search configuration. A keyword-only (BM25) search for
  `شركة النور` finds the fact, the entity and the episode. The in-process drivers (in memory, Active Objects) find
  them with their Lucene-style tokenizer.

## #1: other requirements

| Requirement | Test | In memory | PostgreSQL | Active Objects |
| --- | --- | --- | --- | --- |
| Entities never merge across groups. | `Issue1Test.entitiesNeverMergeAcrossGroups` | pass | pass | pass |
| One search names several groups at once; results carry their group id and episode ids. | `Issue1Test.oneSearchNamesSeveralGroupsAndResultsCarryTheirGroupIdAndEpisodeIds` | pass | pass | pass |
| Host data goes in episode metadata. | `Issue1Test.hostDataGoesInEpisodeMetadata` | pass | pass | pass |
| Cancellation is honoured between steps. | `Issue1Test.cancellationIsHonouredBetweenSteps` | pass | pass | pass |
| A budget hook can refuse a model call; the episode stays saved but unprocessed and can be processed later. | `Issue1Test.aBudgetHookCanRefuseAModelCallAndTheEpisodeStaysSavedUnprocessedAndCanBeProcessedLater` | pass | pass | pass |
| The schema takes a schema name and table prefix (graphiti-net: the EF Core `ModelBuilder` extension). | `PostgreSqlTest.theSchemaSqlTakesASchemaNameAndTablePrefix` | n/a (no tables) | pass | n/a (see note) |
| Keyword search language per group (PostgreSQL `arabic`). | `PostgreSqlTest.keywordSearchLanguageIsSetPerGroup` | n/a (one analyzer) | pass | n/a (one analyzer) |

Notes:

- **Groups.** The same text is added to two groups. The test checks that each group gets its own entities and its own
  fact, and that each fact lists only its own episode.
- **Several groups in one search.** A search names groups A and B, while a third group holds matching data. Each
  fact carries its group id and the id of the episode it came from (`EntityEdge.getEpisodes()`). With an access
  filter, each entity's episode ids are in `SearchResults.getNodeEpisodeUuids()`. Nothing from the third group comes
  back.
- **Cancellation.** The `CancellationToken` is cancelled while entity extraction is running. The future fails with
  `CancellationException`, no further model call is made, and nothing is saved.
- **Budget hook.** A `ModelCallGate` refuses the first call. The add fails with `ModelCallRefusedException`, which
  carries the episode's id, group and metadata. The episode is saved with its content but with no entities or facts.
  Once the gate allows calls again, `addEpisode` with `AddEpisodeRequest.Builder.uuid(exception.getEpisodeUuid())`
  processes the stored episode, and its fact can be searched.
- **Schema name and table prefix.** graphiti-java has no ORM, so graphiti-net's `ModelBuilder` criterion maps to
  `GraphitiSchemaSql`, the DDL a host runs from its own migration tool. The host runs
  `GraphitiSchemaSql.createSchema(options)` with a schema and the prefix `abp_graph_`; every graph table is created
  in that schema with the prefix, and the script names them so. A `PostgresDriver` with the same options then adds an
  episode that can be searched, and building indices again adds nothing unprefixed. On Active Objects the host owns
  table naming: the plugin's `AO_<hash>_` prefix is applied by Active Objects itself, and the tests use the
  Atlassian name converters to check the driver works under it.
- **Language per group.** One group uses `arabic` and another the default `simple`, and both get the same Arabic
  episode. A search for `الشركة` ("the company", with the article) finds the fact only in the `arabic` group, where
  stemming matches it to `شركة`. Each row stores its group's configuration.

## #2: done when

| Criterion | Test | In memory | PostgreSQL | Active Objects |
| --- | --- | --- | --- | --- |
| One test goes from episode text to a search result through real storage, with a fake model. It adds three episodes, one of which contradicts another, then finds the current fact and the fact that was closed. | `Issue2Test.episodeTextToSearchResultFindsTheCurrentFactAndTheClosedFact` | pass | pass | pass |
| The customer-support dataset runs through the port on recorded answers and is compared with upstream's result. | `com.tekthar.graphiti.parity.ParityRunTest.ingestionMatchesUpstreamOnRecordedAnswers("customer-support")` and the `...OnPostgresql...` and `...OnActiveObjects...` variants | pass | pass | pass |
| The Arabic dataset runs through parity, on recorded answers. | `ParityRunTest.ingestionMatchesUpstreamOnRecordedAnswers("arabic")` and the `...OnPostgresql...` and `...OnActiveObjects...` variants | pass | pass | pass |
| (also) The customer-support dataset ingested with one bulk call. | `ParityRunTest.bulkIngestionMatchesUpstreamOnRecordedAnswers("customer-support")` and the PostgreSQL and Active Objects variants | pass | pass | pass |

How the tests check these:

- **Episode to search result.** The three episodes are "Alice lives in Paris." (January), "Bob works at Acme."
  (March) and "Alice moved to London." (June). The scripted model reports that the London fact contradicts the Paris
  fact. The library's resolution and invalidation code then closes the Paris fact. `search` returns both facts:
  - London is current: valid from June, with no invalid or expired time;
  - Paris is closed: valid from January, invalid from June, expired;
  - both facts belong to one Alice entity.
- **Parity.** The replay feeds upstream's recorded model answers and embeddings through the whole pipeline. Every
  prompt and embedding must be one upstream made, the entity names must be the same, and every upstream fact must be
  in the graph with the same endpoints, relation, text, validity window and expiry. See
  [parity/README.md](../parity/README.md) for the method and the results.

## Also ported

`com.tekthar.graphiti.driver.postgresql.PostgresBulkIngestionTest` (graphiti-net's
`GraphitiNet.PostgreSql.Tests/PostgresBulkIngestionTests`) runs `addEpisodeBulk` end to end on PostgreSQL with canned
answers: two episodes that name the same entities and state duplicate facts give two entities, one fact listing both
episodes, four episodic edges, and a searchable graph. It passes.
