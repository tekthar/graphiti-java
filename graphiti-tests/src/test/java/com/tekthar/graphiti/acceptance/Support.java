// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Support.cs (no upstream counterpart).

package com.tekthar.graphiti.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import com.tekthar.graphiti.AddEpisodeRequest;
import com.tekthar.graphiti.AddEpisodeResults;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.EdgeSearchConfig;
import com.tekthar.graphiti.search.EdgeSearchMethod;
import com.tekthar.graphiti.search.EpisodeAccessFilter;
import com.tekthar.graphiti.search.EpisodeSearchConfig;
import com.tekthar.graphiti.search.EpisodeSearchMethod;
import com.tekthar.graphiti.search.NodeSearchConfig;
import com.tekthar.graphiti.search.NodeSearchMethod;
import com.tekthar.graphiti.search.SearchConfig;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;

/** Shared helpers for the acceptance tests. */
final class Support {
    static final OffsetDateTime JAN = OffsetDateTime.of(2026, 1, 10, 9, 0, 0, 0, ZoneOffset.UTC);
    static final OffsetDateTime MAR = OffsetDateTime.of(2026, 3, 1, 9, 0, 0, 0, ZoneOffset.UTC);
    static final OffsetDateTime JUN = OffsetDateTime.of(2026, 6, 1, 9, 0, 0, 0, ZoneOffset.UTC);

    static final Duration WAIT_LIMIT = Duration.ofSeconds(30);

    /** Facts, entities and episodes, keyword and vector search, no reranking model. */
    static final SearchConfig EVERYTHING = SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF.toBuilder().limit(50)
            .build();

    /** Keyword search only (BM25 in process, PostgreSQL text search) over facts, entities and episodes. */
    static final SearchConfig KEYWORD_ONLY = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.builder().searchMethods(EdgeSearchMethod.BM25).build())
            .nodeConfig(NodeSearchConfig.builder().searchMethods(NodeSearchMethod.BM25).build())
            .episodeConfig(EpisodeSearchConfig.builder().searchMethods(EpisodeSearchMethod.BM25).build())
            .limit(50)
            .build();

    private Support() {
    }

    static AddEpisodeResults add(Harness h, String group, String body, OffsetDateTime referenceTime) {
        return add(h, group, body, referenceTime, null, null, null);
    }

    static AddEpisodeResults add(Harness h, String group, String body, OffsetDateTime referenceTime,
            Map<String, Object> metadata) {
        return add(h, group, body, referenceTime, metadata, null, null);
    }

    static AddEpisodeResults add(Harness h, String group, String body, OffsetDateTime referenceTime,
            Map<String, Object> metadata, String uuid, CancellationToken cancellationToken) {
        return join(h.graphiti.addEpisode(request(group, body, referenceTime, metadata, uuid), cancellationToken));
    }

    static AddEpisodeRequest request(String group, String body, OffsetDateTime referenceTime,
            Map<String, Object> metadata, String uuid) {
        return AddEpisodeRequest.builder("episode", body, "chat message", referenceTime).source(EpisodeType.MESSAGE)
                .groupId(group).uuid(uuid).episodeMetadata(metadata).build();
    }

    static List<EntityEdge> facts(Harness h, String... groups) {
        return h.graphiti.getEdges().getEntity().getByGroupIds(Arrays.asList(groups)).join();
    }

    static List<EntityNode> entities(Harness h, String... groups) {
        return h.graphiti.getNodes().getEntity().getByGroupIds(Arrays.asList(groups)).join();
    }

    static List<EpisodicNode> episodes(Harness h, String... groups) {
        return h.graphiti.getNodes().getEpisode().getByGroupIds(Arrays.asList(groups)).join();
    }

    /** Waits for a future, rethrowing what it failed with (not the {@link CompletionException} around it). */
    static <T> T join(java.util.concurrent.CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw e;
        }
    }

    /** Waits for a future at most {@link #WAIT_LIMIT}. */
    static <T> T await(java.util.concurrent.CompletableFuture<T> future) {
        try {
            return future.get(WAIT_LIMIT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("Timed out after " + WAIT_LIMIT, e);
        }
    }

    /** The one item matching {@code predicate}, as xUnit's {@code Assert.Single}. */
    static <T> T single(Collection<T> items, Predicate<? super T> predicate) {
        List<T> matches = new ArrayList<>();
        for (T item : items) {
            if (predicate.test(item)) {
                matches.add(item);
            }
        }
        if (matches.size() != 1) {
            fail("Expected exactly one match, found " + matches.size() + " in " + items);
        }
        return matches.get(0);
    }

    static <T> T single(Collection<T> items) {
        assertEquals(1, items.size(), () -> "Expected exactly one item in " + items);
        return items.iterator().next();
    }

    static <T> boolean any(Collection<T> items, Predicate<? super T> predicate) {
        for (T item : items) {
            if (predicate.test(item)) {
                return true;
            }
        }
        return false;
    }

    static boolean sameInstant(OffsetDateTime a, OffsetDateTime b) {
        return a == null ? b == null : b != null && a.isEqual(b);
    }

    /** An access filter that hides some episodes. */
    static final class HideEpisodes implements EpisodeAccessFilter {
        private final Set<String> hidden;

        HideEpisodes(String... hidden) {
            this.hidden = new HashSet<>(Arrays.asList(hidden));
        }

        @Override
        public Set<String> getReadableEpisodeUuids(Collection<String> episodeUuids,
                CancellationToken cancellationToken) {
            Set<String> readable = new HashSet<>();
            for (String uuid : episodeUuids) {
                if (!hidden.contains(uuid)) {
                    readable.add(uuid);
                }
            }
            return readable;
        }
    }
}
