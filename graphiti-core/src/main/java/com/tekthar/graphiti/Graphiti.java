// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (Graphiti v0.31.2), by way of graphiti-net (Graphiti.cs,
// Graphiti.Ingestion.cs, Graphiti.Seams.cs).

package com.tekthar.graphiti;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.GatedCrossEncoderClient;
import com.tekthar.graphiti.crossencoder.OpenAIRerankerClient;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.embedder.GatedEmbedderClient;
import com.tekthar.graphiti.embedder.OpenAIEmbedder;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMUtils;
import com.tekthar.graphiti.llm.OpenAIClient;
import com.tekthar.graphiti.llm.ResponseModelSchema;
import com.tekthar.graphiti.llm.TokenUsageTracker;
import com.tekthar.graphiti.maintenance.BulkUtils;
import com.tekthar.graphiti.maintenance.CommunityOperations;
import com.tekthar.graphiti.maintenance.DedupHelpers;
import com.tekthar.graphiti.maintenance.EdgeOperations;
import com.tekthar.graphiti.maintenance.EdgeTypeSignature;
import com.tekthar.graphiti.maintenance.EntityTypesUtils;
import com.tekthar.graphiti.maintenance.NodeOperations;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.namespaces.EdgeNamespace;
import com.tekthar.graphiti.namespaces.NodeNamespace;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.prompts.PromptLibrary;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.SagaSummary;
import com.tekthar.graphiti.search.SearchConfig;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import com.tekthar.graphiti.search.SearchDefaults;
import com.tekthar.graphiti.search.SearchEngine;
import com.tekthar.graphiti.search.SearchFilters;
import com.tekthar.graphiti.search.SearchResults;
import com.tekthar.graphiti.search.SearchUtils;
import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.Futures;
import com.tekthar.graphiti.utils.TextUtils;
import com.tekthar.graphiti.utils.Validation;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The entry point: adds episodes to a temporal knowledge graph and searches it. Upstream's {@code Graphiti} class, by
 * way of graphiti-net, with Java naming ({@code add_episode} is {@link #addEpisode}).
 *
 * <h2>Asynchronous API</h2>
 *
 * <p>Every public operation returns a {@link CompletableFuture}; call {@code join()} to wait. The operation's body is
 * blocking (driver, LLM and embedder calls block) and runs on the instance's executor ({@link Builder#executor}, by
 * default {@link Concurrency#getExecutor()}). Each operation:
 * <ul>
 * <li>takes an optional {@link CancellationToken} as its last argument. Cancelling it, or cancelling the returned
 * future, stops the operation between pipeline steps (and interrupts waits that honour the token, such as a group
 * lock wait or an HTTP call);</li>
 * <li>completes exceptionally with the exception the operation threw ({@link IllegalArgumentException},
 * {@link GroupIdValidationException}, {@link ModelCallRefusedException} and so on): {@code join()} wraps it in a
 * {@link java.util.concurrent.CompletionException}, {@code get()} in an
 * {@link java.util.concurrent.ExecutionException}, with the original as the cause. Nothing is thrown synchronously;
 * argument errors surface through the future too;</li>
 * <li>runs in its own {@link GraphitiCallContext} (operation name, group, episode, token usage, model call gate), seen
 * by model calls and hosts' gates.</li>
 * </ul>
 *
 * <p>Add episodes of one group one after another: each reads the graph the previous one wrote. By default graphiti-java
 * enforces this within the JVM (see {@link GroupLock}).
 *
 * <p>Close the instance ({@link #close()}) to close the driver.
 *
 * <pre>{@code
 * try (Graphiti graphiti = Graphiti.builder(driver).llmClient(llm).embedder(embedder).crossEncoder(reranker).build()) {
 *     graphiti.addEpisode(AddEpisodeRequest.builder("chat-1", text, "support chat", OffsetDateTime.now())
 *             .groupId("project-a")
 *             .build()).join();
 *     List<EntityEdge> facts = graphiti.search("Who manages Bob?",
 *             SearchOptions.builder().groupIds(List.of("project-a")).build()).join();
 * }
 * }</pre>
 */
public final class Graphiti implements AutoCloseable {
    /** Upstream {@code EPISODE_WINDOW_LEN}: previous episodes {@link #retrieveEpisodes} returns by default. */
    public static final int EPISODE_WINDOW_LEN = 3;

    /** Upstream {@code SAGA_SUMMARY_MAX_EPISODE_CHARS}: characters of episode text one saga summary run packs. */
    public static final int SAGA_SUMMARY_MAX_EPISODE_CHARS = 100_000;

    /** Upstream {@code SAGA_SUMMARY_MAX_PROMPT_BYTES}: the UTF-8 size cap of a saga summary prompt. */
    public static final int SAGA_SUMMARY_MAX_PROMPT_BYTES = 128 * 1024;

    /** Upstream {@code MAX_SAGA_EPISODES_FOR_SUMMARY}: episodes one saga summary run fetches. */
    public static final int MAX_SAGA_EPISODES_FOR_SUMMARY = 20;

    /** Upstream {@code SUMMARY_REBUILD_BATCH_SIZE}: episodes per LLM call when {@link #removeEpisode} rebuilds a
     * summary. */
    public static final int SUMMARY_REBUILD_BATCH_SIZE = 10;

    /** Upstream {@code SAGA_SUMMARY_MAX_TOKENS}: output tokens requested for a saga summary. */
    public static final int SAGA_SUMMARY_MAX_TOKENS = 8192;

    private static final String SAGA_SUMMARY_SCHEMA_WRAPPER =
            "\n\nRespond with a JSON object in the following format:\n\n";

    private final GraphDriver driver;
    private final LLMClient llmClient;
    private final EmbedderClient embedder;
    private final CrossEncoderClient crossEncoder;
    private final PromptLibrary promptLibrary;
    private final GraphitiClients clients;
    private final boolean storeRawEpisodeContent;
    private final Integer maxCoroutines;
    private final GroupLock groupLock;
    private final ModelCallGate modelCallGate;
    private final Logger logger;
    private final Executor configuredExecutor;
    private final NodeNamespace nodes;
    private final EdgeNamespace edges;

    // Upstream's module-level budgets, which its tests monkeypatch; tests here change them per instance.
    private volatile int sagaSummaryEpisodeCharBudget = SAGA_SUMMARY_MAX_EPISODE_CHARS;
    private volatile int sagaSummaryPromptByteBudget = SAGA_SUMMARY_MAX_PROMPT_BYTES;
    private volatile int summaryRebuildBatch = SUMMARY_REBUILD_BATCH_SIZE;

    private Graphiti(Builder b) {
        this.driver = Objects.requireNonNull(b.driver, "graphDriver");
        this.storeRawEpisodeContent = b.storeRawEpisodeContent;
        this.maxCoroutines = b.maxCoroutines;
        this.llmClient = b.llmClient != null ? b.llmClient : new OpenAIClient();
        this.embedder = b.embedder != null ? b.embedder : new OpenAIEmbedder();
        this.crossEncoder = b.crossEncoder != null ? b.crossEncoder : new OpenAIRerankerClient();
        this.promptLibrary = b.promptLibrary != null ? b.promptLibrary : PromptLibrary.DEFAULT;
        this.groupLock = b.groupLock != null ? b.groupLock : InProcessGroupLock.SHARED;
        this.modelCallGate = b.modelCallGate;
        this.logger = b.logger != null ? b.logger : LoggerFactory.getLogger(Graphiti.class);
        this.configuredExecutor = b.executor;

        this.clients = GraphitiClients.builder()
                .driver(driver)
                .llmClient(llmClient)
                .embedder(modelCallGate == null ? embedder : new GatedEmbedderClient(embedder))
                .crossEncoder(modelCallGate == null ? crossEncoder : new GatedCrossEncoderClient(crossEncoder))
                .promptLibrary(promptLibrary)
                .promptRoutes(b.promptRoutes)
                .maxCoroutines(maxCoroutines)
                .logger(logger)
                .build();

        Executor dispatch = command -> executor().execute(command);
        this.nodes = new NodeNamespace(driver, clients.getEmbedder(), dispatch);
        this.edges = new EdgeNamespace(driver, clients.getEmbedder(), dispatch);
    }

    /**
     * Creates a Graphiti instance with the OpenAI embedder and reranker ({@link OpenAIEmbedder},
     * {@link OpenAIRerankerClient}; they read {@code OPENAI_API_KEY}) and every other option at its default.
     *
     * @param graphDriver storage
     * @param llmClient the LLM; {@code null} means {@link OpenAIClient}
     */
    public Graphiti(GraphDriver graphDriver, LLMClient llmClient) {
        this(builder(graphDriver).llmClient(llmClient));
    }

    /**
     * Creates a Graphiti instance with every option at its default (OpenAI LLM, embedder and reranker).
     *
     * @param graphDriver storage
     */
    public Graphiti(GraphDriver graphDriver) {
        this(builder(graphDriver));
    }

    /**
     * Starts a Graphiti instance (upstream's {@code Graphiti(...)} constructor). The graph driver is required, since
     * graphiti-java has no default database (use {@link InMemoryGraphDriver} for demos and tests).
     *
     * @param graphDriver storage
     */
    public static Builder builder(GraphDriver graphDriver) {
        Builder b = new Builder();
        b.driver = graphDriver;
        return b;
    }

    /**
     * Creates a Graphiti instance over a new {@link InMemoryGraphDriver}: nothing to install, for demos, tests and small
     * apps (graphiti-net's {@code CreateInMemory}).
     *
     * @param llmClient the LLM; {@code null} means {@link OpenAIClient}
     * @param embedder the embedder; {@code null} means {@link OpenAIEmbedder}
     * @param crossEncoder the reranker; {@code null} means {@link OpenAIRerankerClient}
     */
    public static Graphiti createInMemory(LLMClient llmClient, EmbedderClient embedder,
            CrossEncoderClient crossEncoder) {
        return builder(new InMemoryGraphDriver()).llmClient(llmClient).embedder(embedder).crossEncoder(crossEncoder)
                .build();
    }

    /**
     * The default group id for a storage provider (upstream {@code get_default_group_id}): {@code _} for FalkorDB,
     * empty for everything else.
     *
     * @param provider the driver's {@link GraphDriver#getProvider()}
     */
    public static String getDefaultGroupId(String provider) {
        return "falkordb".equals(provider) ? "_" : "";
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Properties
    // ----------------------------------------------------------------------------------------------------------------

    /** Storage (upstream {@code driver}). */
    public GraphDriver getDriver() {
        return driver;
    }

    /** The default LLM (upstream {@code llm_client}). */
    public LLMClient getLlmClient() {
        return llmClient;
    }

    /** The embedder (upstream {@code embedder}). */
    public EmbedderClient getEmbedder() {
        return embedder;
    }

    /** The reranker (upstream {@code cross_encoder}). */
    public CrossEncoderClient getCrossEncoder() {
        return crossEncoder;
    }

    /** The prompts in use (upstream {@code prompt_library}). */
    public PromptLibrary getPromptLibrary() {
        return promptLibrary;
    }

    /**
     * The services bundle the pipeline uses (upstream {@code clients}). With a model call gate, its embedder and
     * cross-encoder are gate-checking wrappers around {@link #getEmbedder()} and {@link #getCrossEncoder()}.
     */
    public GraphitiClients getClients() {
        return clients;
    }

    /** Whether episode text is kept after processing (upstream {@code store_raw_episode_content}). */
    public boolean isStoreRawEpisodeContent() {
        return storeRawEpisodeContent;
    }

    /** The concurrency cap per gather (upstream {@code max_coroutines}), or {@code null} for the default. */
    public Integer getMaxCoroutines() {
        return maxCoroutines;
    }

    /**
     * The LLM client's token usage per prompt (upstream {@code token_tracker}). Shared by every call; see
     * {@link AddEpisodeResults#getTokenUsage()} for one call's usage.
     */
    public TokenUsageTracker getTokenTracker() {
        return llmClient.getTokenTracker();
    }

    /** Node storage operations (upstream {@code graphiti.nodes}). */
    public NodeNamespace getNodes() {
        return nodes;
    }

    /** Edge storage operations (upstream {@code graphiti.edges}). */
    public EdgeNamespace getEdges() {
        return edges;
    }

    /** The per-group write lock. A graphiti-net addition. */
    public GroupLock getGroupLock() {
        return groupLock;
    }

    /** The model call gate, or {@code null}. A graphiti-net addition. */
    public ModelCallGate getModelCallGate() {
        return modelCallGate;
    }

    /** Where the instance logs. */
    public Logger getLogger() {
        return logger;
    }

    /** Where operations run: the configured executor, or {@link Concurrency#getExecutor()}. */
    public Executor getExecutor() {
        return executor();
    }

    void setSagaSummaryEpisodeCharBudget(int value) {
        this.sagaSummaryEpisodeCharBudget = value;
    }

    void setSagaSummaryPromptByteBudget(int value) {
        this.sagaSummaryPromptByteBudget = value;
    }

    void setSummaryRebuildBatch(int value) {
        this.summaryRebuildBatch = value;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Lifecycle and simple operations
    // ----------------------------------------------------------------------------------------------------------------

    /** Closes the driver (upstream {@code close}). */
    @Override
    public void close() {
        driver.close();
    }

    /** Creates the storage schema and indexes (upstream {@code build_indices_and_constraints}). */
    public CompletableFuture<Void> buildIndicesAndConstraints() {
        return buildIndicesAndConstraints(false, null);
    }

    /**
     * Creates the storage schema and indexes (upstream {@code build_indices_and_constraints}).
     *
     * @param deleteExisting drop existing indexes (and, for some drivers, data) first
     */
    public CompletableFuture<Void> buildIndicesAndConstraints(boolean deleteExisting) {
        return buildIndicesAndConstraints(deleteExisting, null);
    }

    /** As {@link #buildIndicesAndConstraints(boolean)}, with a cancellation token. */
    public CompletableFuture<Void> buildIndicesAndConstraints(boolean deleteExisting,
            CancellationToken cancellationToken) {
        return run(cancellationToken, token -> driver.graphOps().buildIndicesAndConstraints(deleteExisting));
    }

    /**
     * The {@link #EPISODE_WINDOW_LEN} most recent episodes of any group at or before {@code referenceTime}, oldest
     * first (upstream {@code retrieve_episodes}).
     */
    public CompletableFuture<List<EpisodicNode>> retrieveEpisodes(OffsetDateTime referenceTime) {
        return supply(null, token -> {
            Objects.requireNonNull(referenceTime, "referenceTime");
            return retrieveEpisodesWithDriver(referenceTime, EPISODE_WINDOW_LEN, null, null, null, driver);
        });
    }

    /** The most recent episodes at or before a time, oldest first (upstream {@code retrieve_episodes}). */
    public CompletableFuture<List<EpisodicNode>> retrieveEpisodes(RetrieveEpisodesRequest request) {
        return retrieveEpisodes(request, null);
    }

    /** As {@link #retrieveEpisodes(RetrieveEpisodesRequest)}, with a cancellation token. */
    public CompletableFuture<List<EpisodicNode>> retrieveEpisodes(RetrieveEpisodesRequest request,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Objects.requireNonNull(request, "request");
            return retrieveEpisodesWithDriver(request.getReferenceTime(), request.getLastN(), request.getGroupIds(),
                    request.getSource(), request.getSaga(), driver);
        });
    }

    /**
     * Clears the whole graph: every node and edge of every group. Upstream's {@code clear_data}. Waits for the write
     * lock of every group that holds entities.
     */
    public CompletableFuture<Void> clearData() {
        return clearData(null, null);
    }

    /**
     * Clears the graph: every node and edge in the groups (episodes, entities, facts, mentions, sagas, communities and
     * the links between them). This is how to delete a whole group. Upstream's {@code clear_data} (a module function
     * there). Waits for each group's write lock.
     *
     * @param groupIds the groups; {@code null} clears everything, an empty list nothing
     */
    public CompletableFuture<Void> clearData(List<String> groupIds) {
        return clearData(groupIds, null);
    }

    /** As {@link #clearData(List)}, with a cancellation token. */
    public CompletableFuture<Void> clearData(List<String> groupIds, CancellationToken cancellationToken) {
        return run(cancellationToken, token -> {
            Validation.validateGroupIds(groupIds);
            // Clearing the whole graph waits for every group that holds data, so it can't race a running write.
            List<String> lockedGroups = groupIds != null ? groupIds : driver.graphOps().getEntityGroupIds();
            try (GroupLock.Handle locks = acquireGroupLocks(lockedGroups, token)) {
                driver.graphOps().clearData(groupIds);
            }
        });
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Search
    // ----------------------------------------------------------------------------------------------------------------

    /** Hybrid search for facts in every group (upstream {@code search}), with the default options. */
    public CompletableFuture<List<EntityEdge>> search(String query) {
        return search(query, SearchOptions.DEFAULT, null);
    }

    /**
     * Hybrid search for facts (upstream {@code search}): full-text and similarity search fused with RRF, or reranked
     * by distance to {@link SearchOptions#getCenterNodeUuid()} when given. Upstream sets the limit on its shared recipe
     * object, which leaks into later searches; here each call uses a fresh copy.
     *
     * @return the facts, best first
     */
    public CompletableFuture<List<EntityEdge>> search(String query, SearchOptions options) {
        return search(query, options, null);
    }

    /** As {@link #search(String, SearchOptions)}, with a cancellation token. */
    public CompletableFuture<List<EntityEdge>> search(String query, SearchOptions options,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            SearchOptions o = options != null ? options : SearchOptions.DEFAULT;
            SearchConfig recipe = o.getCenterNodeUuid() == null ? SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF
                    : SearchConfigRecipes.EDGE_HYBRID_SEARCH_NODE_DISTANCE;
            SearchConfig config = recipe.toBuilder().limit(o.getNumResults()).build();
            return searchCore(query, config, o.getGroupIds(), o.getCenterNodeUuid(), null, o.getSearchFilter(), null,
                    o, token).getEdges();
        });
    }

    /**
     * Configurable search over facts, entities, episodes and communities in every group (upstream {@code search_}).
     *
     * @param config what to search and how; see {@link SearchConfigRecipes}
     */
    public CompletableFuture<SearchResults> search(String query, SearchConfig config) {
        return search(query, config, AdvancedSearchOptions.DEFAULT, null);
    }

    /**
     * Configurable search over facts, entities, episodes and communities (upstream {@code search_}). Same as
     * {@link #searchAdvanced(String, SearchConfig, AdvancedSearchOptions)} with a required config.
     *
     * @param config what to search and how; see {@link SearchConfigRecipes}
     * @param options groups, centre node, filters and so on; {@code null} for none
     * @return the results per scope, best first, with their reranker scores
     */
    public CompletableFuture<SearchResults> search(String query, SearchConfig config, AdvancedSearchOptions options) {
        return search(query, config, options, null);
    }

    /** As {@link #search(String, SearchConfig, AdvancedSearchOptions)}, with a cancellation token. */
    public CompletableFuture<SearchResults> search(String query, SearchConfig config, AdvancedSearchOptions options,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Objects.requireNonNull(config, "config");
            return advancedSearch(query, config, options, token);
        });
    }

    /**
     * Configurable search (upstream {@code search_}) with upstream's default config,
     * {@link SearchConfigRecipes#COMBINED_HYBRID_SEARCH_CROSS_ENCODER}, in every group.
     */
    public CompletableFuture<SearchResults> searchAdvanced(String query) {
        return searchAdvanced(query, null, null, null);
    }

    /**
     * Configurable search (upstream {@code search_}).
     *
     * @param config what to search and how; {@code null} means
     *     {@link SearchConfigRecipes#COMBINED_HYBRID_SEARCH_CROSS_ENCODER}
     * @param options groups, centre node, filters and so on; {@code null} for none
     */
    public CompletableFuture<SearchResults> searchAdvanced(String query, SearchConfig config,
            AdvancedSearchOptions options) {
        return searchAdvanced(query, config, options, null);
    }

    /** As {@link #searchAdvanced(String, SearchConfig, AdvancedSearchOptions)}, with a cancellation token. */
    public CompletableFuture<SearchResults> searchAdvanced(String query, SearchConfig config,
            AdvancedSearchOptions options, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> advancedSearch(query,
                config != null ? config : SearchConfigRecipes.COMBINED_HYBRID_SEARCH_CROSS_ENCODER, options, token));
    }

    /**
     * The facts and mentioned entities of these episodes (upstream {@code get_nodes_and_edges_by_episode}).
     *
     * @return results with {@link SearchResults#getEdges()} and {@link SearchResults#getNodes()} set
     */
    public CompletableFuture<SearchResults> getNodesAndEdgesByEpisode(List<String> episodeUuids) {
        return getNodesAndEdgesByEpisode(episodeUuids, null);
    }

    /** As {@link #getNodesAndEdgesByEpisode(List)}, with a cancellation token. */
    public CompletableFuture<SearchResults> getNodesAndEdgesByEpisode(List<String> episodeUuids,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Objects.requireNonNull(episodeUuids, "episodeUuids");
            List<EpisodicNode> episodes = driver.episodeNodeOps().getByUuids(episodeUuids);
            List<Supplier<List<EntityEdge>>> lookups = new ArrayList<>();
            for (EpisodicNode episode : episodes) {
                lookups.add(() -> driver.entityEdgeOps().getByUuids(episode.getEntityEdges()));
            }
            List<List<EntityEdge>> edgesList = Concurrency.semaphoreGather(lookups, maxCoroutines, token);
            List<EntityEdge> allEdges = new ArrayList<>();
            for (List<EntityEdge> list : edgesList) {
                allEdges.addAll(list);
            }
            List<EntityNode> mentioned = SearchUtils.getMentionedNodes(driver, episodes);
            return SearchResults.builder().edges(allEdges).nodes(mentioned).build();
        });
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Communities and sagas
    // ----------------------------------------------------------------------------------------------------------------

    /** Clusters the entities of the whole graph into communities (upstream {@code build_communities}). */
    public CompletableFuture<BuildCommunitiesResults> buildCommunities() {
        return buildCommunities(null, null);
    }

    /**
     * Clusters the entities into communities and summarises each (upstream {@code build_communities}). Existing
     * communities of the groups are removed first.
     *
     * @param groupIds the groups; {@code null} means the whole graph
     * @return the communities and their membership edges, saved
     */
    public CompletableFuture<BuildCommunitiesResults> buildCommunities(List<String> groupIds) {
        return buildCommunities(groupIds, null);
    }

    /** As {@link #buildCommunities(List)}, with a cancellation token. */
    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    public CompletableFuture<BuildCommunitiesResults> buildCommunities(List<String> groupIds,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Validation.validateGroupIds(groupIds);
            // graphiti-net: a write like the others, so it cannot save summaries of text a concurrent strict removal
            // is erasing. Without group ids, the groups that hold entities now are locked.
            List<String> lockedGroups = groupIds != null ? groupIds : driver.graphOps().getEntityGroupIds();
            try (GroupLock.Handle locks = acquireGroupLocks(lockedGroups, token);
                    GraphitiCallContext.Scope scope = beginOperation("build_communities",
                            groupIds != null && groupIds.size() == 1 ? groupIds.get(0) : null, null, null)) {
                CommunityOperations.removeCommunities(driver, groupIds);

                CommunityOperations.Communities built =
                        CommunityOperations.buildCommunities(clients, groupIds, maxCoroutines, token);
                List<CommunityNode> communityNodes = built.getCommunities();
                List<CommunityEdge> communityEdges = built.getEdges();

                List<Runnable> embeds = new ArrayList<>();
                for (CommunityNode node : communityNodes) {
                    embeds.add(() -> node.setNameEmbedding(
                            LLMUtils.generateEmbedding(clients.getEmbedder(), node.getName(), token)));
                }
                Concurrency.semaphoreGatherRun(embeds, maxCoroutines, token);

                List<Runnable> nodeSaves = new ArrayList<>();
                for (CommunityNode node : communityNodes) {
                    nodeSaves.add(() -> driver.communityNodeOps().save(node));
                }
                Concurrency.semaphoreGatherRun(nodeSaves, maxCoroutines, token);
                List<Runnable> edgeSaves = new ArrayList<>();
                for (CommunityEdge edge : communityEdges) {
                    edgeSaves.add(() -> driver.communityEdgeOps().save(edge));
                }
                Concurrency.semaphoreGatherRun(edgeSaves, maxCoroutines, token);

                return new BuildCommunitiesResults(communityNodes, communityEdges);
            }
        });
    }

    /** Incrementally summarises a saga (upstream {@code summarize_saga}); see {@link #summarizeSaga(String,
     * CancellationToken)}. */
    public CompletableFuture<SagaNode> summarizeSaga(String sagaId) {
        return summarizeSaga(sagaId, null);
    }

    /**
     * Incrementally summarises a saga from the episodes added since its last summary (upstream
     * {@code summarize_saga}).
     *
     * <p>{@link SagaNode#getLastSummarizedAt()} is the ingestion-time watermark: the next run picks up episodes created
     * after it. It advances only through the episodes actually sent to the LLM, so episodes left out by the size
     * budgets are summarised on a later run. {@link SagaNode#getLastSummarizedEpisodeValidAt()} is the event-time
     * watermark: the latest episode reference time the summary covers.
     *
     * <p>One run fetches at most {@link #MAX_SAGA_EPISODES_FOR_SUMMARY} episodes, packs at most
     * {@link #SAGA_SUMMARY_MAX_EPISODE_CHARS} characters of them, oldest first, and drops the newest until the prompt is
     * under {@link #SAGA_SUMMARY_MAX_PROMPT_BYTES}.
     *
     * @param sagaId the saga's id
     * @return the saga, saved with its new summary (unchanged if there was nothing new). Fails with
     *     {@link NodeNotFoundException} when no saga has this id.
     */
    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    public CompletableFuture<SagaNode> summarizeSaga(String sagaId, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Objects.requireNonNull(sagaId, "sagaId");
            SagaNode found = driver.sagaNodeOps().getByUuid(sagaId);
            // graphiti-net: hold the group's lock, so a concurrent episode cannot lose its saga pointers to this save,
            // and a strict removal cannot be undone by a summary of the removed episode. Read again under the lock.
            try (GroupLock.Handle lock = groupLock.acquire(found.getGroupId(), token)) {
                SagaNode saga = driver.sagaNodeOps().getByUuid(sagaId);
                try (GraphitiCallContext.Scope scope = beginOperation("summarize_saga", saga.getGroupId(), null,
                        null)) {
                    return summarizeSagaLocked(saga, token);
                }
            }
        });
    }

    private SagaNode summarizeSagaLocked(SagaNode saga, CancellationToken token) {
        String sagaId = saga.getUuid();
        OffsetDateTime since = saga.getLastSummarizedAt();
        String existingSummary = TextUtils.truncateAtSentence(saga.getSummary() == null ? "" : saga.getSummary(),
                TextUtils.SAGA_SUMMARY_MAX_CHARS);

        List<SagaEpisodeContent> episodesData = sagaGetEpisodeContents(sagaId, since, MAX_SAGA_EPISODES_FOR_SUMMARY);

        if (episodesData.isEmpty()) {
            saga.setSummaryEpisodesFetched(0);
            saga.setSummaryEpisodesSelected(0);
            saga.setSummaryEpisodesSkipped(0);
            saga.setSummarySelectedEpisodeBytes(0);
            logger.info("No new episodes found for saga {}, skipping summary", sagaId);
            return saga;
        }

        int totalEpisodeCount = episodesData.size();
        SagaEpisodeSelection selection = selectSagaSummaryEpisodes(episodesData, sagaSummaryEpisodeCharBudget);
        List<SagaEpisodeContent> episodes = new ArrayList<>(selection.getSelected());
        saga.setSummaryEpisodesFetched(totalEpisodeCount);
        saga.setSummaryEpisodesSelected(episodes.size());
        saga.setSummaryEpisodesSkipped(totalEpisodeCount - episodes.size());
        saga.setSummarySelectedEpisodeBytes(selection.getSelectedBytes());
        if (episodes.isEmpty()) {
            logger.info("No saga episode content fit the summary byte budget for saga {}", sagaId);
            return saga;
        }

        int schemaReserve = utf8Length(SAGA_SUMMARY_SCHEMA_WRAPPER)
                + utf8Length(ResponseModelSchema.serialize(SagaSummary.class));
        while (!episodes.isEmpty()) {
            List<Message> messages = clients.getPromptLibrary()
                    .build(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, sagaPromptContext(saga, existingSummary,
                            episodes))
                    .asMessages();
            int promptBytes = schemaReserve;
            for (Message message : messages) {
                promptBytes += utf8Length(message.getContent());
            }
            if (promptBytes <= sagaSummaryPromptByteBudget) {
                break;
            }

            if (episodes.size() == 1) {
                SagaEpisodeContent only = episodes.get(0);
                int over = promptBytes - sagaSummaryPromptByteBudget;
                String truncated = TextUtils.truncateUtf8ToBytes(only.getContent(),
                        Math.max(0, utf8Length(only.getContent()) - over));
                episodes = new ArrayList<>();
                if (!truncated.isEmpty()) {
                    episodes.add(only.withContent(truncated));
                }
                break;
            }

            episodes.remove(episodes.size() - 1);
        }

        saga.setSummaryEpisodesSelected(episodes.size());
        saga.setSummaryEpisodesSkipped(totalEpisodeCount - episodes.size());
        int selectedBytes = 0;
        for (SagaEpisodeContent episode : episodes) {
            selectedBytes += utf8Length(episode.getContent());
        }
        saga.setSummarySelectedEpisodeBytes(selectedBytes);
        if (episodes.isEmpty()) {
            logger.info("No saga episode content fit the summary byte budget for saga {}", sagaId);
            return saga;
        }

        JsonNode response = clients.completePrompt(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA,
                sagaPromptContext(saga, existingSummary, episodes), SagaSummary.class, null, null,
                SAGA_SUMMARY_MAX_TOKENS, false, token);

        String summary = "";
        if (response != null && response.isObject()) {
            JsonNode value = response.get("summary");
            if (value != null && value.isTextual()) {
                summary = value.asText();
            }
        }
        if (summary.length() > TextUtils.SAGA_SUMMARY_MAX_CHARS) {
            summary = TextUtils.truncateAtSentence(summary, TextUtils.SAGA_SUMMARY_MAX_CHARS);
        }

        saga.setSummary(summary);
        OffsetDateTime lastCreated = null;
        OffsetDateTime validWatermark = null;
        for (SagaEpisodeContent episode : episodes) {
            if (lastCreated == null || episode.getCreatedAt().isAfter(lastCreated)) {
                lastCreated = episode.getCreatedAt();
            }
            if (episode.getValidAt() != null
                    && (validWatermark == null || episode.getValidAt().isAfter(validWatermark))) {
                validWatermark = episode.getValidAt();
            }
        }
        saga.setLastSummarizedAt(lastCreated);
        if (validWatermark != null && (saga.getLastSummarizedEpisodeValidAt() == null
                || validWatermark.isAfter(saga.getLastSummarizedEpisodeValidAt()))) {
            saga.setLastSummarizedEpisodeValidAt(validWatermark);
        }

        driver.sagaNodeOps().save(saga);
        logger.info("Updated summary for saga {}", sagaId);
        return saga;
    }

    private static Map<String, Object> sagaPromptContext(SagaNode saga, String existingSummary,
            List<SagaEpisodeContent> chosen) {
        List<SagaEpisodeContent> ordered = new ArrayList<>(chosen);
        ordered.sort(Comparator
                .comparing((SagaEpisodeContent e) -> e.getValidAt() != null ? e.getValidAt() : e.getCreatedAt(),
                        OffsetDateTime.timeLineOrder())
                .thenComparing(SagaEpisodeContent::getCreatedAt, OffsetDateTime.timeLineOrder()));
        List<String> contents = new ArrayList<>();
        for (SagaEpisodeContent episode : ordered) {
            contents.add(episode.getContent());
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("saga_name", saga.getName());
        context.put("existing_summary", existingSummary);
        context.put("episodes", contents);
        return context;
    }

    /**
     * Picks a contiguous, oldest-first batch of saga episodes within a character budget (upstream
     * {@code select_saga_summary_episodes}). If the oldest episode alone is over the budget, it is cut to the budget
     * rather than skipped. Characters are UTF-16 code units, as graphiti-net counts them.
     *
     * @param episodesData the episodes, oldest first by ingestion
     * @param maxEpisodeChars the budget; upstream's default is {@link #SAGA_SUMMARY_MAX_EPISODE_CHARS}
     * @return the selected episodes, their UTF-8 size, and whether any were left out or cut
     */
    public static SagaEpisodeSelection selectSagaSummaryEpisodes(List<SagaEpisodeContent> episodesData,
            int maxEpisodeChars) {
        Objects.requireNonNull(episodesData, "episodesData");
        List<SagaEpisodeContent> selected = new ArrayList<>();
        int selectedChars = 0;
        boolean dropped = false;

        for (SagaEpisodeContent episode : episodesData) {
            int contentChars = episode.getContent().length();
            if (selectedChars + contentChars <= maxEpisodeChars) {
                selected.add(episode);
                selectedChars += contentChars;
                continue;
            }

            if (selected.isEmpty()) {
                String truncated = episode.getContent().substring(0,
                        Math.max(0, Math.min(maxEpisodeChars, episode.getContent().length())));
                if (!truncated.isEmpty()) {
                    selected.add(episode.withContent(truncated));
                }
            }

            dropped = true;
            break;
        }

        int selectedBytes = 0;
        for (SagaEpisodeContent episode : selected) {
            selectedBytes += utf8Length(episode.getContent());
        }
        return new SagaEpisodeSelection(selected, selectedBytes, dropped);
    }

    /** {@link #selectSagaSummaryEpisodes(List, int)} with upstream's default budget. */
    public static SagaEpisodeSelection selectSagaSummaryEpisodes(List<SagaEpisodeContent> episodesData) {
        return selectSagaSummaryEpisodes(episodesData, SAGA_SUMMARY_MAX_EPISODE_CHARS);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // add_episode
    // ----------------------------------------------------------------------------------------------------------------

    /** Processes one episode and merges it into the graph; see {@link #addEpisode(AddEpisodeRequest,
     * CancellationToken)}. */
    public CompletableFuture<AddEpisodeResults> addEpisode(AddEpisodeRequest request) {
        return addEpisode(request, null);
    }

    /**
     * Processes one episode and merges it into the graph (upstream {@code add_episode}): extracts entities and facts,
     * resolves them against the graph, dates and invalidates facts, updates entity summaries, and saves everything with
     * embeddings.
     *
     * <p>Run it in the background, such as in a queue, and add the episodes of one group one after another, waiting for
     * each. By default graphiti-java waits for any running write to the same group (see {@link GroupLock}).
     *
     * <p><b>Model call gate (graphiti-net addition).</b> When the instance has a {@link ModelCallGate}, a new episode is
     * saved before any model call, so if the gate refuses a call ({@link ModelCallRefusedException}) the episode stays
     * saved but unprocessed. Process it later by calling this method again with
     * {@link AddEpisodeRequest.Builder#uuid(String)} set to {@link ModelCallRefusedException#getEpisodeUuid()}: the
     * stored episode (its content, source and reference time) is used and the other content arguments are ignored, as
     * upstream. Without a gate, nothing is saved until the end, as upstream.
     *
     * <p>The future fails with {@link EntityTypeValidationException} (a custom entity type uses a protected attribute),
     * {@link IllegalArgumentException} (an excluded entity type is unknown, or the episode named by the uuid belongs to
     * another group), {@link GroupIdValidationException}, {@link NodeNotFoundException} (no episode has the uuid) or
     * {@link ModelCallRefusedException}.
     *
     * @return what was added or changed, with this call's token usage
     */
    public CompletableFuture<AddEpisodeResults> addEpisode(AddEpisodeRequest request,
            CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> addEpisodeBlocking(Objects.requireNonNull(request, "request"),
                token));
    }

    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    private AddEpisodeResults addEpisodeBlocking(AddEpisodeRequest r, CancellationToken token) {
        long start = System.nanoTime();
        OffsetDateTime now = DateTimeUtils.utcNow();
        Map<String, Class<?>> entityTypes = r.getEntityTypes();
        Map<String, Class<?>> edgeTypes = r.getEdgeTypes();

        EntityTypesUtils.validateEntityTypes(entityTypes);
        EntityTypesUtils.validateExcludedEntityTypes(r.getExcludedEntityTypes(), entityTypes);

        // graphiti-net: a stored episode is processed in its own group, so its lock is the one taken and no other
        // group's episodes become its context.
        String uuid = r.getUuid();
        String storedGroupId = uuid == null ? null : driver.episodeNodeOps().getByUuid(uuid).getGroupId();
        RequestScope scope = resolveRequestScope(r.getGroupId() != null ? r.getGroupId() : storedGroupId);
        String groupId = scope.getGroupId();
        GraphDriver scopedDriver = scope.getDriver();
        GraphitiClients scopedClients = scope.getClients();
        ensureEpisodeInGroup(uuid, storedGroupId, groupId);

        TokenUsageTracker usage = new TokenUsageTracker();
        try (GroupLock.Handle lock = groupLock.acquire(groupId, token);
                GraphitiCallContext.Scope operation = beginOperation("add_episode", groupId, usage, null);
                Span span = startSpan("add_episode")) {
            try {
                List<EpisodicNode> previousEpisodes = r.getPreviousEpisodeUuids() == null
                        ? retrieveEpisodesWithDriver(r.getReferenceTime(), SearchDefaults.RELEVANT_SCHEMA_LIMIT,
                                listOf(groupId), r.getSource(), null, scopedDriver)
                        : scopedDriver.episodeNodeOps().getByUuids(r.getPreviousEpisodeUuids());

                EpisodicNode episode;
                if (uuid != null) {
                    episode = scopedDriver.episodeNodeOps().getByUuid(uuid);
                    // Read again under the lock; a write may have changed it meanwhile.
                    ensureEpisodeInGroup(uuid, episode.getGroupId(), groupId);
                    // Reprocessing a stored episode: it must not be its own context (upstream would include it).
                    List<EpisodicNode> filtered = new ArrayList<>();
                    for (EpisodicNode previous : previousEpisodes) {
                        if (!previous.getUuid().equals(episode.getUuid())) {
                            filtered.add(previous);
                        }
                    }
                    previousEpisodes = filtered;
                } else {
                    episode = new EpisodicNode(r.getName(), groupId, r.getSource(), r.getSourceDescription(),
                            r.getEpisodeBody(), r.getReferenceTime());
                    episode.setCreatedAt(now);
                    episode.setEpisodeMetadata(r.getEpisodeMetadata());
                    if (modelCallGate != null) {
                        // graphiti-net addition: with a gate, keep the episode even if a model call is refused later.
                        scopedDriver.episodeNodeOps().save(episode);
                    }
                }

                try (GraphitiCallContext.Scope episodeScope = beginEpisode(episode)) {
                    token.throwIfCancellationRequested();
                    AddEpisodeResults results = processEpisode(r, episode, previousEpisodes, groupId, now,
                            scopedClients, usage, span, token);
                    double durationMs = (System.nanoTime() - start) / 1_000_000.0;
                    span.setAttribute("duration_ms", durationMs);
                    logger.info("Completed {} in {} ms", "add_episode", durationMs);
                    return results;
                }
            } catch (RuntimeException | Error e) {
                GraphitiTelemetry.recordError(span, e);
                throw e;
            }
        }
    }

    private AddEpisodeResults processEpisode(AddEpisodeRequest r, EpisodicNode episode,
            List<EpisodicNode> previousEpisodes, String groupId, OffsetDateTime now, GraphitiClients scopedClients,
            TokenUsageTracker usage, Span span, CancellationToken token) {
        Map<String, Class<?>> entityTypes = r.getEntityTypes();
        Map<String, Class<?>> edgeTypes = r.getEdgeTypes();
        Map<EdgeTypeSignature, List<String>> effectiveEdgeTypeMap =
                r.getEdgeTypeMap() != null && !r.getEdgeTypeMap().isEmpty() ? r.getEdgeTypeMap()
                        : defaultEdgeTypeMap(edgeTypes);
        List<EpisodicNode> episodes = listOf(episode);

        // Extract and resolve nodes.
        NodeOperations.ExtractedNodes extracted = NodeOperations.extractNodes(scopedClients, episodes,
                previousEpisodes, entityTypes, r.getExcludedEntityTypes(), r.getCustomExtractionInstructions(), token);
        token.throwIfCancellationRequested();

        NodeOperations.ResolvedNodes resolved = NodeOperations.resolveExtractedNodes(scopedClients,
                extracted.getNodes(), episode, previousEpisodes, entityTypes, null, null, token);
        List<EntityNode> nodeList = new ArrayList<>(resolved.getResolvedNodes());
        Map<String, String> uuidMap = new LinkedHashMap<>(resolved.getUuidMap());
        token.throwIfCancellationRequested();

        // Extract and resolve edges.
        EdgeOperations.ResolvedEdges resolvedEdges = extractAndResolveEdges(episodes, extracted.getNodes(),
                previousEpisodes, effectiveEdgeTypeMap, groupId, edgeTypes, nodeList, uuidMap, false,
                r.getCustomExtractionInstructions(), entityTypes, scopedClients, token);
        token.throwIfCancellationRequested();

        List<EntityEdge> entityEdges = new ArrayList<>(resolvedEdges.getResolvedEdges());
        entityEdges.addAll(resolvedEdges.getInvalidatedEdges());

        // Only new edges feed the summaries, so facts already in the graph are not repeated.
        List<EntityNode> hydratedNodes = NodeOperations.extractAttributesFromNodes(scopedClients, nodeList, episodes,
                previousEpisodes, entityTypes, null, resolvedEdges.getNewEdges(), false, false, false, token);
        token.throwIfCancellationRequested();

        ProcessedEpisode processed = processEpisodeData(episodes, hydratedNodes, entityEdges, now, groupId,
                r.getSaga(), r.getSagaPreviousEpisodeUuid(), extracted.getNodeEpisodeIndexMap(), scopedClients, token);

        List<CommunityNode> communities = new ArrayList<>();
        List<CommunityEdge> communityEdges = new ArrayList<>();
        if (r.isUpdateCommunities()) {
            // Upstream unpacks the gathered per-node tuples into two names, which only works for exactly two nodes;
            // here the per-node results are concatenated.
            List<Supplier<CommunityOperations.Communities>> updates = new ArrayList<>();
            for (EntityNode node : nodeList) {
                updates.add(() -> CommunityOperations.updateCommunity(scopedClients, node, token));
            }
            for (CommunityOperations.Communities update : Concurrency.semaphoreGather(updates, maxCoroutines, token)) {
                communities.addAll(update.getCommunities());
                communityEdges.addAll(update.getEdges());
            }
        }

        if (span.isRecording()) {
            span.setAttribute("episode.uuid", processed.episode.getUuid());
            span.setAttribute("episode.source", r.getSource().toStorageName());
            span.setAttribute("episode.reference_time", r.getReferenceTime().toString());
            span.setAttribute("group_id", groupId);
            span.setAttribute("node.count", hydratedNodes.size());
            span.setAttribute("edge.count", entityEdges.size());
            span.setAttribute("edge.invalidated_count", resolvedEdges.getInvalidatedEdges().size());
            span.setAttribute("previous_episodes.count", previousEpisodes.size());
            span.setAttribute("entity_types.count", entityTypes == null ? 0 : entityTypes.size());
            span.setAttribute("edge_types.count", edgeTypes == null ? 0 : edgeTypes.size());
            span.setAttribute("update_communities", r.isUpdateCommunities());
            span.setAttribute("communities.count", r.isUpdateCommunities() ? communities.size() : 0);
        }

        return new AddEpisodeResults(processed.episode, processed.episodicEdges, hydratedNodes, entityEdges,
                communities, communityEdges, usage.getTotalUsage(), usage.getUsage());
    }

    // ----------------------------------------------------------------------------------------------------------------
    // add_episode_bulk
    // ----------------------------------------------------------------------------------------------------------------

    /** Processes many episodes together; see {@link #addEpisodeBulk(AddEpisodeBulkRequest, CancellationToken)}. */
    public CompletableFuture<AddBulkEpisodeResults> addEpisodeBulk(AddEpisodeBulkRequest request) {
        return addEpisodeBulk(request, null);
    }

    /**
     * Processes many episodes together (upstream {@code add_episode_bulk}): extracts from all of them in parallel,
     * deduplicates within the batch, then resolves the batch against the graph in one pass. Much faster for backfills,
     * but episodes in one batch do not see each other's facts as context.
     *
     * <p>As upstream, bulk ingestion keeps episode content even when {@link #isStoreRawEpisodeContent()} is
     * {@code false}, does not update communities, and saves the episodes first. An episode given with a uuid that
     * belongs to another group fails the call with {@link IllegalArgumentException}.
     *
     * @return what was added or changed, with this call's token usage
     */
    public CompletableFuture<AddBulkEpisodeResults> addEpisodeBulk(AddEpisodeBulkRequest request,
            CancellationToken cancellationToken) {
        return supply(cancellationToken,
                token -> addEpisodeBulkBlocking(Objects.requireNonNull(request, "request"), token));
    }

    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    private AddBulkEpisodeResults addEpisodeBulkBlocking(AddEpisodeBulkRequest r, CancellationToken token) {
        try (Span span = startSpan("add_episode_bulk")) {
            span.setAttribute("episode.count", r.getEpisodes().size());
            try {
                long start = System.nanoTime();
                OffsetDateTime now = DateTimeUtils.utcNow();

                RequestScope scope = resolveRequestScope(r.getGroupId());
                String groupId = scope.getGroupId();
                GraphDriver scopedDriver = scope.getDriver();
                GraphitiClients scopedClients = scope.getClients();
                TokenUsageTracker usage = new TokenUsageTracker();
                try (GroupLock.Handle lock = groupLock.acquire(groupId, token);
                        GraphitiCallContext.Scope operation = beginOperation("add_episode_bulk", groupId, usage,
                                null)) {
                    AddBulkEpisodeResults results = addEpisodeBulkLocked(r, groupId, now, scopedDriver,
                            scopedClients, usage, token);
                    double durationMs = (System.nanoTime() - start) / 1_000_000.0;
                    span.setAttribute("group_id", groupId);
                    span.setAttribute("node.count", results.getNodes().size());
                    span.setAttribute("edge.count", results.getEdges().size());
                    span.setAttribute("duration_ms", durationMs);
                    logger.info("Completed {} in {} ms", "add_episode_bulk", durationMs);
                    return results;
                }
            } catch (RuntimeException | Error e) {
                GraphitiTelemetry.recordError(span, e);
                throw e;
            }
        }
    }

    private AddBulkEpisodeResults addEpisodeBulkLocked(AddEpisodeBulkRequest r, String groupId, OffsetDateTime now,
            GraphDriver scopedDriver, GraphitiClients scopedClients, TokenUsageTracker usage,
            CancellationToken token) {
        Map<String, Class<?>> entityTypes = r.getEntityTypes();
        Map<String, Class<?>> edgeTypes = r.getEdgeTypes();
        Map<EdgeTypeSignature, List<String>> effectiveEdgeTypeMap =
                r.getEdgeTypeMap() != null && !r.getEdgeTypeMap().isEmpty() ? r.getEdgeTypeMap()
                        : defaultEdgeTypeMap(edgeTypes);

        List<EpisodicNode> episodes = new ArrayList<>();
        for (RawEpisode raw : r.getEpisodes()) {
            EpisodicNode stored = null;
            if (raw.getUuid() != null) {
                stored = scopedDriver.episodeNodeOps().getByUuid(raw.getUuid());
                ensureEpisodeInGroup(raw.getUuid(), stored.getGroupId(), groupId);
            }
            if (stored == null) {
                stored = new EpisodicNode(raw.getName(), groupId, raw.getSource(), raw.getSourceDescription(),
                        raw.getContent(), raw.getReferenceTime());
                stored.setCreatedAt(now);
                stored.setEpisodeMetadata(raw.getEpisodeMetadata() == null ? null
                        : new LinkedHashMap<>(raw.getEpisodeMetadata()));
            }
            episodes.add(stored);
        }

        // Save all episodes.
        BulkUtils.addNodesAndEdgesBulk(scopedDriver, episodes, new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>(), scopedClients.getEmbedder(), token);
        token.throwIfCancellationRequested();

        List<BulkUtils.EpisodeTuple> episodeContext =
                BulkUtils.retrievePreviousEpisodesBulk(scopedDriver, episodes, maxCoroutines, token);

        BulkUtils.ExtractedBulk extractedBulk = BulkUtils.extractNodesAndEdgesBulk(scopedClients, episodeContext,
                effectiveEdgeTypeMap, entityTypes, r.getExcludedEntityTypes(), edgeTypes,
                r.getCustomExtractionInstructions(), r.isUseCombinedExtraction(), r.isStrictEdgeTypes(), token);
        BulkUtils.DedupedNodes deduped = BulkUtils.dedupeNodesBulk(scopedClients, extractedBulk.getNodes(),
                episodeContext, entityTypes, token);
        Map<String, List<EntityNode>> nodesByEpisode = deduped.getNodesByEpisode();
        Map<String, String> uuidMap = deduped.getUuidMap();
        token.throwIfCancellationRequested();

        List<EpisodicEdge> episodicEdges = new ArrayList<>();
        for (Map.Entry<String, List<EntityNode>> entry : nodesByEpisode.entrySet()) {
            episodicEdges.addAll(EdgeOperations.buildEpisodicEdges(entry.getValue(), listOf(entry.getKey()), now,
                    null));
        }

        List<List<EntityEdge>> extractedEdgesBulkUpdated = new ArrayList<>();
        for (List<EntityEdge> edgesOfEpisode : extractedBulk.getEdges()) {
            extractedEdgesBulkUpdated.add(BulkUtils.resolveEdgePointers(edgesOfEpisode, uuidMap));
        }

        Map<String, List<EntityEdge>> edgesByEpisode = BulkUtils.dedupeEdgesBulk(scopedClients,
                extractedEdgesBulkUpdated, episodeContext, new ArrayList<>(),
                edgeTypes != null ? edgeTypes : new LinkedHashMap<>(), effectiveEdgeTypeMap, token);
        token.throwIfCancellationRequested();

        BulkResolution resolution = resolveNodesAndEdgesBulk(nodesByEpisode, edgesByEpisode, episodeContext,
                entityTypes, edgeTypes, effectiveEdgeTypeMap, episodes, scopedClients, token);
        token.throwIfCancellationRequested();

        List<EpisodicEdge> resolvedEpisodicEdges = BulkUtils.resolveEdgePointers(episodicEdges, resolution.uuidMap);

        List<EntityEdge> edgesToSave = new ArrayList<>(resolution.resolvedEdges);
        edgesToSave.addAll(resolution.invalidatedEdges);
        for (EpisodicNode episode : episodes) {
            Set<String> uuids = new LinkedHashSet<>();
            for (EntityEdge edge : edgesToSave) {
                if (edge.getEpisodes().contains(episode.getUuid())) {
                    uuids.add(edge.getUuid());
                }
            }
            episode.setEntityEdges(new ArrayList<>(uuids));
        }

        BulkUtils.addNodesAndEdgesBulk(scopedDriver, episodes, resolvedEpisodicEdges, resolution.nodes, edgesToSave,
                scopedClients.getEmbedder(), token);

        SagaReference saga = r.getSaga();
        if (saga != null) {
            SagaNode sagaNode;
            if (saga.getName() != null) {
                // Anchor a new saga to the earliest reference time in the batch.
                OffsetDateTime sagaCreatedAt = null;
                for (EpisodicNode episode : episodes) {
                    if (sagaCreatedAt == null || episode.getValidAt().isBefore(sagaCreatedAt)) {
                        sagaCreatedAt = episode.getValidAt();
                    }
                }
                if (sagaCreatedAt == null) {
                    sagaCreatedAt = now;
                }
                sagaNode = getOrCreateSaga(saga.getName(), groupId, sagaCreatedAt, scopedDriver);
            } else {
                sagaNode = saga.getNode();
            }

            List<EpisodicNode> sortedEpisodes = new ArrayList<>(episodes);
            sortedEpisodes.sort(Comparator.comparing(EpisodicNode::getValidAt, OffsetDateTime.timeLineOrder()));
            String previousEpisodeUuid = sagaGetPreviousEpisodeUuid(sagaNode.getUuid(), "", scopedDriver);

            for (EpisodicNode episode : sortedEpisodes) {
                if (previousEpisodeUuid != null) {
                    scopedDriver.nextEpisodeEdgeOps().save(
                            new NextEpisodeEdge(groupId, previousEpisodeUuid, episode.getUuid(), now));
                }
                scopedDriver.hasEpisodeEdgeOps().save(
                        new HasEpisodeEdge(groupId, sagaNode.getUuid(), episode.getUuid(), now));
                previousEpisodeUuid = episode.getUuid();
            }

            if (!sortedEpisodes.isEmpty()) {
                if (sagaNode.getFirstEpisodeUuid() == null) {
                    sagaNode.setFirstEpisodeUuid(sortedEpisodes.get(0).getUuid());
                }
                sagaNode.setLastEpisodeUuid(sortedEpisodes.get(sortedEpisodes.size() - 1).getUuid());
                scopedDriver.sagaNodeOps().save(sagaNode);
            }
        }

        return new AddBulkEpisodeResults(episodes, resolvedEpisodicEdges, resolution.nodes, edgesToSave,
                new ArrayList<>(), new ArrayList<>(), usage.getTotalUsage(), usage.getUsage());
    }

    // _resolve_nodes_and_edges_bulk.
    private BulkResolution resolveNodesAndEdgesBulk(Map<String, List<EntityNode>> nodesByEpisode,
            Map<String, List<EntityEdge>> edgesByEpisode, List<BulkUtils.EpisodeTuple> episodeContext,
            Map<String, Class<?>> entityTypes, Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, List<EpisodicNode> episodes,
            GraphitiClients scopedClients, CancellationToken token) {
        Map<String, EntityNode> nodesByUuid = new LinkedHashMap<>();
        for (List<EntityNode> list : nodesByEpisode.values()) {
            for (EntityNode node : list) {
                nodesByUuid.put(node.getUuid(), node);
            }
        }

        // Unique nodes per episode.
        Map<String, List<EntityNode>> nodesByEpisodeUnique = new LinkedHashMap<>();
        Set<String> nodeUuidSet = new HashSet<>();
        for (BulkUtils.EpisodeTuple context : episodeContext) {
            List<EntityNode> unique = new ArrayList<>();
            nodesByEpisodeUnique.put(context.getEpisode().getUuid(), unique);
            for (EntityNode node : nodesByEpisode.get(context.getEpisode().getUuid())) {
                EntityNode canonical = nodesByUuid.get(node.getUuid());
                if (nodeUuidSet.add(canonical.getUuid())) {
                    unique.add(canonical);
                }
            }
        }

        // Resolve nodes.
        List<Supplier<NodeOperations.ResolvedNodes>> nodeResolutions = new ArrayList<>();
        for (BulkUtils.EpisodeTuple context : episodeContext) {
            nodeResolutions.add(() -> NodeOperations.resolveExtractedNodes(scopedClients,
                    nodesByEpisodeUnique.get(context.getEpisode().getUuid()), context.getEpisode(),
                    context.getPreviousEpisodes(), entityTypes, null, null, token));
        }
        List<NodeOperations.ResolvedNodes> nodeResults =
                Concurrency.semaphoreGather(nodeResolutions, maxCoroutines, token);

        List<EntityNode> resolvedNodes = new ArrayList<>();
        Map<String, String> uuidMap = new LinkedHashMap<>();
        for (NodeOperations.ResolvedNodes result : nodeResults) {
            resolvedNodes.addAll(result.getResolvedNodes());
            uuidMap.putAll(result.getUuidMap());
        }
        for (EntityNode resolvedNode : resolvedNodes) {
            nodesByUuid.put(resolvedNode.getUuid(), resolvedNode);
        }
        for (Map.Entry<String, List<EntityNode>> entry : nodesByEpisodeUnique.entrySet()) {
            List<EntityNode> remapped = new ArrayList<>();
            for (EntityNode node : entry.getValue()) {
                remapped.add(nodesByUuid.get(uuidMap.getOrDefault(node.getUuid(), node.getUuid())));
            }
            entry.setValue(remapped);
        }

        // Attributes and summaries for the resolved nodes.
        List<Supplier<List<EntityNode>>> hydrations = new ArrayList<>();
        for (BulkUtils.EpisodeTuple context : episodeContext) {
            hydrations.add(() -> NodeOperations.extractAttributesFromNodes(scopedClients,
                    nodesByEpisodeUnique.get(context.getEpisode().getUuid()), listOf(context.getEpisode()),
                    context.getPreviousEpisodes(), entityTypes, null, null, false, false, false, token));
        }
        List<EntityNode> finalHydratedNodes = new ArrayList<>();
        for (List<EntityNode> hydrated : Concurrency.semaphoreGather(hydrations, maxCoroutines, token)) {
            finalHydratedNodes.addAll(hydrated);
        }

        // Resolve edges with updated pointers.
        Map<String, List<EntityEdge>> edgesByEpisodeUnique = new LinkedHashMap<>();
        Set<String> edgeUuidSet = new HashSet<>();
        for (Map.Entry<String, List<EntityEdge>> entry : edgesByEpisode.entrySet()) {
            List<EntityEdge> unique = new ArrayList<>();
            edgesByEpisodeUnique.put(entry.getKey(), unique);
            for (EntityEdge edge : BulkUtils.resolveEdgePointers(entry.getValue(), uuidMap)) {
                if (edgeUuidSet.add(edge.getUuid())) {
                    unique.add(edge);
                }
            }
        }

        Map<String, Class<?>> effectiveEdgeTypes = edgeTypes != null ? edgeTypes : new LinkedHashMap<>();
        List<Supplier<EdgeOperations.ResolvedEdges>> edgeResolutions = new ArrayList<>();
        for (EpisodicNode episode : episodes) {
            List<EntityEdge> episodeEdges = edgesByEpisodeUnique.get(episode.getUuid());
            edgeResolutions.add(() -> EdgeOperations.resolveExtractedEdges(scopedClients,
                    episodeEdges != null ? episodeEdges : new ArrayList<>(), episode, finalHydratedNodes,
                    effectiveEdgeTypes, edgeTypeMap, null, false, null, token));
        }
        List<EntityEdge> resolvedEdges = new ArrayList<>();
        List<EntityEdge> invalidatedEdges = new ArrayList<>();
        for (EdgeOperations.ResolvedEdges result : Concurrency.semaphoreGather(edgeResolutions, maxCoroutines,
                token)) {
            resolvedEdges.addAll(result.getResolvedEdges());
            invalidatedEdges.addAll(result.getInvalidatedEdges());
        }
        return new BulkResolution(finalHydratedNodes, resolvedEdges, invalidatedEdges, uuidMap);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // add_triplet
    // ----------------------------------------------------------------------------------------------------------------

    /** Adds one fact between two entities directly; see {@link #addTriplet(EntityNode, EntityEdge, EntityNode,
     * EpisodicNode, CancellationToken)}. */
    public CompletableFuture<AddTripletResults> addTriplet(EntityNode sourceNode, EntityEdge edge,
            EntityNode targetNode) {
        return addTriplet(sourceNode, edge, targetNode, null, null);
    }

    /** As {@link #addTriplet(EntityNode, EntityEdge, EntityNode, EpisodicNode, CancellationToken)}. */
    public CompletableFuture<AddTripletResults> addTriplet(EntityNode sourceNode, EntityEdge edge,
            EntityNode targetNode, EpisodicNode episode) {
        return addTriplet(sourceNode, edge, targetNode, episode, null);
    }

    /**
     * Adds one fact between two entities directly, without extraction (upstream {@code add_triplet}). Entities that
     * exist (by id) are reused and updated with the given attributes, summary and labels; new ones are resolved
     * against the graph. The fact is deduplicated against facts between the same two entities and may invalidate
     * contradicted facts, as in {@link #addEpisode}.
     *
     * <p>Upstream changes the edge's id in place when the id already belongs to a fact between other entities; here a
     * copy with a new id is saved instead and returned in {@link AddTripletResults#getEdges()}, as graphiti-net does.
     * The source, target and fact must be in one group ({@link IllegalArgumentException} otherwise; upstream would
     * link entities across groups).
     *
     * @param sourceNode the source entity
     * @param edge the fact; its endpoints are set to the resolved entities
     * @param targetNode the target entity
     * @param episode the episode the fact comes from, used for deduplication and dating; {@code null} for an empty text
     *     episode at the fact's valid time
     * @param cancellationToken cancels the call; may be {@code null}
     * @return the saved entities and facts
     */
    public CompletableFuture<AddTripletResults> addTriplet(EntityNode sourceNode, EntityEdge edge,
            EntityNode targetNode, EpisodicNode episode, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> addTripletBlocking(sourceNode, edge, targetNode, episode, token));
    }

    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    private AddTripletResults addTripletBlocking(EntityNode sourceNode, EntityEdge givenEdge, EntityNode targetNode,
            EpisodicNode episode, CancellationToken token) {
        Objects.requireNonNull(sourceNode, "sourceNode");
        Objects.requireNonNull(givenEdge, "edge");
        Objects.requireNonNull(targetNode, "targetNode");
        String groupId = givenEdge.getGroupId();
        Validation.validateGroupId(groupId);

        // graphiti-net keeps every write inside one group: upstream would link entities across groups here.
        if (!groupId.equals(sourceNode.getGroupId()) || !groupId.equals(targetNode.getGroupId())) {
            throw new IllegalArgumentException(
                    "The source and target entities must be in the fact's group '" + groupId + "'.");
        }

        try (GroupLock.Handle lock = groupLock.acquire(groupId, token);
                GraphitiCallContext.Scope operation = beginOperation("add_triplet", groupId, null, episode)) {
            EntityEdge edge = givenEdge;
            EmbedderClient gatedEmbedder = clients.getEmbedder();
            if (sourceNode.getNameEmbedding() == null) {
                sourceNode.setNameEmbedding(LLMUtils.generateEmbedding(gatedEmbedder, sourceNode.getName(), token));
            }
            if (targetNode.getNameEmbedding() == null) {
                targetNode.setNameEmbedding(LLMUtils.generateEmbedding(gatedEmbedder, targetNode.getName(), token));
            }
            if (edge.getFactEmbedding() == null) {
                edge.setFactEmbedding(LLMUtils.generateEmbedding(gatedEmbedder, edge.getFact(), token));
            }

            EntityNode resolvedSource = getOrResolveNode(sourceNode, token);
            EntityNode resolvedTarget = getOrResolveNode(targetNode, token);
            List<EntityNode> nodeList = new ArrayList<>();
            nodeList.add(resolvedSource);
            nodeList.add(resolvedTarget);

            mergeUserProperties(sourceNode, resolvedSource);
            mergeUserProperties(targetNode, resolvedTarget);

            edge.setSourceNodeUuid(resolvedSource.getUuid());
            edge.setTargetNodeUuid(resolvedTarget.getUuid());

            try {
                EntityEdge existingEdge = driver.entityEdgeOps().getByUuid(edge.getUuid());
                if (!existingEdge.getSourceNodeUuid().equals(edge.getSourceNodeUuid())
                        || !existingEdge.getTargetNodeUuid().equals(edge.getTargetNodeUuid())) {
                    String oldUuid = edge.getUuid();
                    edge = copyWithNewUuid(edge);
                    logger.info("Edge UUID {} already exists with different source/target nodes. Generated new UUID "
                            + "{} to avoid overwriting.", oldUuid, edge.getUuid());
                }
            } catch (EdgeNotFoundException e) {
                // A new fact.
            }

            token.throwIfCancellationRequested();

            // Duplicate candidates: facts between the same two entities, either direction; then other facts as
            // invalidation candidates, without the duplicates. Mirrors resolve_extracted_edges.
            SearchResults pairResults = SearchEngine.search(driver, clients.getEmbedder(), clients.getCrossEncoder(),
                    edge.getFact(), listOf(groupId), SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF,
                    EdgeOperations.pairSearchFilter(edge), null, null, edge.getFactEmbedding(), maxCoroutines, null,
                    token);
            List<EntityEdge> relatedEdges = EdgeOperations.samePairEdges(edge, pairResults.getEdges());

            SearchResults broadResults = SearchEngine.search(driver, clients.getEmbedder(),
                    clients.getCrossEncoder(), edge.getFact(), listOf(groupId),
                    SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF, SearchFilters.NONE, null, null,
                    edge.getFactEmbedding(), maxCoroutines, null, token);
            Set<String> relatedUuids = new HashSet<>();
            for (EntityEdge related : relatedEdges) {
                relatedUuids.add(related.getUuid());
            }
            List<EntityEdge> existingEdges = new ArrayList<>();
            for (EntityEdge candidate : broadResults.getEdges()) {
                if (!relatedUuids.contains(candidate.getUuid())) {
                    existingEdges.add(candidate);
                }
            }

            EpisodicNode dedupeEpisode = episode;
            if (dedupeEpisode == null) {
                dedupeEpisode = new EpisodicNode("", groupId, EpisodeType.TEXT, "", "",
                        edge.getValidAt() != null ? edge.getValidAt() : DateTimeUtils.utcNow());
                dedupeEpisode.setEntityEdges(new ArrayList<>());
            }

            EdgeOperations.ResolvedEdge resolution = EdgeOperations.resolveExtractedEdge(clients, edge, relatedEdges,
                    existingEdges, dedupeEpisode, null, token);

            List<EntityEdge> edgeList = new ArrayList<>();
            edgeList.add(resolution.getResolvedEdge());
            edgeList.addAll(resolution.getInvalidatedEdges());

            EdgeOperations.createEntityEdgeEmbeddings(clients.getEmbedder(), edgeList, token);
            NodeOperations.createEntityNodeEmbeddings(clients.getEmbedder(), nodeList, token);

            BulkUtils.addNodesAndEdgesBulk(driver, new ArrayList<>(), new ArrayList<>(), nodeList, edgeList,
                    clients.getEmbedder(), token);
            return new AddTripletResults(nodeList, edgeList);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // remove_episode
    // ----------------------------------------------------------------------------------------------------------------

    /** Removes an episode and what only it produced (upstream {@code remove_episode}); not strict. */
    public CompletableFuture<Void> removeEpisode(String episodeUuid) {
        return removeEpisode(episodeUuid, false, null);
    }

    /** As {@link #removeEpisode(String, boolean, CancellationToken)}. */
    public CompletableFuture<Void> removeEpisode(String episodeUuid, boolean strict) {
        return removeEpisode(episodeUuid, strict, null);
    }

    /**
     * Removes an episode and what only it produced (upstream {@code remove_episode}): facts no other episode states are
     * deleted, facts other episodes also state lose this episode, entities only this episode mentions are deleted, and
     * the summaries of the other entities it mentions are rebuilt from their remaining episodes. A failed summary
     * rebuild is logged and leaves the entity's stored summary as it was, as upstream.
     *
     * <p><b>Strict mode (graphiti-net addition)</b>, for erasure: no text from the removed episode is left in the
     * graph. In addition to the default removal:
     * <ul>
     * <li>every fact that lists the episode is deleted, including facts other episodes also state (their merged text
     * may carry the removed episode's details). Facts listing the episode are found through the episode's fact ids and
     * the facts of every entity it mentions;</li>
     * <li>the custom attributes of the surviving mentioned entities are cleared (they are re-extracted the next time an
     * episode mentions the entity), and their summaries are rebuilt from the remaining episodes; if a rebuild fails,
     * the summary is cleared instead of kept;</li>
     * <li>communities with any mentioned entity as a member are deleted ({@link #buildCommunities} recreates
     * them);</li>
     * <li>sagas the episode belongs to get their summary and watermarks reset, so the next {@link #summarizeSaga}
     * rebuilds the summary from the remaining episodes, and their first and last episode pointers are recomputed if
     * they named the removed episode.</li>
     * </ul>
     * Not changed: the validity dates the episode set on facts it invalidated (they are dates, not text).
     *
     * @param episodeUuid the episode; the future fails with {@link NodeNotFoundException} when it does not exist
     * @param strict also delete or rebuild everything the episode contributed to
     * @param cancellationToken cancels the call; may be {@code null}
     */
    @SuppressWarnings("try") // The scopes are held for the call, not referenced.
    public CompletableFuture<Void> removeEpisode(String episodeUuid, boolean strict,
            CancellationToken cancellationToken) {
        return run(cancellationToken, token -> {
            Objects.requireNonNull(episodeUuid, "episodeUuid");
            EpisodicNode found = driver.episodeNodeOps().getByUuid(episodeUuid);
            try (GroupLock.Handle lock = groupLock.acquire(found.getGroupId(), token)) {
                // Read again under the lock, in case a write changed it meanwhile.
                EpisodicNode episode = driver.episodeNodeOps().getByUuid(episodeUuid);
                try (GraphitiCallContext.Scope operation = beginOperation(
                        strict ? "remove_episode_strict" : "remove_episode", episode.getGroupId(), null, episode)) {
                    removeEpisodeLocked(episode, strict, token);
                }
            }
        });
    }

    private void removeEpisodeLocked(EpisodicNode episode, boolean strict, CancellationToken token) {
        String episodeUuid = episode.getUuid();
        List<EntityEdge> edgeList = new ArrayList<>(driver.entityEdgeOps().getByUuids(episode.getEntityEdges()));
        List<EntityNode> mentioned = SearchUtils.getMentionedNodes(driver, listOf(episode));

        if (strict) {
            Set<String> known = new HashSet<>();
            for (EntityEdge edge : edgeList) {
                known.add(edge.getUuid());
            }
            for (EntityNode node : mentioned) {
                for (EntityEdge edge : driver.entityEdgeOps().getByNodeUuid(node.getUuid())) {
                    if (edge.getEpisodes().contains(episodeUuid) && known.add(edge.getUuid())) {
                        edgeList.add(edge);
                    }
                }
            }
        }

        List<EntityEdge> edgesToDelete = new ArrayList<>();
        List<EntityEdge> edgesToUpdate = new ArrayList<>();
        for (EntityEdge edge : edgeList) {
            if (!edge.getEpisodes().contains(episodeUuid)) {
                continue;
            }
            List<String> remaining = new ArrayList<>();
            for (String uuid : edge.getEpisodes()) {
                if (!uuid.equals(episodeUuid)) {
                    remaining.add(uuid);
                }
            }
            edge.setEpisodes(remaining);
            if (!remaining.isEmpty() && !strict) {
                edgesToUpdate.add(edge);
            } else {
                edgesToDelete.add(edge);
            }
        }

        // Entities only this episode mentions are deleted.
        List<String> mentionedUuids = new ArrayList<>();
        for (EntityNode node : mentioned) {
            mentionedUuids.add(node.getUuid());
        }
        Map<String, Integer> mentionCounts = driver.graphOps().countEpisodeMentions(mentionedUuids);
        List<String> nodesToDelete = new ArrayList<>();
        List<EntityNode> survivingNodes = new ArrayList<>();
        for (EntityNode node : mentioned) {
            Integer count = mentionCounts.get(node.getUuid());
            if (count != null && count == 1) {
                nodesToDelete.add(node.getUuid());
            } else {
                survivingNodes.add(node);
            }
        }

        List<CommunityNode> communitiesToDelete = new ArrayList<>();
        List<SagaNode> sagasToReset = new ArrayList<>();
        if (strict) {
            communitiesToDelete = driver.graphOps().getCommunitiesByNodes(mentioned);
            sagasToReset = getSagasOfEpisode(episode);
        }

        for (EntityEdge edge : edgesToUpdate) {
            driver.entityEdgeOps().loadEmbeddings(edge);
            driver.entityEdgeOps().save(edge);
        }

        List<String> edgeUuidsToDelete = new ArrayList<>();
        for (EntityEdge edge : edgesToDelete) {
            edgeUuidsToDelete.add(edge.getUuid());
        }
        driver.entityEdgeOps().deleteByUuids(edgeUuidsToDelete);
        driver.entityNodeOps().deleteByUuids(nodesToDelete);
        driver.episodeNodeOps().delete(episode);

        if (strict) {
            List<String> communityUuids = new ArrayList<>();
            for (CommunityNode community : communitiesToDelete) {
                communityUuids.add(community.getUuid());
            }
            driver.communityNodeOps().deleteByUuids(communityUuids);
            for (SagaNode saga : sagasToReset) {
                resetSagaAfterRemoval(saga, episodeUuid);
            }
        }

        List<Runnable> rebuilds = new ArrayList<>();
        for (EntityNode node : survivingNodes) {
            rebuilds.add(() -> rebuildNodeSummary(node, episodeUuid, strict, token));
        }
        Concurrency.semaphoreGatherRun(rebuilds, maxCoroutines, token);
    }

    private void rebuildNodeSummary(EntityNode node, String removedEpisodeUuid, boolean strict,
            CancellationToken token) {
        String oldSummary = node.getSummary();
        if (strict) {
            node.setAttributes(new LinkedHashMap<>());
        }

        try {
            List<EpisodicNode> remaining = new ArrayList<>();
            for (EpisodicNode remainingEpisode : driver.episodeNodeOps().getByEntityNodeUuid(node.getUuid())) {
                if (!remainingEpisode.getUuid().equals(removedEpisodeUuid)) {
                    remaining.add(remainingEpisode);
                }
            }
            remaining.sort(Comparator.comparing(EpisodicNode::getValidAt, OffsetDateTime.timeLineOrder()));
            node.setSummary("");
            int batchSize = summaryRebuildBatch;
            for (int batchStart = 0; batchStart < remaining.size(); batchStart += batchSize) {
                List<EpisodicNode> batch =
                        new ArrayList<>(remaining.subList(batchStart, Math.min(remaining.size(), batchStart + batchSize)));
                // node_operations._extract_entity_summaries_batch(llm_client, [node], episode_batch, None, None, {},
                //     skip_fact_appending=True, clients=clients).
                NodeOperations.extractEntitySummariesBatch(clients, listOf(node), batch, null, null,
                        new LinkedHashMap<>(), true, null, null, NodeOperations.MAX_NODES, token);
            }

            driver.entityNodeOps().loadEmbeddings(node);
            driver.entityNodeOps().save(node);
        } catch (java.util.concurrent.CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            logger.error("Failed to rebuild the summary of entity {} after removal of episode {}", node.getUuid(),
                    removedEpisodeUuid, e);
            if (!strict) {
                // As upstream: the stored summary stays as it was.
                node.setSummary(oldSummary);
                return;
            }

            // Strict: nothing from the removed episode may survive, so drop the summary rather than keep it.
            node.setSummary("");
            driver.entityNodeOps().loadEmbeddings(node);
            driver.entityNodeOps().save(node);
        }
    }

    private List<SagaNode> getSagasOfEpisode(EpisodicNode episode) {
        Set<String> sagaUuids = new LinkedHashSet<>();
        for (HasEpisodeEdge link : driver.hasEpisodeEdgeOps().getByGroupIds(listOf(episode.getGroupId()))) {
            if (link.getTargetNodeUuid().equals(episode.getUuid())) {
                sagaUuids.add(link.getSourceNodeUuid());
            }
        }
        return new ArrayList<>(driver.sagaNodeOps().getByUuids(new ArrayList<>(sagaUuids)));
    }

    private void resetSagaAfterRemoval(SagaNode saga, String removedEpisodeUuid) {
        saga.setSummary("");
        saga.setLastSummarizedAt(null);
        saga.setLastSummarizedEpisodeValidAt(null);
        if (removedEpisodeUuid.equals(saga.getFirstEpisodeUuid())
                || removedEpisodeUuid.equals(saga.getLastEpisodeUuid())) {
            List<EpisodicNode> ordered = new ArrayList<>();
            for (EpisodicNode e : driver.episodeNodeOps().getBySaga(saga.getUuid(), null)) {
                if (!e.getUuid().equals(removedEpisodeUuid)) {
                    ordered.add(e);
                }
            }
            ordered.sort(Comparator.comparing(EpisodicNode::getValidAt, OffsetDateTime.timeLineOrder())
                    .thenComparing(EpisodicNode::getCreatedAt, OffsetDateTime.timeLineOrder()));
            saga.setFirstEpisodeUuid(ordered.isEmpty() ? null : ordered.get(0).getUuid());
            saga.setLastEpisodeUuid(ordered.isEmpty() ? null : ordered.get(ordered.size() - 1).getUuid());
        }
        driver.sagaNodeOps().save(saga);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Internals shared by the operations (package-private ones are used by tests)
    // ----------------------------------------------------------------------------------------------------------------

    /** The group, driver and clients one request uses (upstream {@code _resolve_request_scope}). */
    static final class RequestScope {
        private final String groupId;
        private final GraphDriver driver;
        private final GraphitiClients clients;

        RequestScope(String groupId, GraphDriver driver, GraphitiClients clients) {
            this.groupId = groupId;
            this.driver = driver;
            this.clients = clients;
        }

        String getGroupId() {
            return groupId;
        }

        GraphDriver getDriver() {
            return driver;
        }

        GraphitiClients getClients() {
            return clients;
        }
    }

    // _resolve_request_scope: no per-group database here, so the shared driver and clients serve every group.
    RequestScope resolveRequestScope(String groupId) {
        if (groupId == null) {
            return new RequestScope(getDefaultGroupId(driver.getProvider()), driver, clients);
        }
        Validation.validateGroupId(groupId);
        return new RequestScope(groupId, driver, clients);
    }

    static List<EpisodicNode> retrieveEpisodesWithDriver(OffsetDateTime referenceTime, int lastN,
            List<String> groupIds, EpisodeType source, String saga, GraphDriver graphDriver) {
        return graphDriver.episodeNodeOps().retrieveEpisodes(referenceTime, lastN, groupIds, source, saga);
    }

    // _get_or_create_saga.
    SagaNode getOrCreateSaga(String sagaName, String groupId, OffsetDateTime createdAt, GraphDriver graphDriver) {
        GraphDriver d = graphDriver != null ? graphDriver : driver;
        SagaNode existing = d.sagaNodeOps().getByName(sagaName, groupId);
        if (existing != null) {
            return existing;
        }
        SagaNode saga = new SagaNode(sagaName, groupId);
        saga.setCreatedAt(createdAt);
        d.sagaNodeOps().save(saga);
        return saga;
    }

    // _saga_get_previous_episode_uuid.
    String sagaGetPreviousEpisodeUuid(String sagaUuid, String currentEpisodeUuid, GraphDriver graphDriver) {
        return (graphDriver != null ? graphDriver : driver).sagaNodeOps()
                .getPreviousEpisodeUuid(sagaUuid, currentEpisodeUuid);
    }

    // _saga_get_episode_contents, with upstream's Cypher fallback: episodes created after `since`, oldest first,
    // `limit` of them, skipping empty content.
    List<SagaEpisodeContent> sagaGetEpisodeContents(String sagaUuid, OffsetDateTime since, int limit) {
        List<EpisodicNode> episodes = driver.episodeNodeOps().getBySaga(sagaUuid, since);
        List<SagaEpisodeContent> result = new ArrayList<>();
        for (int i = 0; i < episodes.size() && i < limit; i++) {
            EpisodicNode episode = episodes.get(i);
            if (episode.getContent() != null && !episode.getContent().isEmpty()) {
                result.add(new SagaEpisodeContent(episode.getContent(), episode.getValidAt(), episode.getCreatedAt()));
            }
        }
        return result;
    }

    private SearchResults advancedSearch(String query, SearchConfig config, AdvancedSearchOptions options,
            CancellationToken token) {
        AdvancedSearchOptions o = options != null ? options : AdvancedSearchOptions.DEFAULT;
        return searchCore(query, config, o.getGroupIds(), o.getCenterNodeUuid(), o.getBfsOriginNodeUuids(),
                o.getSearchFilter(), o.getQueryVector(), o.getEpisodeAccessFilter(), token);
    }

    private SearchResults searchCore(String query, SearchConfig config, List<String> groupIds, String centerNodeUuid,
            List<String> bfsOriginNodeUuids, SearchFilters searchFilter, float[] queryVector, SearchOptions options,
            CancellationToken token) {
        return searchCore(query, config, groupIds, centerNodeUuid, bfsOriginNodeUuids, searchFilter, queryVector,
                options.getEpisodeAccessFilter(), token);
    }

    @SuppressWarnings("try") // The scope is held for the call, not referenced.
    private SearchResults searchCore(String query, SearchConfig config, List<String> groupIds, String centerNodeUuid,
            List<String> bfsOriginNodeUuids, SearchFilters searchFilter, float[] queryVector,
            com.tekthar.graphiti.search.EpisodeAccessFilter episodeAccessFilter, CancellationToken token) {
        try (GraphitiCallContext.Scope scope = beginOperation("search",
                groupIds != null && groupIds.size() == 1 ? groupIds.get(0) : null, null, null)) {
            return SearchEngine.search(driver, clients.getEmbedder(), clients.getCrossEncoder(), query, groupIds,
                    config, searchFilter != null ? searchFilter : SearchFilters.NONE, centerNodeUuid,
                    bfsOriginNodeUuids, queryVector, maxCoroutines, episodeAccessFilter, token);
        }
    }

    // Takes the locks of several groups in a fixed order, so two calls over overlapping groups cannot deadlock.
    private GroupLock.Handle acquireGroupLocks(Collection<String> groupIds, CancellationToken token) {
        List<GroupLock.Handle> held = new ArrayList<>();
        try {
            for (String groupId : new TreeSet<>(groupIds)) {
                held.add(groupLock.acquire(groupId, token));
            }
        } catch (RuntimeException | Error e) {
            releaseAll(held);
            throw e;
        }
        return () -> releaseAll(held);
    }

    // Group locks held together, released in reverse order.
    private static void releaseAll(List<GroupLock.Handle> held) {
        for (int i = held.size() - 1; i >= 0; i--) {
            held.get(i).close();
        }
        held.clear();
    }

    private GraphitiCallContext.Scope beginOperation(String operation, String groupId, TokenUsageTracker usage,
            EpisodicNode episode) {
        return GraphitiCallContext.begin(GraphitiCallContext.builder(operation)
                .groupId(groupId)
                .episodeUuid(episode == null ? null : episode.getUuid())
                .episodeMetadata(episode == null ? null : episode.getEpisodeMetadata())
                .usage(usage != null ? usage : new TokenUsageTracker())
                .modelCallGate(modelCallGate)
                .build());
    }

    private static GraphitiCallContext.Scope beginEpisode(EpisodicNode episode) {
        GraphitiCallContext current = GraphitiCallContext.current();
        if (current == null) {
            throw new IllegalStateException("No Graphiti operation is running.");
        }
        return GraphitiCallContext.begin(current.toBuilder()
                .episodeUuid(episode.getUuid())
                .episodeMetadata(episode.getEpisodeMetadata())
                .build());
    }

    private static Span startSpan(String name) {
        return GraphitiTelemetry.startSpan("graphiti." + name);
    }

    private Executor executor() {
        return configuredExecutor != null ? configuredExecutor : Concurrency.getExecutor();
    }

    private <T> CompletableFuture<T> supply(CancellationToken cancellationToken,
            java.util.function.Function<CancellationToken, T> body) {
        return Futures.supply(executor(), cancellationToken, body);
    }

    private CompletableFuture<Void> run(CancellationToken cancellationToken,
            java.util.function.Consumer<CancellationToken> body) {
        return Futures.run(executor(), cancellationToken, body);
    }

    // _process_episode_data: link the episodes to their entities, save everything, and join the saga.
    private ProcessedEpisode processEpisodeData(List<EpisodicNode> episodes, List<EntityNode> nodeList,
            List<EntityEdge> entityEdges, OffsetDateTime now, String groupId, SagaReference saga,
            String sagaPreviousEpisodeUuid, Map<String, List<Integer>> nodeEpisodeIndexMap,
            GraphitiClients scopedClients, CancellationToken token) {
        GraphDriver scopedDriver = scopedClients.getDriver();
        List<String> episodeUuids = new ArrayList<>();
        for (EpisodicNode episode : episodes) {
            episodeUuids.add(episode.getUuid());
        }

        List<EpisodicEdge> episodicEdges =
                EdgeOperations.buildEpisodicEdges(nodeList, episodeUuids, now, nodeEpisodeIndexMap);
        List<String> entityEdgeUuids = new ArrayList<>();
        for (EntityEdge edge : entityEdges) {
            entityEdgeUuids.add(edge.getUuid());
        }
        for (EpisodicNode episode : episodes) {
            episode.setEntityEdges(new ArrayList<>(entityEdgeUuids));
            if (!storeRawEpisodeContent) {
                episode.setContent("");
            }
        }

        BulkUtils.addNodesAndEdgesBulk(scopedDriver, episodes, episodicEdges, nodeList, entityEdges,
                scopedClients.getEmbedder(), token);

        EpisodicNode primaryEpisode = episodes.get(0);
        if (saga != null) {
            // A new saga is stamped with the reference time of the episode that created it.
            SagaNode sagaNode = saga.getName() != null
                    ? getOrCreateSaga(saga.getName(), groupId, primaryEpisode.getValidAt(), scopedDriver)
                    : saga.getNode();

            String previousEpisodeUuid = sagaPreviousEpisodeUuid != null ? sagaPreviousEpisodeUuid
                    : sagaGetPreviousEpisodeUuid(sagaNode.getUuid(), primaryEpisode.getUuid(), scopedDriver);

            if (previousEpisodeUuid != null) {
                scopedDriver.nextEpisodeEdgeOps().save(
                        new NextEpisodeEdge(groupId, previousEpisodeUuid, primaryEpisode.getUuid(), now));
            }
            scopedDriver.hasEpisodeEdgeOps().save(
                    new HasEpisodeEdge(groupId, sagaNode.getUuid(), primaryEpisode.getUuid(), now));

            if (sagaNode.getFirstEpisodeUuid() == null) {
                sagaNode.setFirstEpisodeUuid(primaryEpisode.getUuid());
            }
            sagaNode.setLastEpisodeUuid(primaryEpisode.getUuid());
            scopedDriver.sagaNodeOps().save(sagaNode);
        }

        return new ProcessedEpisode(episodicEdges, primaryEpisode);
    }

    // _extract_and_resolve_edges.
    private static EdgeOperations.ResolvedEdges extractAndResolveEdges(List<EpisodicNode> episodes,
            List<EntityNode> extractedNodes, List<EpisodicNode> previousEpisodes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, String groupId, Map<String, Class<?>> edgeTypes,
            List<EntityNode> nodeList, Map<String, String> uuidMap, boolean strictEdgeTypes,
            String customExtractionInstructions, Map<String, Class<?>> entityTypes, GraphitiClients scopedClients,
            CancellationToken token) {
        EpisodicNode primaryEpisode = episodes.get(0);

        EdgeOperations.ExtractedEdgesResult extracted = EdgeOperations.extractEdges(scopedClients, episodes,
                new ArrayList<>(extractedNodes), previousEpisodes, edgeTypeMap, groupId, edgeTypes, strictEdgeTypes,
                customExtractionInstructions, token);

        // Merge only the endpoints extract_edges newly materialised, never the full pre-resolution list, whose
        // uuid-map remaps must survive for resolveEdgePointers.
        if (!extracted.getMaterializedNodes().isEmpty()) {
            mergeMaterializedEndpointNodes(extracted.getMaterializedNodes(), primaryEpisode, previousEpisodes,
                    entityTypes, nodeList, uuidMap, scopedClients, token);
        }

        List<EntityEdge> edgeList = BulkUtils.resolveEdgePointers(extracted.getEdges(), uuidMap);

        return EdgeOperations.resolveExtractedEdges(scopedClients, edgeList, primaryEpisode, nodeList,
                edgeTypes != null ? edgeTypes : new LinkedHashMap<>(), edgeTypeMap, null, false, null, token);
    }

    // _merge_materialized_endpoint_nodes: endpoints extract_edges created never went through node extraction, so they
    // are deduplicated here; nodes resolved for this episode are not saved yet, so they are matched by name first.
    // `nodeList` and `uuidMap` are updated in place.
    private static void mergeMaterializedEndpointNodes(List<EntityNode> materializedNodes, EpisodicNode episode,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes, List<EntityNode> nodeList,
            Map<String, String> uuidMap, GraphitiClients scopedClients, CancellationToken token) {
        Map<String, EntityNode> nodesByName = new LinkedHashMap<>();
        for (EntityNode node : nodeList) {
            nodesByName.put(DedupHelpers.normalizeStringExact(node.getName()), node);
        }
        Set<String> knownUuids = new HashSet<>();
        for (EntityNode node : nodeList) {
            knownUuids.add(node.getUuid());
        }

        List<EntityNode> unresolved = new ArrayList<>();
        for (EntityNode materializedNode : materializedNodes) {
            if (knownUuids.contains(materializedNode.getUuid())) {
                continue;
            }
            EntityNode existing = nodesByName.get(DedupHelpers.normalizeStringExact(materializedNode.getName()));
            if (existing != null) {
                uuidMap.put(materializedNode.getUuid(), existing.getUuid());
                continue;
            }
            unresolved.add(materializedNode);
        }

        if (unresolved.isEmpty()) {
            return;
        }

        NodeOperations.ResolvedNodes resolved = NodeOperations.resolveExtractedNodes(scopedClients, unresolved,
                episode, previousEpisodes, entityTypes, null, null, token);
        uuidMap.putAll(resolved.getUuidMap());
        for (EntityNode resolvedNode : resolved.getResolvedNodes()) {
            if (knownUuids.add(resolvedNode.getUuid())) {
                nodeList.add(resolvedNode);
            }
        }
    }

    // graphiti-net: a stored episode is only (re)processed in its own group. Upstream would extract it with another
    // group's episodes as context and write its facts to that group.
    private static void ensureEpisodeInGroup(String uuid, String storedGroupId, String groupId) {
        if (uuid != null && !Objects.equals(storedGroupId, groupId)) {
            throw new IllegalArgumentException(
                    "Episode " + uuid + " belongs to group '" + storedGroupId + "', not '" + groupId + "'.");
        }
    }

    private EntityNode getOrResolveNode(EntityNode node, CancellationToken token) {
        try {
            EntityNode stored = driver.entityNodeOps().getByUuid(node.getUuid());
            if (!Objects.equals(stored.getGroupId(), node.getGroupId())) {
                throw new IllegalArgumentException(
                        "Entity " + node.getUuid() + " is stored in another group than '" + node.getGroupId() + "'.");
            }
            return stored;
        } catch (NodeNotFoundException e) {
            NodeOperations.ResolvedNodes resolved = NodeOperations.resolveExtractedNodes(clients, listOf(node), null,
                    null, null, null, null, token);
            return resolved.getResolvedNodes().get(0);
        }
    }

    // add_triplet: the caller's attributes, summary and labels win over what is stored.
    private static void mergeUserProperties(EntityNode given, EntityNode resolved) {
        if (given == resolved) {
            return;
        }
        Map<String, Object> attributes = new LinkedHashMap<>(resolved.getAttributes());
        attributes.putAll(given.getAttributes());
        resolved.setAttributes(attributes);

        if (given.getSummary() != null && !given.getSummary().isEmpty()) {
            resolved.setSummary(given.getSummary());
        }

        if (!given.getLabels().isEmpty()) {
            Set<String> labels = new LinkedHashSet<>(resolved.getLabels());
            labels.addAll(given.getLabels());
            resolved.setLabels(new ArrayList<>(labels));
        }
    }

    private static EntityEdge copyWithNewUuid(EntityEdge edge) {
        EntityEdge copy = new EntityEdge(edge.getGroupId(), edge.getSourceNodeUuid(), edge.getTargetNodeUuid(),
                edge.getCreatedAt(), edge.getName(), edge.getFact());
        copy.setUuid(UUID.randomUUID().toString());
        copy.setFactEmbedding(edge.getFactEmbedding());
        copy.setEpisodes(new ArrayList<>(edge.getEpisodes()));
        copy.setExpiredAt(edge.getExpiredAt());
        copy.setValidAt(edge.getValidAt());
        copy.setInvalidAt(edge.getInvalidAt());
        copy.setReferenceTime(edge.getReferenceTime());
        copy.setAttributes(new LinkedHashMap<>(edge.getAttributes()));
        return copy;
    }

    private static Map<EdgeTypeSignature, List<String>> defaultEdgeTypeMap(Map<String, Class<?>> edgeTypes) {
        Map<EdgeTypeSignature, List<String>> map = new LinkedHashMap<>();
        map.put(EdgeTypeSignature.of("Entity", "Entity"),
                edgeTypes != null ? new ArrayList<>(edgeTypes.keySet()) : new ArrayList<>());
        return map;
    }

    private static int utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static <T> List<T> listOf(T value) {
        List<T> list = new ArrayList<>(1);
        list.add(value);
        return list;
    }

    private static final class ProcessedEpisode {
        final List<EpisodicEdge> episodicEdges;
        final EpisodicNode episode;

        ProcessedEpisode(List<EpisodicEdge> episodicEdges, EpisodicNode episode) {
            this.episodicEdges = episodicEdges;
            this.episode = episode;
        }
    }

    private static final class BulkResolution {
        final List<EntityNode> nodes;
        final List<EntityEdge> resolvedEdges;
        final List<EntityEdge> invalidatedEdges;
        final Map<String, String> uuidMap;

        BulkResolution(List<EntityNode> nodes, List<EntityEdge> resolvedEdges, List<EntityEdge> invalidatedEdges,
                Map<String, String> uuidMap) {
            this.nodes = nodes;
            this.resolvedEdges = resolvedEdges;
            this.invalidatedEdges = invalidatedEdges;
            this.uuidMap = uuidMap;
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Builder
    // ----------------------------------------------------------------------------------------------------------------

    /**
     * Builds a {@link Graphiti} (upstream's constructor arguments, as graphiti-net takes them, plus the executor). Only
     * the driver is required.
     */
    public static final class Builder {
        private GraphDriver driver;
        private LLMClient llmClient;
        private EmbedderClient embedder;
        private CrossEncoderClient crossEncoder;
        private boolean storeRawEpisodeContent = true;
        private Integer maxCoroutines;
        private PromptLibrary promptLibrary;
        private Map<String, LLMClient> promptRoutes;
        private GroupLock groupLock;
        private ModelCallGate modelCallGate;
        private Logger logger;
        private Executor executor;

        private Builder() {
        }

        /** The LLM; {@code null} (the default) means {@link OpenAIClient}, which needs {@code OPENAI_API_KEY}. */
        public Builder llmClient(LLMClient value) {
            this.llmClient = value;
            return this;
        }

        /** The embedder; {@code null} (the default) means {@link OpenAIEmbedder}. */
        public Builder embedder(EmbedderClient value) {
            this.embedder = value;
            return this;
        }

        /** The reranker; {@code null} (the default) means {@link OpenAIRerankerClient}. */
        public Builder crossEncoder(CrossEncoderClient value) {
            this.crossEncoder = value;
            return this;
        }

        /**
         * Whether to keep episode text after processing (default {@code true}). With {@code false},
         * {@link Graphiti#addEpisode} stores episodes with empty content.
         */
        public Builder storeRawEpisodeContent(boolean value) {
            this.storeRawEpisodeContent = value;
            return this;
        }

        /**
         * The concurrency cap per gather (upstream {@code max_coroutines}); {@code null} (the default) uses
         * {@code SEMAPHORE_LIMIT} or 20.
         */
        public Builder maxCoroutines(Integer value) {
            this.maxCoroutines = value;
            return this;
        }

        /** Prompt overrides (upstream {@code prompt_library}); defaults to {@link PromptLibrary#DEFAULT}. */
        public Builder promptLibrary(PromptLibrary value) {
            this.promptLibrary = value;
            return this;
        }

        /** Routes single prompts, by name, to other LLM clients. Replaces upstream's {@code llm_runtime} routing. */
        public Builder promptRoutes(Map<String, LLMClient> value) {
            this.promptRoutes = value;
            return this;
        }

        /**
         * Serialises writes per group; defaults to {@link InProcessGroupLock#SHARED}. Pass {@link NoGroupLock#INSTANCE}
         * for upstream's behaviour (no serialisation), or a cluster-wide lock (see {@link GroupLock}). A graphiti-net
         * addition.
         */
        public Builder groupLock(GroupLock value) {
            this.groupLock = value;
            return this;
        }

        /**
         * Asked before each model call; can refuse it. With a gate, the embedder and cross-encoder are wrapped to check
         * it too. A graphiti-net addition.
         */
        public Builder modelCallGate(ModelCallGate value) {
            this.modelCallGate = value;
            return this;
        }

        /** Where to log; defaults to the SLF4J logger of {@link Graphiti}. Also handed to the pipeline. */
        public Builder logger(Logger value) {
            this.logger = value;
            return this;
        }

        /**
         * Where operations run; {@code null} (the default) means {@link Concurrency#getExecutor()} at the time of each
         * call. Operation bodies block (on the driver, the LLM and the group lock), so use an executor that tolerates
         * blocking tasks, and not one so small that an operation waits for its own fan-out (fan-out runs on
         * {@link Concurrency#getExecutor()}).
         */
        public Builder executor(Executor value) {
            this.executor = value;
            return this;
        }

        public Graphiti build() {
            return new Graphiti(this);
        }
    }
}
