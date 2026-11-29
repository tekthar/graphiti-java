// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/ParityRun.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.AddEpisodeBulkRequest;
import com.tekthar.graphiti.AddEpisodeRequest;
import com.tekthar.graphiti.AdvancedSearchOptions;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.Graphiti;
import com.tekthar.graphiti.RawEpisode;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import com.tekthar.graphiti.search.SearchResults;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Runs a parity dataset through graphiti-java on recorded upstream answers, as {@code run_upstream.py} does. */
final class ParityRun {
    private ParityRun() {
    }

    /** What one implementation produced for a dataset, in the shape {@code run_upstream.py} writes. */
    static final class ParityResult {
        final List<ParityEntity> entities;
        final List<ParityFact> facts;
        final List<ParitySearch> searches;

        ParityResult(List<ParityEntity> entities, List<ParityFact> facts, List<ParitySearch> searches) {
            this.entities = entities;
            this.facts = facts;
            this.searches = searches;
        }

        /** Reads {@code <dataset>.upstream.json}. */
        static ParityResult loadUpstream(String dataset) {
            JsonNode root = Recording.ParityPaths.read(Recording.ParityPaths.upstream(dataset));
            List<ParityEntity> entities = new ArrayList<>();
            for (JsonNode e : root.get("entities")) {
                List<String> labels = strings(e.get("labels"));
                Collections.sort(labels);
                JsonNode summary = e.get("summary");
                entities.add(new ParityEntity(e.get("name").asText(), labels,
                        summary == null || summary.isNull() ? "" : summary.asText()));
            }
            List<ParityFact> facts = new ArrayList<>();
            for (JsonNode f : root.get("facts")) {
                facts.add(new ParityFact(f.get("source").asText(), f.get("name").asText(), f.get("target").asText(),
                        f.get("fact").asText(), parseDate(f.get("valid_at")), parseDate(f.get("invalid_at")),
                        f.get("expired").asBoolean()));
            }
            List<ParitySearch> searches = new ArrayList<>();
            for (JsonNode s : root.get("searches")) {
                searches.add(new ParitySearch(s.get("query").asText(), strings(s.get("facts")),
                        strings(s.get("combined_nodes")), strings(s.get("combined_edges"))));
            }
            return new ParityResult(entities, facts, searches);
        }

        private static List<String> strings(JsonNode array) {
            List<String> result = new ArrayList<>();
            for (JsonNode x : array) {
                result.add(x.asText());
            }
            return result;
        }

        private static Instant parseDate(JsonNode value) {
            return value == null || value.isNull() ? null : OffsetDateTime.parse(value.asText()).toInstant();
        }
    }

    /** An entity as compared. Labels are sorted. */
    static final class ParityEntity {
        final String name;
        final List<String> labels;
        final String summary;

        ParityEntity(String name, List<String> labels, String summary) {
            this.name = name;
            this.labels = labels;
            this.summary = summary;
        }
    }

    /** A fact as compared: equal when every field is (dates as instants, as .NET's DateTimeOffset equality). */
    static final class ParityFact {
        final String source;
        final String name;
        final String target;
        final String fact;
        final Instant validAt;
        final Instant invalidAt;
        final boolean expired;

        ParityFact(String source, String name, String target, String fact, Instant validAt, Instant invalidAt,
                boolean expired) {
            this.source = source;
            this.name = name;
            this.target = target;
            this.fact = fact;
            this.validAt = validAt;
            this.invalidAt = invalidAt;
            this.expired = expired;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof ParityFact)) {
                return false;
            }
            ParityFact f = (ParityFact) o;
            return source.equals(f.source) && name.equals(f.name) && target.equals(f.target) && fact.equals(f.fact)
                    && Objects.equals(validAt, f.validAt) && Objects.equals(invalidAt, f.invalidAt)
                    && expired == f.expired;
        }

        @Override
        public int hashCode() {
            return Objects.hash(source, name, target, fact, validAt, invalidAt, expired);
        }
    }

    /** One query's results. */
    static final class ParitySearch {
        final String query;
        final List<String> facts;
        final List<String> combinedNodes;
        final List<String> combinedEdges;

        ParitySearch(String query, List<String> facts, List<String> combinedNodes, List<String> combinedEdges) {
            this.query = query;
            this.facts = facts;
            this.combinedNodes = combinedNodes;
            this.combinedEdges = combinedEdges;
        }
    }

    /** A parity dataset. */
    static final class ParityDataset {
        final String name;
        final String groupId;
        final List<ParityEpisode> episodes;
        final List<String> queries;

        ParityDataset(String name, String groupId, List<ParityEpisode> episodes, List<String> queries) {
            this.name = name;
            this.groupId = groupId;
            this.episodes = episodes;
            this.queries = queries;
        }

        /** Reads {@code parity/datasets/<name>.json}. */
        static ParityDataset load(String name) {
            JsonNode root = Recording.ParityPaths.read(Recording.ParityPaths.dataset(name));
            List<ParityEpisode> episodes = new ArrayList<>();
            for (JsonNode e : root.get("episodes")) {
                episodes.add(new ParityEpisode(e.get("name").asText(),
                        EpisodeType.fromStorageName(e.get("source").asText()), e.get("source_description").asText(),
                        OffsetDateTime.parse(e.get("reference_time").asText()), e.get("content").asText()));
            }
            List<String> queries = new ArrayList<>();
            for (JsonNode q : root.get("queries")) {
                queries.add(q.asText());
            }
            return new ParityDataset(root.get("name").asText(), root.get("group_id").asText(), episodes, queries);
        }
    }

    /** One episode of a dataset. */
    static final class ParityEpisode {
        final String name;
        final EpisodeType source;
        final String sourceDescription;
        final OffsetDateTime referenceTime;
        final String content;

        ParityEpisode(String name, EpisodeType source, String sourceDescription, OffsetDateTime referenceTime,
                String content) {
            this.name = name;
            this.source = source;
            this.sourceDescription = sourceDescription;
            this.referenceTime = referenceTime;
            this.content = content;
        }
    }

    /** The port's result and the replay clients it ran with. */
    static final class Outcome {
        final ParityResult result;
        final Replay.ReplayLLMClient llm;
        final Replay.ReplayEmbedder embedder;

        Outcome(ParityResult result, Replay.ReplayLLMClient llm, Replay.ReplayEmbedder embedder) {
            this.result = result;
            this.llm = llm;
            this.embedder = embedder;
        }
    }

    /** The recording name of a dataset run in bulk mode ({@code run_upstream.py --bulk}). */
    static String bulkRecording(String datasetName) {
        return datasetName + "-bulk";
    }

    /** The embedder of the latest run, for diagnostics when a run fails. */
    static volatile Replay.ReplayEmbedder lastEmbedder;

    /**
     * Ingests the dataset and runs its queries, as {@code run_upstream.py} does.
     *
     * @param datasetName the dataset
     * @param driver storage; closed at the end
     * @param onCreated called with the replay client before ingestion
     * @param bulk ingest with one {@link Graphiti#addEpisodeBulk} call, as {@code run_upstream.py --bulk}, replaying
     *     {@code <dataset>-bulk}
     */
    static Outcome run(String datasetName, GraphDriver driver, Consumer<Replay.ReplayLLMClient> onCreated,
            boolean bulk) {
        ParityDataset dataset = ParityDataset.load(datasetName);
        Recording recording = Recording.load(bulk ? bulkRecording(datasetName) : datasetName);
        Replay.ReplayLLMClient llm = new Replay.ReplayLLMClient(recording);
        if (onCreated != null) {
            onCreated.accept(llm);
        }
        Replay.ReplayEmbedder embedder = new Replay.ReplayEmbedder(recording);
        lastEmbedder = embedder;
        try (Graphiti graphiti = Graphiti.builder(driver).llmClient(llm).embedder(embedder)
                .crossEncoder(new NoCrossEncoder()).build()) {
            graphiti.buildIndicesAndConstraints().join();
            driver.graphOps().clearData(Collections.singletonList(dataset.groupId));

            if (bulk) {
                List<RawEpisode> raw = new ArrayList<>();
                for (ParityEpisode episode : dataset.episodes) {
                    raw.add(RawEpisode.builder(episode.name, episode.content, episode.sourceDescription,
                            episode.source, episode.referenceTime).build());
                }
                graphiti.addEpisodeBulk(AddEpisodeBulkRequest.builder(raw).groupId(dataset.groupId).build()).join();
            } else {
                for (ParityEpisode episode : dataset.episodes) {
                    graphiti.addEpisode(AddEpisodeRequest.builder(episode.name, episode.content,
                            episode.sourceDescription, episode.referenceTime).source(episode.source)
                            .groupId(dataset.groupId).build()).join();
                }
            }

            List<String> groups = Collections.singletonList(dataset.groupId);
            List<EntityNode> nodes = driver.entityNodeOps().getByGroupIds(groups);
            Map<String, String> names = new HashMap<>();
            for (EntityNode n : nodes) {
                names.put(n.getUuid(), n.getName());
            }
            List<EntityEdge> edges = driver.entityEdgeOps().getByGroupIds(groups);

            List<ParitySearch> searches = new ArrayList<>();
            for (String query : dataset.queries) {
                List<EntityEdge> facts = graphiti.search(query,
                        SearchOptions.builder().groupIds(groups).numResults(5).build()).join();
                SearchResults combined = graphiti.search(query, SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF,
                        AdvancedSearchOptions.builder().groupIds(groups).build()).join();
                List<String> factTexts = new ArrayList<>();
                for (EntityEdge e : facts) {
                    factTexts.add(e.getFact());
                }
                List<String> nodeNames = new ArrayList<>();
                for (EntityNode n : combined.getNodes()) {
                    nodeNames.add(n.getName());
                }
                List<String> edgeTexts = new ArrayList<>();
                for (EntityEdge e : combined.getEdges()) {
                    edgeTexts.add(e.getFact());
                }
                searches.add(new ParitySearch(query, factTexts, nodeNames, edgeTexts));
            }

            List<ParityEntity> entities = new ArrayList<>();
            for (EntityNode n : nodes) {
                List<String> labels = new ArrayList<>(n.getLabels());
                Collections.sort(labels);
                entities.add(new ParityEntity(n.getName(), labels, n.getSummary() == null ? "" : n.getSummary()));
            }
            entities.sort(Comparator.comparing(e -> e.name));

            List<ParityFact> parityFacts = new ArrayList<>();
            for (EntityEdge e : edges) {
                parityFacts.add(new ParityFact(names.getOrDefault(e.getSourceNodeUuid(), e.getSourceNodeUuid()),
                        e.getName(), names.getOrDefault(e.getTargetNodeUuid(), e.getTargetNodeUuid()), e.getFact(),
                        instant(e.getValidAt()), instant(e.getInvalidAt()), e.getExpiredAt() != null));
            }
            parityFacts.sort(Comparator.<ParityFact, String>comparing(f -> f.source).thenComparing(f -> f.name)
                    .thenComparing(f -> f.target).thenComparing(f -> f.fact));

            return new Outcome(new ParityResult(entities, parityFacts, searches), llm, embedder);
        }
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static final class NoCrossEncoder extends CrossEncoderClient {
        @Override
        public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
            throw new Replay.UnrecordedCallException("The parity datasets don't use the cross-encoder.");
        }
    }
}
