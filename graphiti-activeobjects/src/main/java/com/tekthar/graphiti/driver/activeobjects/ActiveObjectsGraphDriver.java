// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: a graph driver over Atlassian Active Objects, for Jira and Confluence plugins (no upstream
// or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.driver.activeobjects.Tables.RecordTable;
import com.tekthar.graphiti.driver.inprocess.GraphRecords;
import com.tekthar.graphiti.driver.inprocess.InProcessSearchOperations;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.java.ao.RawEntity;

/**
 * A graph driver that stores the graph in Atlassian Active Objects, so graphiti-java can run inside a Jira or
 * Confluence (Server / Data Center) plugin with no database of its own: the tables live in the host's database,
 * whichever it is.
 *
 * <p>The plugin declares the {@link #ENTITY_TYPES} in its {@code atlassian-plugin.xml} and passes its injected
 * {@link ActiveObjects} here:
 *
 * <pre>{@code
 * <ao key="graphiti-ao">
 *     <entity>com.tekthar.graphiti.driver.activeobjects.AoEpisode</entity>
 *     ... (the nine types in ENTITY_TYPES)
 * </ao>
 * }</pre>
 *
 * <p><b>Storage.</b> Records are stored through portable Active Objects queries only: simple {@code WHERE} clauses
 * on indexed id and group columns, with ordering and exact comparisons done in Java. Lists and maps are JSON text,
 * embeddings are base64 float32 text, timestamps are microseconds since the epoch (UTC). Saves are upserts (delete
 * and insert in one transaction); {@link #addNodesAndEdgesBulk} saves everything in one transaction.
 *
 * <p><b>Search.</b> Active Objects has no vector or full-text search, so search runs in process
 * ({@link InProcessSearchOperations}: BM25 like Lucene, exact cosine similarity, breadth-first traversal) over a
 * snapshot of the whole graph, embeddings included. The snapshot is cached and reloaded after any write through this
 * driver, and when it is older than the cache's maximum age (writes from other cluster nodes are not seen until
 * then). This suits graphs of a few thousand to tens of thousands of records; the snapshot holds every embedding in
 * memory (about 4 KB per record for 1024 dimensions).
 *
 * <p>Thread-safe: Active Objects can be called from any thread, and the snapshot cache is safe for concurrent use.
 */
public final class ActiveObjectsGraphDriver implements GraphDriver {
    /** The provider name, {@code activeobjects}. */
    public static final String PROVIDER_NAME = "activeobjects";

    /**
     * The Active Objects entity types a plugin must declare in its {@code <ao>} module (and pass to
     * {@link ActiveObjects#migrate} in tests).
     */
    public static final List<Class<? extends RawEntity<?>>> ENTITY_TYPES = Collections.unmodifiableList(Arrays.asList(
            AoEpisode.class, AoEntity.class, AoFact.class, AoMention.class, AoCommunity.class, AoMember.class,
            AoSaga.class, AoSagaEpisode.class, AoNextEpisode.class));

    /** The search cache's default maximum age: one minute. */
    public static final Duration DEFAULT_SEARCH_CACHE_MAX_AGE = Duration.ofMinutes(1);

    private final AoStore store;
    private final SearchSnapshotCache searchCache;
    private final EpisodeNodeOperations episodeNodeOps;
    private final EntityNodeOperations entityNodeOps;
    private final CommunityNodeOperations communityNodeOps;
    private final SagaNodeOperations sagaNodeOps;
    private final EpisodicEdgeOperations episodicEdgeOps;
    private final EntityEdgeOperations entityEdgeOps;
    private final CommunityEdgeOperations communityEdgeOps;
    private final HasEpisodeEdgeOperations hasEpisodeEdgeOps;
    private final NextEpisodeEdgeOperations nextEpisodeEdgeOps;
    private final SearchOperations searchOps;
    private final GraphMaintenanceOperations graphOps;

    /**
     * A driver whose search cache is reloaded after writes through this driver and at least every
     * {@link #DEFAULT_SEARCH_CACHE_MAX_AGE}.
     */
    public ActiveObjectsGraphDriver(ActiveObjects activeObjects) {
        this(activeObjects, DEFAULT_SEARCH_CACHE_MAX_AGE);
    }

    /**
     * A driver with a given search cache maximum age.
     *
     * @param activeObjects the plugin's Active Objects
     * @param searchCacheMaxAge how long a search snapshot may be used: {@code null} until this driver writes (for a
     *     single node where nothing else writes the tables), {@link Duration#ZERO} to load the graph for every search
     *     (no cache), or a duration that bounds how stale results can be when other cluster nodes write
     */
    public ActiveObjectsGraphDriver(ActiveObjects activeObjects, Duration searchCacheMaxAge) {
        this(activeObjects, searchCacheMaxAge, System::nanoTime);
    }

    ActiveObjectsGraphDriver(ActiveObjects activeObjects, Duration searchCacheMaxAge, LongSupplier nanoTime) {
        Objects.requireNonNull(activeObjects, "activeObjects");
        this.searchCache = new SearchSnapshotCache(this::loadGraph, searchCacheMaxAge, nanoTime);
        this.store = new AoStore(activeObjects, searchCache::invalidate);
        this.episodeNodeOps = new AoRecordOperations.EpisodeNodeOps(store);
        this.entityNodeOps = new AoRecordOperations.EntityNodeOps(store);
        this.communityNodeOps = new AoRecordOperations.CommunityNodeOps(store);
        this.sagaNodeOps = new AoRecordOperations.SagaNodeOps(store);
        this.episodicEdgeOps = new AoRecordOperations.EpisodicEdgeOps(store);
        this.entityEdgeOps = new AoRecordOperations.EntityEdgeOps(store);
        this.communityEdgeOps = new AoRecordOperations.CommunityEdgeOps(store);
        this.hasEpisodeEdgeOps = new AoRecordOperations.HasEpisodeEdgeOps(store);
        this.nextEpisodeEdgeOps = new AoRecordOperations.NextEpisodeEdgeOps(store);
        this.searchOps = new InProcessSearchOperations(searchCache);
        this.graphOps = new AoGraphMaintenanceOperations(store);
    }

    /** {@link #ENTITY_TYPES} as an array, for {@link ActiveObjects#migrate}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Class<? extends RawEntity<?>>[] entityTypes() {
        return ENTITY_TYPES.toArray(new Class[0]);
    }

    @Override
    public String getProvider() {
        return PROVIDER_NAME;
    }

    @Override
    public EpisodeNodeOperations episodeNodeOps() {
        return episodeNodeOps;
    }

    @Override
    public EntityNodeOperations entityNodeOps() {
        return entityNodeOps;
    }

    @Override
    public CommunityNodeOperations communityNodeOps() {
        return communityNodeOps;
    }

    @Override
    public SagaNodeOperations sagaNodeOps() {
        return sagaNodeOps;
    }

    @Override
    public EpisodicEdgeOperations episodicEdgeOps() {
        return episodicEdgeOps;
    }

    @Override
    public EntityEdgeOperations entityEdgeOps() {
        return entityEdgeOps;
    }

    @Override
    public CommunityEdgeOperations communityEdgeOps() {
        return communityEdgeOps;
    }

    @Override
    public HasEpisodeEdgeOperations hasEpisodeEdgeOps() {
        return hasEpisodeEdgeOps;
    }

    @Override
    public NextEpisodeEdgeOperations nextEpisodeEdgeOps() {
        return nextEpisodeEdgeOps;
    }

    @Override
    public SearchOperations searchOps() {
        return searchOps;
    }

    @Override
    public GraphMaintenanceOperations graphOps() {
        return graphOps;
    }

    /** Saves every record in one Active Objects transaction. */
    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        Objects.requireNonNull(episodicNodes, "episodicNodes");
        Objects.requireNonNull(episodicEdges, "episodicEdges");
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(entityEdges, "entityEdges");
        List<EpisodicNode> episodes = normalize(Tables.EPISODES, episodicNodes);
        List<EntityNode> entities = normalize(Tables.ENTITIES, entityNodes);
        List<EpisodicEdge> mentions = normalize(Tables.MENTIONS, episodicEdges);
        List<EntityEdge> facts = normalize(Tables.FACTS, entityEdges);
        store.writeVoid(() -> {
            AoRecordOperations.upsert(store, Tables.EPISODES, episodes);
            AoRecordOperations.upsert(store, Tables.ENTITIES, entities);
            AoRecordOperations.upsert(store, Tables.MENTIONS, mentions);
            AoRecordOperations.upsert(store, Tables.FACTS, facts);
        });
    }

    /**
     * Drops the search snapshot, so the next search reloads the graph. Writes through this driver do this already;
     * call it when the tables were changed some other way, for example on a cluster event from another node.
     */
    public void invalidateSearchCache() {
        searchCache.invalidate();
    }

    /** How many times search has loaded the graph from the tables (for monitoring and tests). */
    public long searchSnapshotLoadCount() {
        return searchCache.loadCount();
    }

    /** Nothing to release: Active Objects belongs to the plugin. */
    @Override
    public void close() {
    }

    private static <R> List<R> normalize(RecordTable<R, ?> table, List<R> records) {
        List<R> result = new ArrayList<>(records.size());
        for (R r : records) {
            result.add(table.normalize(Objects.requireNonNull(r, "record")));
        }
        return result;
    }

    /** Loads every searchable record, embeddings included, in one read transaction. */
    private GraphRecords loadGraph() {
        return store.read(() -> new GraphRecords(
                load(Tables.ENTITIES), load(Tables.FACTS), load(Tables.EPISODES), load(Tables.MENTIONS),
                load(Tables.COMMUNITIES), load(Tables.SAGAS)));
    }

    private <R, E extends AoRecord> List<R> load(RecordTable<R, E> table) {
        List<R> result = new ArrayList<>();
        for (E row : store.findAll(table.type, table.fullColumns)) {
            result.add(table.record(row, true));
        }
        return result;
    }
}
