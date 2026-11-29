// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemoryGraphDriver.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.inmemory;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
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
import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.driver.inprocess.RecordCopies;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.Node;
import com.tekthar.graphiti.models.SagaNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * A graph driver that keeps the whole graph in process memory: the zero-install option for tests, demos and small
 * apps. It implements the full {@link GraphDriver} contract and is thread-safe.
 *
 * <p>Full-text search ranks with Okapi BM25 (k1 = 1.2, b = 0.75) over terms split like Lucene's standard tokenizer,
 * scoring each indexed field separately and summing, as Lucene does for upstream's Neo4j indexes. Similarity search
 * is exact cosine similarity over every stored vector. The search runs in
 * {@link com.tekthar.graphiti.driver.inprocess.InProcessSearchOperations}, which other drivers can reuse.
 *
 * <p>Every call takes one lock, so readers and writers never see a half-applied change; searches scan the whole
 * graph, which suits graphs up to tens of thousands of records. The graph can be saved to and loaded from a JSON file
 * with {@link #saveToFile} and {@link #loadFromFile}; the file has the same shape as graphiti-net's.
 */
public final class InMemoryGraphDriver implements GraphDriver {
    /** The provider name, {@code memory}. */
    public static final String PROVIDER_NAME = "memory";

    private static final int CURRENT_VERSION = 1;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)
            .disable(JsonParser.Feature.AUTO_CLOSE_SOURCE);

    private final InMemoryStore store = new InMemoryStore();
    private final EpisodeNodeOperations episodeNodeOps = new InMemoryRecordOperations.EpisodeNodeOps(store);
    private final EntityNodeOperations entityNodeOps = new InMemoryRecordOperations.EntityNodeOps(store);
    private final CommunityNodeOperations communityNodeOps = new InMemoryRecordOperations.CommunityNodeOps(store);
    private final SagaNodeOperations sagaNodeOps = new InMemoryRecordOperations.SagaNodeOps(store);
    private final EpisodicEdgeOperations episodicEdgeOps = new InMemoryRecordOperations.EpisodicEdgeOps(store);
    private final EntityEdgeOperations entityEdgeOps = new InMemoryRecordOperations.EntityEdgeOps(store);
    private final CommunityEdgeOperations communityEdgeOps = new InMemoryRecordOperations.CommunityEdgeOps(store);
    private final HasEpisodeEdgeOperations hasEpisodeEdgeOps = new InMemoryRecordOperations.HasEpisodeEdgeOps(store);
    private final NextEpisodeEdgeOperations nextEpisodeEdgeOps =
            new InMemoryRecordOperations.NextEpisodeEdgeOps(store);
    private final SearchOperations searchOps = new InMemorySearchOperations(store);
    private final GraphMaintenanceOperations graphOps = new InMemoryGraphMaintenanceOperations(store);

    /** Creates an empty graph. */
    public InMemoryGraphDriver() {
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

    /** Saves every record under one lock, so readers see all of them or none. */
    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        Objects.requireNonNull(episodicNodes, "episodicNodes");
        Objects.requireNonNull(episodicEdges, "episodicEdges");
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(entityEdges, "entityEdges");

        List<EpisodicNode> episodes = map(episodicNodes, RecordCopies::copy);
        List<EntityNode> entities = map(entityNodes, n -> RecordCopies.copy(n, true));
        List<EpisodicEdge> mentions = map(episodicEdges, RecordCopies::copy);
        List<EntityEdge> facts = map(entityEdges, e -> RecordCopies.copy(e, true));
        synchronized (store.gate) {
            putNodes(store.episodes, episodes);
            putNodes(store.entities, entities);
            putEdges(store.episodicEdges, mentions);
            putEdges(store.entityEdges, facts);
        }
    }

    // ------------------------------------------------------------------------------------------------ persistence

    /** Writes the whole graph, embeddings included, to a JSON stream. The stream is not closed. */
    public void save(OutputStream stream) throws IOException {
        save(stream, CancellationToken.NONE);
    }

    /**
     * Writes the whole graph, embeddings included, to a JSON stream. The stream is not closed.
     *
     * @throws java.util.concurrent.CancellationException {@code cancellationToken} was cancelled
     */
    public void save(OutputStream stream, CancellationToken cancellationToken) throws IOException {
        Objects.requireNonNull(stream, "stream");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        ObjectNode snapshot;
        synchronized (store.gate) {
            snapshot = Snapshot.write(store);
        }
        token.throwIfCancellationRequested();
        MAPPER.writeValue(stream, snapshot);
    }

    /**
     * Writes the whole graph, embeddings included, to a JSON file, replacing it if it exists. The file is written next
     * to {@code path} first and then moved over it, so a failed or cancelled save leaves the previous file intact.
     */
    public void saveToFile(Path path) throws IOException {
        saveToFile(path, CancellationToken.NONE);
    }

    /** As {@link #saveToFile(Path)}, checking {@code cancellationToken}. */
    public void saveToFile(Path path, CancellationToken cancellationToken) throws IOException {
        Objects.requireNonNull(path, "path");
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            try (OutputStream stream = Files.newOutputStream(temporary)) {
                save(stream, cancellationToken);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException | Error e) {
            Files.deleteIfExists(temporary);
            throw e;
        }
    }

    /** As {@link #saveToFile(Path)}. */
    public void saveToFile(String path) throws IOException {
        saveToFile(Path.of(Objects.requireNonNull(path, "path")));
    }

    /**
     * Reads a graph written by {@link #save}. The stream is not closed.
     *
     * @throws IOException the stream cannot be read, or holds no graph or an unsupported file version
     */
    public static InMemoryGraphDriver load(InputStream stream) throws IOException {
        Objects.requireNonNull(stream, "stream");
        JsonNode root = MAPPER.readTree(stream);
        if (root == null || !root.isObject()) {
            throw new IOException("The stream holds no graph.");
        }
        JsonNode version = root.get("Version");
        int fileVersion = version == null ? CURRENT_VERSION : version.asInt(-1);
        if (fileVersion != CURRENT_VERSION) {
            throw new IOException("Unsupported in-memory graph file version " + (version == null ? "" : version)
                    + ".");
        }

        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        try {
            Snapshot.read(root, driver.store);
        } catch (IllegalArgumentException | NullPointerException | DateTimeParseException
                | UnsupportedOperationException e) {
            throw new IOException("The in-memory graph file is not valid: " + e.getMessage(), e);
        }
        return driver;
    }

    /** Reads a graph written by {@link #saveToFile}. */
    public static InMemoryGraphDriver loadFromFile(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream stream = Files.newInputStream(path)) {
            return load(stream);
        }
    }

    /** As {@link #loadFromFile(Path)}. */
    public static InMemoryGraphDriver loadFromFile(String path) throws IOException {
        return loadFromFile(Path.of(Objects.requireNonNull(path, "path")));
    }

    /** Nothing to release. */
    @Override
    public void close() {
    }

    private static <T, R> List<R> map(List<T> items, Function<T, R> copy) {
        List<R> result = new ArrayList<>(items.size());
        for (T item : items) {
            result.add(copy.apply(item));
        }
        return result;
    }

    private static <T extends Node> void putNodes(Map<String, T> items, List<T> values) {
        for (T value : values) {
            items.put(value.getUuid(), value);
        }
    }

    private static <T extends Edge> void putEdges(Map<String, T> items, List<T> values) {
        for (T value : values) {
            items.put(value.getUuid(), value);
        }
    }

    /**
     * The JSON file: {@code {"Version": 1, "Episodes": [...], "Entities": [...], ...}} with graphiti-net's property
     * names, episode types by their .NET enum names and timestamps in ISO 8601.
     */
    private static final class Snapshot {
        private Snapshot() {
        }

        static ObjectNode write(InMemoryStore store) {
            ObjectNode root = MAPPER.createObjectNode();
            root.put("Version", CURRENT_VERSION);
            ArrayNode episodes = root.putArray("Episodes");
            for (EpisodicNode n : store.episodes.values()) {
                ObjectNode o = node(episodes.addObject(), n);
                o.put("Source", enumName(n.getSource()));
                o.put("SourceDescription", n.getSourceDescription());
                o.put("Content", n.getContent());
                o.put("ValidAt", time(n.getValidAt()));
                strings(o.putArray("EntityEdges"), n.getEntityEdges());
                o.set("EpisodeMetadata", MAPPER.valueToTree(n.getEpisodeMetadata()));
            }
            ArrayNode entities = root.putArray("Entities");
            for (EntityNode n : store.entities.values()) {
                ObjectNode o = node(entities.addObject(), n);
                vector(o, "NameEmbedding", n.getNameEmbedding());
                o.put("Summary", n.getSummary());
                o.set("Attributes", MAPPER.valueToTree(n.getAttributes()));
            }
            ArrayNode communities = root.putArray("Communities");
            for (CommunityNode n : store.communities.values()) {
                ObjectNode o = node(communities.addObject(), n);
                vector(o, "NameEmbedding", n.getNameEmbedding());
                o.put("Summary", n.getSummary());
            }
            ArrayNode sagas = root.putArray("Sagas");
            for (SagaNode n : store.sagas.values()) {
                ObjectNode o = node(sagas.addObject(), n);
                o.put("Summary", n.getSummary());
                o.put("FirstEpisodeUuid", n.getFirstEpisodeUuid());
                o.put("LastEpisodeUuid", n.getLastEpisodeUuid());
                o.put("LastSummarizedAt", time(n.getLastSummarizedAt()));
                o.put("LastSummarizedEpisodeValidAt", time(n.getLastSummarizedEpisodeValidAt()));
            }
            plainEdges(root.putArray("EpisodicEdges"), store.episodicEdges.values());
            ArrayNode facts = root.putArray("EntityEdges");
            for (EntityEdge e : store.entityEdges.values()) {
                ObjectNode o = edge(facts.addObject(), e);
                o.put("Name", e.getName());
                o.put("Fact", e.getFact());
                vector(o, "FactEmbedding", e.getFactEmbedding());
                strings(o.putArray("Episodes"), e.getEpisodes());
                o.put("ExpiredAt", time(e.getExpiredAt()));
                o.put("ValidAt", time(e.getValidAt()));
                o.put("InvalidAt", time(e.getInvalidAt()));
                o.put("ReferenceTime", time(e.getReferenceTime()));
                o.set("Attributes", MAPPER.valueToTree(e.getAttributes()));
            }
            plainEdges(root.putArray("CommunityEdges"), store.communityEdges.values());
            plainEdges(root.putArray("HasEpisodeEdges"), store.hasEpisodeEdges.values());
            plainEdges(root.putArray("NextEpisodeEdges"), store.nextEpisodeEdges.values());
            return root;
        }

        static void read(JsonNode root, InMemoryStore store) {
            List<EpisodicNode> episodes = new ArrayList<>();
            for (JsonNode o : array(root, "Episodes")) {
                EpisodicNode n = new EpisodicNode(text(o, "Name"), text(o, "GroupId"),
                        parseEnum(text(o, "Source")), text(o, "SourceDescription"), text(o, "Content"),
                        requiredTime(o, "ValidAt"));
                readNode(o, n);
                n.setEntityEdges(stringList(o, "EntityEdges"));
                JsonNode metadata = o.get("EpisodeMetadata");
                n.setEpisodeMetadata(metadata == null || metadata.isNull() ? null : objectMap(metadata));
                episodes.add(RecordCopies.copy(n));
            }
            List<EntityNode> entities = new ArrayList<>();
            for (JsonNode o : array(root, "Entities")) {
                EntityNode n = new EntityNode(text(o, "Name"), text(o, "GroupId"));
                readNode(o, n);
                n.setNameEmbedding(readVector(o, "NameEmbedding"));
                n.setSummary(textOr(o, "Summary", ""));
                JsonNode attributes = o.get("Attributes");
                if (attributes != null && !attributes.isNull()) {
                    n.setAttributes(objectMap(attributes));
                }
                entities.add(RecordCopies.copy(n, true));
            }
            List<CommunityNode> communities = new ArrayList<>();
            for (JsonNode o : array(root, "Communities")) {
                CommunityNode n = new CommunityNode(text(o, "Name"), text(o, "GroupId"));
                readNode(o, n);
                n.setNameEmbedding(readVector(o, "NameEmbedding"));
                n.setSummary(textOr(o, "Summary", ""));
                communities.add(RecordCopies.copy(n, true));
            }
            List<SagaNode> sagas = new ArrayList<>();
            for (JsonNode o : array(root, "Sagas")) {
                SagaNode n = new SagaNode(text(o, "Name"), text(o, "GroupId"));
                readNode(o, n);
                n.setSummary(textOr(o, "Summary", ""));
                n.setFirstEpisodeUuid(textOr(o, "FirstEpisodeUuid", null));
                n.setLastEpisodeUuid(textOr(o, "LastEpisodeUuid", null));
                n.setLastSummarizedAt(optionalTime(o, "LastSummarizedAt"));
                n.setLastSummarizedEpisodeValidAt(optionalTime(o, "LastSummarizedEpisodeValidAt"));
                sagas.add(RecordCopies.copy(n));
            }
            List<EpisodicEdge> mentions = new ArrayList<>();
            for (JsonNode o : array(root, "EpisodicEdges")) {
                EpisodicEdge e = new EpisodicEdge(text(o, "GroupId"), text(o, "SourceNodeUuid"),
                        text(o, "TargetNodeUuid"), requiredTime(o, "CreatedAt"));
                e.setUuid(text(o, "Uuid"));
                mentions.add(RecordCopies.copy(e));
            }
            List<EntityEdge> facts = new ArrayList<>();
            for (JsonNode o : array(root, "EntityEdges")) {
                EntityEdge e = new EntityEdge(text(o, "GroupId"), text(o, "SourceNodeUuid"),
                        text(o, "TargetNodeUuid"), requiredTime(o, "CreatedAt"), text(o, "Name"), text(o, "Fact"));
                e.setUuid(text(o, "Uuid"));
                e.setFactEmbedding(readVector(o, "FactEmbedding"));
                e.setEpisodes(stringList(o, "Episodes"));
                e.setExpiredAt(optionalTime(o, "ExpiredAt"));
                e.setValidAt(optionalTime(o, "ValidAt"));
                e.setInvalidAt(optionalTime(o, "InvalidAt"));
                e.setReferenceTime(optionalTime(o, "ReferenceTime"));
                JsonNode attributes = o.get("Attributes");
                if (attributes != null && !attributes.isNull()) {
                    e.setAttributes(objectMap(attributes));
                }
                facts.add(RecordCopies.copy(e, true));
            }
            List<CommunityEdge> memberships = new ArrayList<>();
            for (JsonNode o : array(root, "CommunityEdges")) {
                CommunityEdge e = new CommunityEdge(text(o, "GroupId"), text(o, "SourceNodeUuid"),
                        text(o, "TargetNodeUuid"), requiredTime(o, "CreatedAt"));
                e.setUuid(text(o, "Uuid"));
                memberships.add(RecordCopies.copy(e));
            }
            List<HasEpisodeEdge> hasEpisodes = new ArrayList<>();
            for (JsonNode o : array(root, "HasEpisodeEdges")) {
                HasEpisodeEdge e = new HasEpisodeEdge(text(o, "GroupId"), text(o, "SourceNodeUuid"),
                        text(o, "TargetNodeUuid"), requiredTime(o, "CreatedAt"));
                e.setUuid(text(o, "Uuid"));
                hasEpisodes.add(RecordCopies.copy(e));
            }
            List<NextEpisodeEdge> nextEpisodes = new ArrayList<>();
            for (JsonNode o : array(root, "NextEpisodeEdges")) {
                NextEpisodeEdge e = new NextEpisodeEdge(text(o, "GroupId"), text(o, "SourceNodeUuid"),
                        text(o, "TargetNodeUuid"), requiredTime(o, "CreatedAt"));
                e.setUuid(text(o, "Uuid"));
                nextEpisodes.add(RecordCopies.copy(e));
            }

            synchronized (store.gate) {
                putNodes(store.episodes, episodes);
                putNodes(store.entities, entities);
                putNodes(store.communities, communities);
                putNodes(store.sagas, sagas);
                putEdges(store.episodicEdges, mentions);
                putEdges(store.entityEdges, facts);
                putEdges(store.communityEdges, memberships);
                putEdges(store.hasEpisodeEdges, hasEpisodes);
                putEdges(store.nextEpisodeEdges, nextEpisodes);
            }
        }

        private static ObjectNode node(ObjectNode o, Node n) {
            o.put("Uuid", n.getUuid());
            o.put("Name", n.getName());
            o.put("GroupId", n.getGroupId());
            strings(o.putArray("Labels"), n.getLabels());
            o.put("CreatedAt", time(n.getCreatedAt()));
            return o;
        }

        private static void readNode(JsonNode o, Node n) {
            n.setUuid(text(o, "Uuid"));
            n.setLabels(stringList(o, "Labels"));
            OffsetDateTime created = optionalTime(o, "CreatedAt");
            if (created != null) {
                n.setCreatedAt(created);
            }
        }

        private static ObjectNode edge(ObjectNode o, Edge e) {
            o.put("Uuid", e.getUuid());
            o.put("GroupId", e.getGroupId());
            o.put("SourceNodeUuid", e.getSourceNodeUuid());
            o.put("TargetNodeUuid", e.getTargetNodeUuid());
            o.put("CreatedAt", time(e.getCreatedAt()));
            return o;
        }

        private static void plainEdges(ArrayNode array, Iterable<? extends Edge> edges) {
            for (Edge e : edges) {
                edge(array.addObject(), e);
            }
        }

        private static void strings(ArrayNode array, List<String> values) {
            for (String value : values) {
                array.add(value);
            }
        }

        private static void vector(ObjectNode o, String name, float[] vector) {
            if (vector == null) {
                o.putNull(name);
                return;
            }
            ArrayNode array = o.putArray(name);
            for (float value : vector) {
                array.add(value);
            }
        }

        private static String time(OffsetDateTime value) {
            return value == null ? null : JsonValues.TIMESTAMP_FORMAT.format(value);
        }

        // .NET's JsonStringEnumConverter writes the enum member names.
        private static String enumName(EpisodeType type) {
            switch (type) {
                case MESSAGE:
                    return "Message";
                case JSON:
                    return "Json";
                case TEXT:
                    return "Text";
                case FACT_TRIPLE:
                    return "FactTriple";
                default:
                    throw new IllegalArgumentException("Episode type " + type);
            }
        }

        private static EpisodeType parseEnum(String name) {
            for (EpisodeType type : EpisodeType.values()) {
                if (enumName(type).equals(name) || type.toStorageName().equals(name)) {
                    return type;
                }
            }
            throw new IllegalArgumentException("Unknown episode type " + name);
        }

        private static Iterable<JsonNode> array(JsonNode root, String name) {
            JsonNode node = root.get(name);
            if (node == null || node.isNull()) {
                return new ArrayList<>();
            }
            if (!node.isArray()) {
                throw new IllegalArgumentException(name + " is not an array");
            }
            return node;
        }

        private static String text(JsonNode o, String name) {
            JsonNode value = o.get(name);
            if (value == null || !value.isTextual()) {
                throw new IllegalArgumentException("missing " + name);
            }
            return value.textValue();
        }

        private static String textOr(JsonNode o, String name, String fallback) {
            JsonNode value = o.get(name);
            return value == null || value.isNull() ? fallback : value.asText();
        }

        private static OffsetDateTime requiredTime(JsonNode o, String name) {
            return OffsetDateTime.parse(text(o, name));
        }

        private static OffsetDateTime optionalTime(JsonNode o, String name) {
            JsonNode value = o.get(name);
            return value == null || value.isNull() ? null : OffsetDateTime.parse(value.asText());
        }

        private static List<String> stringList(JsonNode o, String name) {
            List<String> result = new ArrayList<>();
            for (JsonNode item : array(o, name)) {
                result.add(item.asText());
            }
            return result;
        }

        private static float[] readVector(JsonNode o, String name) {
            JsonNode value = o.get(name);
            if (value == null || value.isNull()) {
                return null;
            }
            float[] vector = new float[value.size()];
            Iterator<JsonNode> items = value.elements();
            for (int i = 0; items.hasNext(); i++) {
                vector[i] = items.next().floatValue();
            }
            return vector;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> objectMap(JsonNode value) {
            Object normalized = JsonValues.fromNode(value);
            if (!(normalized instanceof Map)) {
                throw new IllegalArgumentException("expected an object");
            }
            return (Map<String, Object>) normalized;
        }
    }
}
