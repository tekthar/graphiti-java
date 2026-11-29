// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.driver.GraphDriver;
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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;

/**
 * Lifecycle, record factories and assertions for the driver conformance suite. Drivers extend
 * {@link DriverConformanceSuite}, not this class.
 *
 * <p>JUnit creates one instance per test, so {@link #createDriver()} runs once per test and the driver is closed
 * after it ({@link #closeDriver}). Tests use only the public contract.
 *
 * <p><b>Shared databases.</b> Every test writes to fresh, unique group ids ({@link #newGroup()}) and searches only
 * those groups, so tests do not see each other's data and may run in parallel against one database. After each test,
 * its groups are removed with {@code graphOps().clearData}. A few tests exercise whole-graph behaviour (clearing
 * everything, removing every community, searching every group); they check something only when {@link #isIsolated()}
 * is {@code true}.
 *
 * <p><b>Precision.</b> Timestamps used by the tests have millisecond precision, and embeddings are small unit vectors
 * padded with zeros to {@link #embeddingDimension()}.
 */
public abstract class DriverConformanceSupport {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final AtomicInteger NAME_COUNTER = new AtomicInteger();

    private final List<String> groups = new ArrayList<>();
    private GraphDriver driver;

    /**
     * Creates the driver for one test, with its schema in place (call {@code graphOps().buildIndicesAndConstraints}
     * here if the backend needs it). If {@link #isIsolated()} is {@code true} the driver must start empty and see no
     * other test's data.
     */
    protected abstract GraphDriver createDriver() throws Exception;

    /**
     * Releases the driver after a test, once its groups are cleared. The default calls {@link GraphDriver#close()};
     * override it when {@link #createDriver()} hands out one shared driver.
     */
    protected void closeDriver(GraphDriver driver) throws Exception {
        driver.close();
    }

    /**
     * Whether each driver from {@link #createDriver()} has a store of its own, so whole-graph tests may clear or read
     * everything. Return {@code false} when tests share one database; those tests then pass without checking
     * anything. The default is {@code true}.
     */
    protected boolean isIsolated() {
        return true;
    }

    /** The embedding size the backend stores (at least 3). Test vectors are padded with zeros. */
    protected int embeddingDimension() {
        return 3;
    }

    /**
     * Why the backend can't be tested here (for example, the database is unreachable), or {@code null}. When set,
     * every test is reported as skipped (aborted) instead of failing, and no driver is created.
     */
    protected String skipReason() {
        return null;
    }

    @BeforeEach
    void createDriverForTest() throws Exception {
        String reason = skipReason();
        Assumptions.assumeTrue(reason == null, reason);
        driver = createDriver();
    }

    @AfterEach
    void clearGroupsAndCloseDriver() throws Exception {
        if (driver == null) {
            return;
        }
        try {
            if (!groups.isEmpty()) {
                driver.graphOps().clearData(new ArrayList<>(groups));
            }
        } finally {
            closeDriver(driver);
            driver = null;
        }
    }

    /** The driver under test. */
    protected GraphDriver driver() {
        if (driver == null) {
            throw new IllegalStateException("The driver is not created yet.");
        }
        return driver;
    }

    /** A new group id, unique to this test run, cleared after the test. */
    protected String newGroup() {
        String group = "conformance-" + UUID.randomUUID().toString().replace("-", "");
        groups.add(group);
        return group;
    }

    /** A vector padded with zeros to {@link #embeddingDimension()}. */
    protected float[] vec(float... values) {
        float[] vector = new float[Math.max(embeddingDimension(), values.length)];
        System.arraycopy(values, 0, vector, 0, values.length);
        return vector;
    }

    /** A UTC time on day {@code day} of January 2025. */
    protected static OffsetDateTime day(int day) {
        return day(day, 0, 0);
    }

    /** A UTC time on day {@code day} of January 2025, at millisecond precision. */
    protected static OffsetDateTime day(int day, int hour, int minute) {
        return OffsetDateTime.of(2025, 1, day, hour, minute, 0, 0, ZoneOffset.UTC);
    }

    /** A word no other test uses, for full-text tests that search every group. */
    protected static String uniqueWord() {
        return "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /** A random id. */
    protected static String newUuid() {
        return UUID.randomUUID().toString();
    }

    /** A name unique to this test run. */
    protected static String nextName(String prefix) {
        return prefix + " " + NAME_COUNTER.incrementAndGet();
    }

    /** An ordered map of keys and values: {@code map("a", 1L, "b", "x")}. Values may be {@code null}. */
    protected static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

    /** A list that may hold {@code null}s. */
    protected static List<Object> list(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    // ---------------------------------------------------------------- record factories (not saved)

    private static OffsetDateTime nextCreatedAt() {
        return day(1).plusNanos((SEQUENCE.incrementAndGet() % 100_000) * 1_000_000L);
    }

    protected static EntityNode entity(String groupId, String name) {
        EntityNode node = new EntityNode(name, groupId);
        node.setCreatedAt(nextCreatedAt());
        return node;
    }

    protected static EntityNode entity(String groupId, String name, String summary) {
        EntityNode node = entity(groupId, name);
        node.setSummary(summary);
        return node;
    }

    protected static EntityNode entity(String groupId, String name, Consumer<EntityNode> init) {
        EntityNode node = entity(groupId, name);
        init.accept(node);
        return node;
    }

    protected static EntityEdge fact(String groupId, EntityNode source, EntityNode target) {
        return fact(groupId, source, target, "RELATES_TO", "");
    }

    protected static EntityEdge fact(String groupId, EntityNode source, EntityNode target, String name) {
        return fact(groupId, source, target, name, "");
    }

    protected static EntityEdge fact(String groupId, EntityNode source, EntityNode target, String name,
            String factText) {
        EntityEdge edge = new EntityEdge(groupId, source.getUuid(), target.getUuid(), nextCreatedAt(), name,
                factText.isEmpty() ? source.getName() + " " + name + " " + target.getName() : factText);
        return edge;
    }

    protected static EntityEdge fact(String groupId, EntityNode source, EntityNode target, String name,
            String factText, Consumer<EntityEdge> init) {
        EntityEdge edge = fact(groupId, source, target, name, factText);
        init.accept(edge);
        return edge;
    }

    protected static EpisodicNode episode(String groupId, String name) {
        return episode(groupId, name, "");
    }

    protected static EpisodicNode episode(String groupId, String name, String content) {
        EpisodicNode node = new EpisodicNode(name, groupId, EpisodeType.TEXT, "test",
                content.isEmpty() ? name : content, day(1));
        node.setCreatedAt(nextCreatedAt());
        return node;
    }

    protected static EpisodicNode episode(String groupId, String name, Consumer<EpisodicNode> init) {
        EpisodicNode node = episode(groupId, name);
        init.accept(node);
        return node;
    }

    protected static EpisodicNode episode(String groupId, String name, String content,
            Consumer<EpisodicNode> init) {
        EpisodicNode node = episode(groupId, name, content);
        init.accept(node);
        return node;
    }

    protected static CommunityNode community(String groupId, String name) {
        return community(groupId, name, null, "");
    }

    protected static CommunityNode community(String groupId, String name, float[] embedding) {
        return community(groupId, name, embedding, "");
    }

    protected static CommunityNode community(String groupId, String name, float[] embedding, String summary) {
        CommunityNode node = new CommunityNode(name, groupId);
        node.setNameEmbedding(embedding);
        node.setSummary(summary);
        node.setCreatedAt(nextCreatedAt());
        return node;
    }

    protected static SagaNode saga(String groupId, String name) {
        return saga(groupId, name, null);
    }

    protected static SagaNode saga(String groupId, String name, OffsetDateTime createdAt) {
        SagaNode node = new SagaNode(name, groupId);
        node.setCreatedAt(createdAt == null ? nextCreatedAt() : createdAt);
        return node;
    }

    protected static EpisodicEdge mention(String groupId, EpisodicNode episode, EntityNode entity) {
        return new EpisodicEdge(groupId, episode.getUuid(), entity.getUuid(), nextCreatedAt());
    }

    protected static CommunityEdge member(String groupId, CommunityNode community, Node member) {
        return new CommunityEdge(groupId, community.getUuid(), member.getUuid(), nextCreatedAt());
    }

    protected static HasEpisodeEdge hasEpisode(String groupId, SagaNode saga, EpisodicNode episode) {
        return new HasEpisodeEdge(groupId, saga.getUuid(), episode.getUuid(), nextCreatedAt());
    }

    protected static NextEpisodeEdge nextEpisode(String groupId, EpisodicNode from, EpisodicNode to) {
        return new NextEpisodeEdge(groupId, from.getUuid(), to.getUuid(), nextCreatedAt());
    }

    // ---------------------------------------------------------------- saving helpers

    protected void save(EntityNode... nodes) {
        driver().entityNodeOps().saveBulk(Arrays.asList(nodes));
    }

    protected void save(EntityEdge... edges) {
        driver().entityEdgeOps().saveBulk(Arrays.asList(edges));
    }

    protected void save(EpisodicNode... nodes) {
        driver().episodeNodeOps().saveBulk(Arrays.asList(nodes));
    }

    protected void save(EpisodicEdge... edges) {
        driver().episodicEdgeOps().saveBulk(Arrays.asList(edges));
    }

    protected void save(CommunityNode... nodes) {
        driver().communityNodeOps().saveBulk(Arrays.asList(nodes));
    }

    protected void save(CommunityEdge... edges) {
        driver().communityEdgeOps().saveBulk(Arrays.asList(edges));
    }

    protected void save(SagaNode... nodes) {
        driver().sagaNodeOps().saveBulk(Arrays.asList(nodes));
    }

    protected void save(HasEpisodeEdge... edges) {
        driver().hasEpisodeEdgeOps().saveBulk(Arrays.asList(edges));
    }

    protected void save(NextEpisodeEdge... edges) {
        driver().nextEpisodeEdgeOps().saveBulk(Arrays.asList(edges));
    }

    // ---------------------------------------------------------------- assertions

    /** The ids, in order. */
    protected static List<String> nodeIds(Collection<? extends Node> nodes) {
        return nodes.stream().map(Node::getUuid).collect(Collectors.toList());
    }

    /** The ids, in order. */
    protected static List<String> nodeIds(Node... nodes) {
        return nodeIds(Arrays.asList(nodes));
    }

    /** The ids, in order. */
    protected static List<String> edgeIds(Collection<? extends Edge> edges) {
        return edges.stream().map(Edge::getUuid).collect(Collectors.toList());
    }

    /** The ids, in order. */
    protected static List<String> edgeIds(Edge... edges) {
        return edgeIds(Arrays.asList(edges));
    }

    /** The values, sorted ({@link String#compareTo} order). */
    protected static List<String> sorted(Collection<String> values) {
        return values.stream().sorted().collect(Collectors.toList());
    }

    /** Asserts the same ids in any order, without duplicates. */
    protected static void assertSameSet(Collection<String> expected, Collection<String> actual) {
        assertEquals(actual.size(), new HashSet<>(actual).size(), "duplicates in " + actual);
        assertEquals(sorted(expected), sorted(actual));
    }

    /** Asserts the same nodes in any order, without duplicates. */
    protected static void assertSameNodes(List<? extends Node> expected, List<? extends Node> actual) {
        assertSameSet(nodeIds(expected), nodeIds(actual));
    }

    /** Asserts the same edges in any order, without duplicates. */
    protected static void assertSameEdges(List<? extends Edge> expected, List<? extends Edge> actual) {
        assertSameSet(edgeIds(expected), edgeIds(actual));
    }

    /** Asserts the same instant, returned in UTC (or both missing). */
    protected static void assertUtc(OffsetDateTime expected, OffsetDateTime actual) {
        if (expected == null) {
            assertNull(actual);
            return;
        }
        assertNotNull(actual);
        assertEquals(ZoneOffset.UTC, actual.getOffset());
        assertEquals(expected.toInstant(), actual.toInstant());
    }

    /** Asserts two value maps are equal as JSON (key order and number representation aside). */
    protected static void assertJsonEqual(Map<String, Object> expected, Map<String, Object> actual) {
        JsonNode expectedJson = expected == null ? MAPPER.nullNode() : MAPPER.valueToTree(expected);
        JsonNode actualJson = actual == null ? MAPPER.nullNode() : MAPPER.valueToTree(actual);
        assertTrue(expectedJson.equals((a, b) -> {
            if (a.isNumber() && b.isNumber()) {
                return Double.compare(a.doubleValue(), b.doubleValue());
            }
            return a.equals(b) ? 0 : 1;
        }, actualJson), "Expected " + expectedJson + " but got " + actualJson);
    }

    protected static void assertEntity(EntityNode expected, EntityNode actual) {
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getName(), actual.getName());
        assertEquals(expected.getGroupId(), actual.getGroupId());

        // Every entity carries the Entity label, as upstream.
        Set<String> labels = new LinkedHashSet<>(expected.getLabels());
        labels.add("Entity");
        assertSameSet(labels, actual.getLabels());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
        assertEquals(expected.getSummary(), actual.getSummary());
        assertNull(actual.getNameEmbedding());
        assertJsonEqual(expected.getAttributes(), actual.getAttributes());
    }

    protected static void assertFact(EntityEdge expected, EntityEdge actual) {
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getGroupId(), actual.getGroupId());
        assertEquals(expected.getSourceNodeUuid(), actual.getSourceNodeUuid());
        assertEquals(expected.getTargetNodeUuid(), actual.getTargetNodeUuid());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
        assertEquals(expected.getName(), actual.getName());
        assertEquals(expected.getFact(), actual.getFact());
        assertNull(actual.getFactEmbedding());
        assertEquals(expected.getEpisodes(), actual.getEpisodes());
        assertUtc(expected.getExpiredAt(), actual.getExpiredAt());
        assertUtc(expected.getValidAt(), actual.getValidAt());
        assertUtc(expected.getInvalidAt(), actual.getInvalidAt());
        assertUtc(expected.getReferenceTime(), actual.getReferenceTime());
        assertJsonEqual(expected.getAttributes(), actual.getAttributes());
    }

    protected static void assertEpisode(EpisodicNode expected, EpisodicNode actual) {
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getName(), actual.getName());
        assertEquals(expected.getGroupId(), actual.getGroupId());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
        assertEquals(expected.getSource(), actual.getSource());
        assertEquals(expected.getSourceDescription(), actual.getSourceDescription());
        assertEquals(expected.getContent(), actual.getContent());
        assertUtc(expected.getValidAt(), actual.getValidAt());
        assertEquals(expected.getEntityEdges(), actual.getEntityEdges());
        assertJsonEqual(expected.getEpisodeMetadata(), actual.getEpisodeMetadata());
    }

    protected static void assertCommunity(CommunityNode expected, CommunityNode actual) {
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getName(), actual.getName());
        assertEquals(expected.getGroupId(), actual.getGroupId());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
        assertEquals(expected.getSummary(), actual.getSummary());
        assertNull(actual.getNameEmbedding());
    }

    protected static void assertSaga(SagaNode expected, SagaNode actual) {
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getName(), actual.getName());
        assertEquals(expected.getGroupId(), actual.getGroupId());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
        assertEquals(expected.getSummary(), actual.getSummary());
        assertEquals(expected.getFirstEpisodeUuid(), actual.getFirstEpisodeUuid());
        assertEquals(expected.getLastEpisodeUuid(), actual.getLastEpisodeUuid());
        assertUtc(expected.getLastSummarizedAt(), actual.getLastSummarizedAt());
        assertUtc(expected.getLastSummarizedEpisodeValidAt(), actual.getLastSummarizedEpisodeValidAt());
    }

    protected static void assertPlainEdge(Edge expected, Edge actual) {
        assertEquals(expected.getClass(), actual.getClass());
        assertEquals(expected.getUuid(), actual.getUuid());
        assertEquals(expected.getGroupId(), actual.getGroupId());
        assertEquals(expected.getSourceNodeUuid(), actual.getSourceNodeUuid());
        assertEquals(expected.getTargetNodeUuid(), actual.getTargetNodeUuid());
        assertUtc(expected.getCreatedAt(), actual.getCreatedAt());
    }

    /** Asserts two embeddings are equal. */
    protected static void assertVector(float[] expected, float[] actual) {
        assertArrayEquals(expected, actual);
    }
}
