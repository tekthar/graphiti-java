// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Search/FakeGraphDriver.cs (FakeEmbedder, FakeCrossEncoder,
// Make).

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.ToDoubleFunction;

/** Fake model clients and record builders for search tests. */
final class SearchFakes {
    private SearchFakes() {
    }

    /** An embedder that returns a fixed vector and records its inputs. */
    static final class FakeEmbedder extends EmbedderClient {
        final List<String> inputs = Collections.synchronizedList(new ArrayList<>());
        private final float[] vector;

        FakeEmbedder(float... vector) {
            this.vector = vector;
        }

        @Override
        public float[] create(String inputData, CancellationToken cancellationToken) {
            inputs.add(inputData);
            return vector;
        }
    }

    /** A cross-encoder scoring passages with a function, best first, recording what it saw. */
    static final class FakeCrossEncoder extends CrossEncoderClient {
        final List<String> rankedPassages = Collections.synchronizedList(new ArrayList<>());
        private final ToDoubleFunction<String> score;

        FakeCrossEncoder(ToDoubleFunction<String> score) {
            this.score = score;
        }

        @Override
        public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
            rankedPassages.addAll(passages);
            List<RankedPassage> ranked = new ArrayList<>();
            for (String passage : passages) {
                ranked.add(new RankedPassage(passage, score.applyAsDouble(passage)));
            }
            ranked.sort((a, b) -> Double.compare(b.getScore(), a.getScore()));
            return ranked;
        }
    }

    /** Builders for test records. */
    static final class Make {
        private Make() {
        }

        static EntityEdge edge(String uuid, String fact) {
            return edge(uuid, fact, "source", "target");
        }

        static EntityEdge edge(String uuid, String fact, String source) {
            return edge(uuid, fact, source, "target");
        }

        static EntityEdge edge(String uuid, String fact, String source, String target, String... episodes) {
            EntityEdge edge = new EntityEdge("group_1", source, target, OffsetDateTime.now(ZoneOffset.UTC),
                    "relates_to", fact);
            edge.setUuid(uuid);
            edge.setEpisodes(new ArrayList<>(Arrays.asList(episodes)));
            return edge;
        }

        static EntityEdge edgeWithEpisodes(String uuid, String fact, String... episodes) {
            return edge(uuid, fact, "source", "target", episodes);
        }

        static EntityNode node(String uuid) {
            return node(uuid, "");
        }

        static EntityNode node(String uuid, String name) {
            EntityNode node = new EntityNode(name.isEmpty() ? uuid : name, "1");
            node.setUuid(uuid);
            node.setLabels(Collections.singletonList("Entity"));
            return node;
        }

        static EpisodicNode episode(String uuid, String content) {
            EpisodicNode episode = new EpisodicNode(uuid, "group_1", EpisodeType.TEXT, "test", content,
                    OffsetDateTime.now(ZoneOffset.UTC));
            episode.setUuid(uuid);
            return episode;
        }

        static CommunityNode community(String uuid, String name) {
            CommunityNode community = new CommunityNode(name, "group_1");
            community.setUuid(uuid);
            return community;
        }
    }
}
