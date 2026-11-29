// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Records.cs (no
// upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.EdgeNotFoundException;
import com.tekthar.graphiti.NodeNotFoundException;
import com.tekthar.graphiti.driver.RecordOperations;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Saves, gets, paging, deletes and round-trips for every record type. Part of {@link DriverConformanceSuite}. */
public abstract class RecordConformance extends DriverConformanceSupport {
    // ---------------------------------------------------------------- generic record operations

    private static String uuidOf(Object item) {
        if (item instanceof Node) {
            return ((Node) item).getUuid();
        }
        if (item instanceof Edge) {
            return ((Edge) item).getUuid();
        }
        throw new IllegalStateException();
    }

    private static <T> List<String> uuids(List<T> items) {
        return items.stream().map(RecordConformance::uuidOf).collect(Collectors.toList());
    }

    /**
     * Runs the operations every record type shares: save, bulk save, get, get many, get by group with paging,
     * upsert, delete and delete by ids.
     *
     * @param ops the operations under test
     * @param make makes an unsaved record in a group, saving whatever it points to first
     * @param replace makes a different record with the same id, for the upsert check
     * @param assertEqual compares a saved record with what the driver returns
     * @param isNode whether a missing id throws {@link NodeNotFoundException} (else {@link EdgeNotFoundException})
     */
    private <T> void checkRecordOperations(RecordOperations<T> ops, Function<String, T> make,
            UnaryOperator<T> replace, BiConsumer<T, T> assertEqual, boolean isNode) {
        String group = newGroup();
        String otherGroup = newGroup();
        List<T> items = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            items.add(make.apply(group));
        }
        T other = make.apply(otherGroup);

        // Save one, bulk-save the rest.
        ops.save(items.get(0));
        List<T> rest = new ArrayList<>(items.subList(1, items.size()));
        rest.add(other);
        ops.saveBulk(rest);

        for (T item : items) {
            assertEqual.accept(item, ops.getByUuid(uuidOf(item)));
        }

        // A missing id throws the not-found exception for nodes or edges.
        String missing = newUuid();
        if (isNode) {
            NodeNotFoundException ex = assertThrows(NodeNotFoundException.class, () -> ops.getByUuid(missing));
            assertEquals(missing, ex.getUuid());
        } else {
            EdgeNotFoundException ex = assertThrows(EdgeNotFoundException.class, () -> ops.getByUuid(missing));
            assertEquals(missing, ex.getUuid());
        }

        // Get many skips missing ids.
        List<T> many = ops.getByUuids(Arrays.asList(uuidOf(items.get(0)), missing, uuidOf(items.get(3))));
        assertSameSet(Arrays.asList(uuidOf(items.get(0)), uuidOf(items.get(3))), uuids(many));
        for (T found : many) {
            T expected = items.stream().filter(i -> uuidOf(i).equals(uuidOf(found))).findFirst().get();
            assertEqual.accept(expected, found);
        }

        assertTrue(ops.getByUuids(Collections.singletonList(missing)).isEmpty());
        assertTrue(ops.getByUuids(Collections.emptyList()).isEmpty());

        // Get by group: descending id order, a limit, and an exclusive cursor.
        List<String> descending = uuids(items).stream().sorted(Collections.reverseOrder())
                .collect(Collectors.toList());
        List<String> groupList = Collections.singletonList(group);
        assertEquals(descending, uuids(ops.getByGroupIds(groupList)));
        assertEquals(descending.subList(0, 2), uuids(ops.getByGroupIds(groupList, 2, null)));
        assertEquals(descending.subList(2, 4), uuids(ops.getByGroupIds(groupList, 2, descending.get(1))));
        assertEquals(descending.subList(1, 5), uuids(ops.getByGroupIds(groupList, null, descending.get(0))));
        assertTrue(ops.getByGroupIds(groupList, null, descending.get(4)).isEmpty());

        List<String> paged = new ArrayList<>();
        String cursor = null;
        while (true) {
            List<T> page = ops.getByGroupIds(groupList, 2, cursor);
            if (page.isEmpty()) {
                break;
            }
            assertTrue(page.size() <= 2);
            paged.addAll(uuids(page));
            cursor = uuidOf(page.get(page.size() - 1));
        }
        assertEquals(descending, paged);

        for (T found : ops.getByGroupIds(groupList)) {
            T expected = items.stream().filter(i -> uuidOf(i).equals(uuidOf(found))).findFirst().get();
            assertEqual.accept(expected, found);
        }

        List<String> all = new ArrayList<>(uuids(items));
        all.add(uuidOf(other));
        assertSameSet(all, uuids(ops.getByGroupIds(Arrays.asList(group, otherGroup))));
        assertTrue(ops.getByGroupIds(Collections.emptyList()).isEmpty());
        assertTrue(ops.getByGroupIds(Collections.singletonList(newGroup())).isEmpty());

        // Saving an existing id replaces it.
        T replacement = replace.apply(items.get(0));
        ops.save(replacement);
        assertEqual.accept(replacement, ops.getByUuid(uuidOf(items.get(0))));
        assertEquals(5, ops.getByGroupIds(groupList).size());

        T bulkReplacement = replace.apply(items.get(1));
        ops.saveBulk(Collections.singletonList(bulkReplacement));
        assertEqual.accept(bulkReplacement, ops.getByUuid(uuidOf(items.get(1))));

        // Delete one, then delete by ids (unknown ids are ignored).
        ops.delete(items.get(0));
        if (isNode) {
            assertThrows(NodeNotFoundException.class, () -> ops.getByUuid(uuidOf(items.get(0))));
        } else {
            assertThrows(EdgeNotFoundException.class, () -> ops.getByUuid(uuidOf(items.get(0))));
        }

        ops.deleteByUuids(Arrays.asList(uuidOf(items.get(1)), uuidOf(items.get(2)), missing));
        assertSameSet(Arrays.asList(uuidOf(items.get(3)), uuidOf(items.get(4))), uuids(ops.getByGroupIds(groupList)));
        ops.deleteByUuids(Collections.emptyList());
        assertEquals(1, ops.getByGroupIds(Collections.singletonList(otherGroup)).size());
    }

    @Test
    public void episodeNodesSupportRecordOperations() {
        checkRecordOperations(driver().episodeNodeOps(),
                group -> episode(group, nextName("episode"), e -> e.setValidAt(day(2))),
                e -> {
                    EpisodicNode r = new EpisodicNode(e.getName() + " v2", e.getGroupId(), EpisodeType.JSON,
                            "replaced", "{\"replaced\": true}", day(3));
                    r.setUuid(e.getUuid());
                    r.setCreatedAt(e.getCreatedAt().plusMinutes(1));
                    r.setEntityEdges(Collections.singletonList("edge-1"));
                    r.setEpisodeMetadata(map("k", "v"));
                    return r;
                },
                DriverConformanceSupport::assertEpisode, true);
    }

    @Test
    public void entityNodesSupportRecordOperations() {
        checkRecordOperations(driver().entityNodeOps(),
                group -> entity(group, nextName("entity"), n -> {
                    n.setSummary("summary");
                    n.setLabels(Collections.singletonList("Person"));
                }),
                n -> {
                    EntityNode r = new EntityNode(n.getName() + " v2", n.getGroupId());
                    r.setUuid(n.getUuid());
                    r.setCreatedAt(n.getCreatedAt().plusMinutes(1));
                    r.setSummary("replaced");
                    r.setLabels(Collections.singletonList("Organization"));
                    r.setAttributes(map("size", 3L));
                    return r;
                },
                DriverConformanceSupport::assertEntity, true);
    }

    @Test
    public void communityNodesSupportRecordOperations() {
        checkRecordOperations(driver().communityNodeOps(),
                group -> community(group, nextName("community"), null, "summary"),
                c -> {
                    CommunityNode r = new CommunityNode(c.getName() + " v2", c.getGroupId());
                    r.setUuid(c.getUuid());
                    r.setCreatedAt(c.getCreatedAt().plusMinutes(1));
                    r.setSummary("replaced");
                    return r;
                },
                DriverConformanceSupport::assertCommunity, true);
    }

    @Test
    public void sagaNodesSupportRecordOperations() {
        checkRecordOperations(driver().sagaNodeOps(),
                group -> saga(group, nextName("saga")),
                s -> {
                    SagaNode r = new SagaNode(s.getName() + " v2", s.getGroupId());
                    r.setUuid(s.getUuid());
                    r.setCreatedAt(s.getCreatedAt().plusMinutes(1));
                    r.setSummary("replaced");
                    r.setFirstEpisodeUuid("first");
                    r.setLastEpisodeUuid("last");
                    r.setLastSummarizedAt(day(5));
                    r.setLastSummarizedEpisodeValidAt(day(4));
                    return r;
                },
                DriverConformanceSupport::assertSaga, true);
    }

    @Test
    public void episodicEdgesSupportRecordOperations() {
        checkRecordOperations(driver().episodicEdgeOps(),
                group -> {
                    EpisodicNode episode = episode(group, nextName("episode"));
                    EntityNode entity = entity(group, nextName("entity"));
                    save(episode);
                    save(entity);
                    return mention(group, episode, entity);
                },
                e -> {
                    EpisodicEdge r = new EpisodicEdge(e.getGroupId(), e.getSourceNodeUuid(), e.getTargetNodeUuid(),
                            e.getCreatedAt().plusMinutes(1));
                    r.setUuid(e.getUuid());
                    return r;
                },
                DriverConformanceSupport::assertPlainEdge, false);
    }

    @Test
    public void entityEdgesSupportRecordOperations() {
        checkRecordOperations(driver().entityEdgeOps(),
                group -> {
                    EntityNode source = entity(group, nextName("source"));
                    EntityNode target = entity(group, nextName("target"));
                    save(source, target);
                    return fact(group, source, target, "KNOWS", "", f -> f.setValidAt(day(2)));
                },
                e -> {
                    EntityEdge r = new EntityEdge(e.getGroupId(), e.getSourceNodeUuid(), e.getTargetNodeUuid(),
                            e.getCreatedAt().plusMinutes(1), "LIKES", "replaced fact");
                    r.setUuid(e.getUuid());
                    r.setEpisodes(Collections.singletonList("episode-1"));
                    r.setValidAt(day(3));
                    r.setInvalidAt(day(4));
                    r.setExpiredAt(day(5));
                    r.setReferenceTime(day(3));
                    r.setAttributes(map("weight", 2L));
                    return r;
                },
                DriverConformanceSupport::assertFact, false);
    }

    @Test
    public void communityEdgesSupportRecordOperations() {
        checkRecordOperations(driver().communityEdgeOps(),
                group -> {
                    CommunityNode community = community(group, nextName("community"));
                    EntityNode entity = entity(group, nextName("entity"));
                    save(community);
                    save(entity);
                    return member(group, community, entity);
                },
                e -> {
                    CommunityEdge r = new CommunityEdge(e.getGroupId(), e.getSourceNodeUuid(),
                            e.getTargetNodeUuid(), e.getCreatedAt().plusMinutes(1));
                    r.setUuid(e.getUuid());
                    return r;
                },
                DriverConformanceSupport::assertPlainEdge, false);
    }

    @Test
    public void hasEpisodeEdgesSupportRecordOperations() {
        checkRecordOperations(driver().hasEpisodeEdgeOps(),
                group -> {
                    SagaNode saga = saga(group, nextName("saga"));
                    EpisodicNode episode = episode(group, nextName("episode"));
                    save(saga);
                    save(episode);
                    return hasEpisode(group, saga, episode);
                },
                e -> {
                    HasEpisodeEdge r = new HasEpisodeEdge(e.getGroupId(), e.getSourceNodeUuid(),
                            e.getTargetNodeUuid(), e.getCreatedAt().plusMinutes(1));
                    r.setUuid(e.getUuid());
                    return r;
                },
                DriverConformanceSupport::assertPlainEdge, false);
    }

    @Test
    public void nextEpisodeEdgesSupportRecordOperations() {
        checkRecordOperations(driver().nextEpisodeEdgeOps(),
                group -> {
                    EpisodicNode first = episode(group, nextName("first"));
                    EpisodicNode second = episode(group, nextName("second"));
                    save(first, second);
                    return nextEpisode(group, first, second);
                },
                e -> {
                    NextEpisodeEdge r = new NextEpisodeEdge(e.getGroupId(), e.getSourceNodeUuid(),
                            e.getTargetNodeUuid(), e.getCreatedAt().plusMinutes(1));
                    r.setUuid(e.getUuid());
                    return r;
                },
                DriverConformanceSupport::assertPlainEdge, false);
    }

    @Test
    public void operationsOnlySeeTheirOwnRecordType() {
        String group = newGroup();
        EpisodicNode episode = episode(group, "episode");
        EntityNode entity = entity(group, "entity");
        CommunityNode community = community(group, "community");
        SagaNode saga = saga(group, "saga");
        save(episode);
        save(entity);
        save(community);
        save(saga);
        EpisodicEdge mention = mention(group, episode, entity);
        save(mention);

        assertThrows(NodeNotFoundException.class, () -> driver().entityNodeOps().getByUuid(episode.getUuid()));
        assertThrows(NodeNotFoundException.class, () -> driver().episodeNodeOps().getByUuid(entity.getUuid()));
        assertThrows(NodeNotFoundException.class, () -> driver().communityNodeOps().getByUuid(saga.getUuid()));
        assertThrows(NodeNotFoundException.class, () -> driver().sagaNodeOps().getByUuid(community.getUuid()));
        assertThrows(EdgeNotFoundException.class, () -> driver().entityEdgeOps().getByUuid(mention.getUuid()));
        assertEquals(1, driver().entityNodeOps().getByGroupIds(List.of(group)).size());
        assertEquals(1, driver().episodeNodeOps().getByGroupIds(List.of(group)).size());
        assertTrue(driver().entityEdgeOps().getByGroupIds(List.of(group)).isEmpty());
    }

    // ---------------------------------------------------------------- round trips

    private static Map<String, Object> richValues() {
        return map(
                "text", "héllo, wörld",
                "empty", "",
                "integer", 42L,
                "negative", -7L,
                "big", 9_007_199_254_740_993L,
                "real", 3.25,
                "yes", true,
                "no", false,
                "nothing", null,
                "list", list(1L, "two", false, null, 2.5),
                "nested", map(
                        "inner", map("deep", "value", "n", 1L),
                        "items", list(map("a", 1L)),
                        "none", list()));
    }

    @Test
    public void entityNodesRoundTripEveryField() {
        String group = newGroup();
        OffsetDateTime created = OffsetDateTime.of(2025, 3, 4, 5, 6, 7, 890_000_000, ZoneOffset.ofHours(2));
        EntityNode node = entity(group, "Alice Smith", n -> {
            n.setSummary("Alice is an engineer.\nShe likes \"quotes\" and 'apostrophes'.");
            n.setLabels(Arrays.asList("Entity", "Person", "Engineer"));
            n.setNameEmbedding(vec(0.6f, 0.8f, 0));
            n.setAttributes(richValues());
            n.setCreatedAt(created);
        });
        save(node);

        EntityNode loaded = driver().entityNodeOps().getByUuid(node.getUuid());
        assertEntity(node, loaded);
        assertUtc(created, loaded.getCreatedAt());
        assertEquals(created.toInstant(), loaded.getCreatedAt().toInstant());

        List<EntityNode> many = driver().entityNodeOps().getByUuids(List.of(node.getUuid()));
        assertEquals(1, many.size());
        assertEntity(node, many.get(0));
        List<EntityNode> byGroup = driver().entityNodeOps().getByGroupIds(List.of(group));
        assertEquals(1, byGroup.size());
        assertEntity(node, byGroup.get(0));
    }

    @Test
    public void entityNodesWithNoLabelsOrAttributesRoundTrip() {
        String group = newGroup();
        EntityNode node = entity(group, "Plain");
        save(node);

        EntityNode loaded = driver().entityNodeOps().getByUuid(node.getUuid());
        assertEntity(node, loaded);
        assertTrue(loaded.getAttributes().isEmpty());
        assertEquals(List.of("Entity"), loaded.getLabels());
    }

    @Test
    public void entityEdgesRoundTripEveryField() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode acme = entity(group, "Acme");
        save(alice, acme);

        ZoneOffset offset = ZoneOffset.ofHours(-5);
        EntityEdge edge = new EntityEdge(group, alice.getUuid(), acme.getUuid(),
                OffsetDateTime.of(2025, 2, 1, 10, 0, 0, 123_000_000, offset), "WORKS_AT", "Alice works at Acme.");
        edge.setFactEmbedding(vec(1, 0, 0));
        edge.setEpisodes(Arrays.asList("episode-a", "episode-b"));
        edge.setExpiredAt(OffsetDateTime.of(2025, 2, 5, 0, 0, 0, 0, offset));
        edge.setValidAt(OffsetDateTime.of(2024, 6, 1, 9, 30, 0, 0, offset));
        edge.setInvalidAt(OffsetDateTime.of(2025, 1, 31, 23, 59, 59, 999_000_000, offset));
        edge.setReferenceTime(OffsetDateTime.of(2025, 2, 1, 9, 0, 0, 0, offset));
        edge.setAttributes(richValues());
        save(edge);

        assertFact(edge, driver().entityEdgeOps().getByUuid(edge.getUuid()));
        List<EntityEdge> many = driver().entityEdgeOps().getByUuids(List.of(edge.getUuid()));
        assertEquals(1, many.size());
        assertFact(edge, many.get(0));
        List<EntityEdge> byGroup = driver().entityEdgeOps().getByGroupIds(List.of(group));
        assertEquals(1, byGroup.size());
        assertFact(edge, byGroup.get(0));

        EntityEdge open = fact(group, acme, alice, "EMPLOYS");
        save(open);
        EntityEdge loadedOpen = driver().entityEdgeOps().getByUuid(open.getUuid());
        assertFact(open, loadedOpen);
        assertNull(loadedOpen.getValidAt());
        assertNull(loadedOpen.getInvalidAt());
        assertNull(loadedOpen.getExpiredAt());
        assertNull(loadedOpen.getReferenceTime());
        assertTrue(loadedOpen.getEpisodes().isEmpty());
        assertTrue(loadedOpen.getAttributes().isEmpty());
    }

    @Test
    public void episodesRoundTripEveryFieldAndSourceType() {
        String group = newGroup();
        List<EpisodicNode> episodes = new ArrayList<>();
        EpisodeType[] types = EpisodeType.values();
        for (int i = 0; i < types.length; i++) {
            EpisodeType source = types[i];
            EpisodicNode e = new EpisodicNode("episode " + source, group, source, "chat transcript",
                    "user: Hello\nassistant: Hi! {\"json\": [1, 2]}",
                    OffsetDateTime.of(2024, 12, 31, 22, 0, 0, 0, ZoneOffset.ofHours(-3)).plusDays(i));
            e.setCreatedAt(OffsetDateTime.of(2025, 1, 2, 3, 4, 5, 678_000_000, ZoneOffset.ofHours(9)));
            e.setEntityEdges(Arrays.asList("fact-1", "fact-2"));
            e.setEpisodeMetadata(richValues());
            episodes.add(e);
        }

        episodes.add(episode(group, "no metadata"));
        save(episodes.toArray(new EpisodicNode[0]));

        for (EpisodicNode episode : episodes) {
            assertEpisode(episode, driver().episodeNodeOps().getByUuid(episode.getUuid()));
        }

        EpisodicNode plain = driver().episodeNodeOps().getByUuid(episodes.get(episodes.size() - 1).getUuid());
        assertTrue(plain.getEntityEdges().isEmpty());
    }

    @Test
    public void communitiesAndSagasRoundTripEveryField() {
        String group = newGroup();
        CommunityNode community = community(group, "Engineers", vec(0, 1, 0), "People who build things.");
        SagaNode saga = new SagaNode("Support chat", group);
        saga.setCreatedAt(OffsetDateTime.of(2025, 1, 2, 3, 4, 5, 6_000_000, ZoneOffset.ofHours(1)));
        saga.setSummary("A long chat.");
        saga.setFirstEpisodeUuid("first");
        saga.setLastEpisodeUuid("last");
        saga.setLastSummarizedAt(OffsetDateTime.of(2025, 1, 3, 0, 0, 0, 0, ZoneOffset.ofHours(1)));
        saga.setLastSummarizedEpisodeValidAt(OffsetDateTime.of(2025, 1, 2, 12, 0, 0, 0, ZoneOffset.ofHours(-1)));
        SagaNode bareSaga = saga(group, "Empty saga");
        save(community);
        save(saga, bareSaga);

        assertCommunity(community, driver().communityNodeOps().getByUuid(community.getUuid()));
        assertSaga(saga, driver().sagaNodeOps().getByUuid(saga.getUuid()));
        SagaNode bare = driver().sagaNodeOps().getByUuid(bareSaga.getUuid());
        assertSaga(bareSaga, bare);
        assertNull(bare.getFirstEpisodeUuid());
        assertNull(bare.getLastSummarizedAt());
    }

    // ---------------------------------------------------------------- embeddings

    @Test
    public void entityEmbeddingsAreNotLoadedByGetsButByLoadEmbeddings() {
        String group = newGroup();
        EntityNode withEmbedding = entity(group, "Alice", n -> n.setNameEmbedding(vec(0.6f, 0.8f, 0)));
        EntityNode withoutEmbedding = entity(group, "Bob");
        save(withEmbedding, withoutEmbedding);

        EntityNode loaded = driver().entityNodeOps().getByUuid(withEmbedding.getUuid());
        assertNull(loaded.getNameEmbedding());
        driver().entityNodeOps().getByGroupIds(List.of(group)).forEach(n -> assertNull(n.getNameEmbedding()));
        driver().entityNodeOps().getByUuids(List.of(withEmbedding.getUuid(), withoutEmbedding.getUuid()))
                .forEach(n -> assertNull(n.getNameEmbedding()));

        driver().entityNodeOps().loadEmbeddings(loaded);
        assertVector(withEmbedding.getNameEmbedding(), loaded.getNameEmbedding());

        EntityNode bare = driver().entityNodeOps().getByUuid(withoutEmbedding.getUuid());
        bare.setNameEmbedding(vec(1, 1, 1));
        driver().entityNodeOps().loadEmbeddings(bare);
        assertNull(bare.getNameEmbedding());

        EntityNode missing = entity(group, "Missing");
        assertThrows(NodeNotFoundException.class, () -> driver().entityNodeOps().loadEmbeddings(missing));

        List<EntityNode> bulk = new ArrayList<>(driver().entityNodeOps().getByUuids(List.of(withEmbedding.getUuid())));
        EntityNode stray = entity(group, "Stray", n -> n.setNameEmbedding(vec(0, 0, 1)));
        List<EntityNode> withStray = new ArrayList<>(bulk);
        withStray.add(stray);
        driver().entityNodeOps().loadEmbeddingsBulk(withStray);
        assertVector(withEmbedding.getNameEmbedding(), bulk.get(0).getNameEmbedding());
        assertVector(vec(0, 0, 1), stray.getNameEmbedding());
        driver().entityNodeOps().loadEmbeddingsBulk(Collections.emptyList());
    }

    @Test
    public void factEmbeddingsAreNotLoadedByGetsButByLoadEmbeddings() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        save(alice, bob);
        EntityEdge edge = fact(group, alice, bob, "KNOWS", "", e -> e.setFactEmbedding(vec(0, 0.6f, 0.8f)));
        EntityEdge bare = fact(group, bob, alice, "KNOWS");
        save(edge, bare);

        EntityEdge loaded = driver().entityEdgeOps().getByUuid(edge.getUuid());
        assertNull(loaded.getFactEmbedding());
        driver().entityEdgeOps().getByGroupIds(List.of(group)).forEach(e -> assertNull(e.getFactEmbedding()));
        driver().entityEdgeOps().getByNodeUuid(alice.getUuid()).forEach(e -> assertNull(e.getFactEmbedding()));

        driver().entityEdgeOps().loadEmbeddings(loaded);
        assertVector(edge.getFactEmbedding(), loaded.getFactEmbedding());

        EntityEdge loadedBare = driver().entityEdgeOps().getByUuid(bare.getUuid());
        driver().entityEdgeOps().loadEmbeddings(loadedBare);
        assertNull(loadedBare.getFactEmbedding());

        EntityEdge missing = fact(group, alice, bob);
        assertThrows(EdgeNotFoundException.class, () -> driver().entityEdgeOps().loadEmbeddings(missing));

        List<EntityEdge> bulk = new ArrayList<>(driver().entityEdgeOps().getByUuids(List.of(edge.getUuid())));
        List<EntityEdge> withMissing = new ArrayList<>(bulk);
        withMissing.add(missing);
        driver().entityEdgeOps().loadEmbeddingsBulk(withMissing);
        assertVector(edge.getFactEmbedding(), bulk.get(0).getFactEmbedding());
    }

    @Test
    public void communityEmbeddingsAreNotLoadedByGetsButByLoadNameEmbedding() {
        String group = newGroup();
        CommunityNode community = community(group, "Engineers", vec(0, 1, 0));
        save(community);

        CommunityNode loaded = driver().communityNodeOps().getByUuid(community.getUuid());
        assertNull(loaded.getNameEmbedding());
        driver().communityNodeOps().loadNameEmbedding(loaded);
        assertVector(community.getNameEmbedding(), loaded.getNameEmbedding());

        assertThrows(NodeNotFoundException.class,
                () -> driver().communityNodeOps().loadNameEmbedding(community(group, "missing")));
    }

    @Test
    public void savingReplacesTheStoredEmbedding() {
        String group = newGroup();
        EntityNode node = entity(group, "Alice", n -> n.setNameEmbedding(vec(1, 0, 0)));
        save(node);
        node.setNameEmbedding(vec(0, 1, 0));
        driver().entityNodeOps().save(node);

        EntityNode loaded = driver().entityNodeOps().getByUuid(node.getUuid());
        driver().entityNodeOps().loadEmbeddings(loaded);
        assertVector(vec(0, 1, 0), loaded.getNameEmbedding());
    }

    // ---------------------------------------------------------------- edge lookups

    @Test
    public void factsCanBeFoundBetweenNodesAndByNode() {
        String group = newGroup();
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        save(a, b, c);
        EntityEdge ab1 = fact(group, a, b, "KNOWS");
        EntityEdge ab2 = fact(group, a, b, "LIKES");
        EntityEdge ba = fact(group, b, a, "KNOWS");
        EntityEdge bc = fact(group, b, c, "KNOWS");
        save(ab1, ab2, ba, bc);

        assertSameEdges(List.of(ab1, ab2), driver().entityEdgeOps().getBetweenNodes(a.getUuid(), b.getUuid()));
        assertSameEdges(List.of(ba), driver().entityEdgeOps().getBetweenNodes(b.getUuid(), a.getUuid()));
        assertTrue(driver().entityEdgeOps().getBetweenNodes(a.getUuid(), c.getUuid()).isEmpty());
        assertFact(ab1, driver().entityEdgeOps().getBetweenNodes(a.getUuid(), b.getUuid()).stream()
                .filter(e -> e.getUuid().equals(ab1.getUuid())).findFirst().get());

        assertSameEdges(List.of(ab1, ab2, ba), driver().entityEdgeOps().getByNodeUuid(a.getUuid()));
        assertSameEdges(List.of(ab1, ab2, ba, bc), driver().entityEdgeOps().getByNodeUuid(b.getUuid()));
        assertSameEdges(List.of(bc), driver().entityEdgeOps().getByNodeUuid(c.getUuid()));
        assertTrue(driver().entityEdgeOps().getByNodeUuid(newUuid()).isEmpty());
    }

    @Test
    public void episodesCanBeFoundByTheEntitiesTheyMention() {
        String group = newGroup();
        EpisodicNode e1 = episode(group, "one");
        EpisodicNode e2 = episode(group, "two");
        EpisodicNode e3 = episode(group, "three");
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        save(e1, e2, e3);
        save(alice, bob);
        save(mention(group, e1, alice), mention(group, e2, alice), mention(group, e2, bob));

        List<EpisodicNode> found = driver().episodeNodeOps().getByEntityNodeUuid(alice.getUuid());
        assertSameNodes(List.of(e1, e2), found);
        assertEpisode(e1, found.stream().filter(e -> e.getUuid().equals(e1.getUuid())).findFirst().get());
        assertSameNodes(List.of(e2), driver().episodeNodeOps().getByEntityNodeUuid(bob.getUuid()));
        assertTrue(driver().episodeNodeOps().getByEntityNodeUuid(newUuid()).isEmpty());
    }

    // ---------------------------------------------------------------- deletes

    @Test
    public void deletingAnEntityDeletesTheEdgesThatTouchIt() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        EntityNode carol = entity(group, "Carol");
        save(alice, bob, carol);
        EpisodicNode episode = episode(group, "episode");
        save(episode);
        CommunityNode community = community(group, "community");
        save(community);

        EntityEdge outgoing = fact(group, alice, bob);
        EntityEdge incoming = fact(group, carol, alice);
        EntityEdge unrelated = fact(group, bob, carol);
        save(outgoing, incoming, unrelated);
        EpisodicEdge mentionsAlice = mention(group, episode, alice);
        EpisodicEdge mentionsBob = mention(group, episode, bob);
        save(mentionsAlice, mentionsBob);
        CommunityEdge aliceMember = member(group, community, alice);
        CommunityEdge bobMember = member(group, community, bob);
        save(aliceMember, bobMember);

        driver().entityNodeOps().delete(alice);

        assertThrows(NodeNotFoundException.class, () -> driver().entityNodeOps().getByUuid(alice.getUuid()));
        assertSameEdges(List.of(unrelated), driver().entityEdgeOps().getByGroupIds(List.of(group)));
        assertSameEdges(List.of(mentionsBob), driver().episodicEdgeOps().getByGroupIds(List.of(group)));
        assertSameEdges(List.of(bobMember), driver().communityEdgeOps().getByGroupIds(List.of(group)));
        assertSameNodes(List.of(bob, carol), driver().entityNodeOps().getByGroupIds(List.of(group)));
        driver().episodeNodeOps().getByUuid(episode.getUuid());
        driver().communityNodeOps().getByUuid(community.getUuid());

        // Delete by ids cascades too.
        driver().entityNodeOps().deleteByUuids(List.of(bob.getUuid()));
        assertTrue(driver().entityEdgeOps().getByGroupIds(List.of(group)).isEmpty());
        assertTrue(driver().episodicEdgeOps().getByGroupIds(List.of(group)).isEmpty());
        assertTrue(driver().communityEdgeOps().getByGroupIds(List.of(group)).isEmpty());
    }

    @Test
    public void deletingAnEpisodeDeletesTheEdgesThatTouchIt() {
        String group = newGroup();
        SagaNode saga = saga(group, "saga");
        save(saga);
        EpisodicNode first = episode(group, "first");
        EpisodicNode middle = episode(group, "middle");
        EpisodicNode last = episode(group, "last");
        save(first, middle, last);
        EntityNode alice = entity(group, "Alice");
        save(alice);

        EpisodicEdge mention = mention(group, middle, alice);
        EpisodicEdge otherMention = mention(group, first, alice);
        save(mention, otherMention);
        HasEpisodeEdge hasMiddle = hasEpisode(group, saga, middle);
        HasEpisodeEdge hasFirst = hasEpisode(group, saga, first);
        save(hasMiddle, hasFirst);
        save(nextEpisode(group, first, middle), nextEpisode(group, middle, last));
        NextEpisodeEdge firstToLast = nextEpisode(group, first, last);
        save(firstToLast);

        driver().episodeNodeOps().delete(middle);

        assertThrows(NodeNotFoundException.class, () -> driver().episodeNodeOps().getByUuid(middle.getUuid()));
        assertSameEdges(List.of(otherMention), driver().episodicEdgeOps().getByGroupIds(List.of(group)));
        assertSameEdges(List.of(hasFirst), driver().hasEpisodeEdgeOps().getByGroupIds(List.of(group)));
        assertSameEdges(List.of(firstToLast), driver().nextEpisodeEdgeOps().getByGroupIds(List.of(group)));
        driver().entityNodeOps().getByUuid(alice.getUuid());
        driver().sagaNodeOps().getByUuid(saga.getUuid());
    }

    @Test
    public void deletingACommunityOrSagaDeletesItsEdgesButNotItsMembers() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        save(alice);
        CommunityNode community = community(group, "community");
        save(community);
        save(member(group, community, alice));
        SagaNode saga = saga(group, "saga");
        save(saga);
        EpisodicNode episode = episode(group, "episode");
        save(episode);
        save(hasEpisode(group, saga, episode));

        driver().communityNodeOps().delete(community);
        driver().sagaNodeOps().deleteByUuids(List.of(saga.getUuid()));

        assertThrows(NodeNotFoundException.class, () -> driver().communityNodeOps().getByUuid(community.getUuid()));
        assertThrows(NodeNotFoundException.class, () -> driver().sagaNodeOps().getByUuid(saga.getUuid()));
        assertTrue(driver().communityEdgeOps().getByGroupIds(List.of(group)).isEmpty());
        assertTrue(driver().hasEpisodeEdgeOps().getByGroupIds(List.of(group)).isEmpty());
        driver().entityNodeOps().getByUuid(alice.getUuid());
        driver().episodeNodeOps().getByUuid(episode.getUuid());
    }

    @Test
    public void deletingAnEdgeLeavesItsNodes() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        save(alice, bob);
        EntityEdge edge = fact(group, alice, bob);
        EntityEdge other = fact(group, bob, alice);
        save(edge, other);

        driver().entityEdgeOps().delete(edge);

        assertThrows(EdgeNotFoundException.class, () -> driver().entityEdgeOps().getByUuid(edge.getUuid()));
        assertSameNodes(List.of(alice, bob), driver().entityNodeOps().getByGroupIds(List.of(group)));
        assertSameEdges(List.of(other), driver().entityEdgeOps().getByGroupIds(List.of(group)));
    }

    @Test
    public void deleteByGroupRemovesOnlyThatTypeInThatGroup() {
        String group = newGroup();
        String otherGroup = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        EntityNode otherEntity = entity(otherGroup, "Other");
        save(alice, bob, otherEntity);
        EpisodicNode episode = episode(group, "episode");
        EpisodicNode otherEpisode = episode(otherGroup, "other episode");
        save(episode, otherEpisode);
        CommunityNode community = community(group, "community");
        CommunityNode otherCommunity = community(otherGroup, "other community");
        save(community, otherCommunity);
        SagaNode saga = saga(group, "saga");
        SagaNode otherSaga = saga(otherGroup, "other saga");
        save(saga, otherSaga);
        save(fact(group, alice, bob));
        save(mention(group, episode, alice));
        save(member(group, community, alice));
        save(hasEpisode(group, saga, episode));

        List<String> groupList = List.of(group);
        driver().entityNodeOps().deleteByGroupId(group);
        assertTrue(driver().entityNodeOps().getByGroupIds(groupList).isEmpty());
        assertTrue(driver().entityEdgeOps().getByGroupIds(groupList).isEmpty());
        assertTrue(driver().episodicEdgeOps().getByGroupIds(groupList).isEmpty());
        assertTrue(driver().communityEdgeOps().getByGroupIds(groupList).isEmpty());
        assertEquals(1, driver().episodeNodeOps().getByGroupIds(groupList).size());
        assertEquals(1, driver().communityNodeOps().getByGroupIds(groupList).size());
        assertEquals(1, driver().hasEpisodeEdgeOps().getByGroupIds(groupList).size());

        driver().episodeNodeOps().deleteByGroupId(group);
        assertTrue(driver().episodeNodeOps().getByGroupIds(groupList).isEmpty());
        assertTrue(driver().hasEpisodeEdgeOps().getByGroupIds(groupList).isEmpty());
        assertEquals(1, driver().sagaNodeOps().getByGroupIds(groupList).size());

        driver().communityNodeOps().deleteByGroupId(group);
        assertTrue(driver().communityNodeOps().getByGroupIds(groupList).isEmpty());

        driver().sagaNodeOps().deleteByGroupId(group);
        assertTrue(driver().sagaNodeOps().getByGroupIds(groupList).isEmpty());

        List<String> otherList = List.of(otherGroup);
        assertSameNodes(List.of(otherEntity), driver().entityNodeOps().getByGroupIds(otherList));
        assertSameNodes(List.of(otherEpisode), driver().episodeNodeOps().getByGroupIds(otherList));
        assertSameNodes(List.of(otherCommunity), driver().communityNodeOps().getByGroupIds(otherList));
        assertSameNodes(List.of(otherSaga), driver().sagaNodeOps().getByGroupIds(otherList));
    }

    // ---------------------------------------------------------------- bulk ingestion

    @Test
    public void addNodesAndEdgesBulkSavesEverythingWithEmbeddings() {
        String group = newGroup();
        EpisodicNode episode = episode(group, "Alice met Bob", e -> e.setValidAt(day(3)));
        EntityNode alice = entity(group, "Alice", n -> {
            n.setLabels(List.of("Person"));
            n.setNameEmbedding(vec(1, 0, 0));
        });
        EntityNode bob = entity(group, "Bob", n -> {
            n.setLabels(List.of("Person"));
            n.setNameEmbedding(vec(0, 1, 0));
        });
        EntityEdge fact = fact(group, alice, bob, "MET", "Alice met Bob.", e -> {
            e.setFactEmbedding(vec(0, 0, 1));
            e.setValidAt(day(3));
        });
        fact.getEpisodes().add(episode.getUuid());
        episode.getEntityEdges().add(fact.getUuid());
        List<EpisodicEdge> mentions = List.of(mention(group, episode, alice), mention(group, episode, bob));

        driver().addNodesAndEdgesBulk(List.of(episode), mentions, List.of(alice, bob), List.of(fact));

        assertEpisode(episode, driver().episodeNodeOps().getByUuid(episode.getUuid()));
        assertEntity(alice, driver().entityNodeOps().getByUuid(alice.getUuid()));
        assertEntity(bob, driver().entityNodeOps().getByUuid(bob.getUuid()));
        EntityEdge loadedFact = driver().entityEdgeOps().getByUuid(fact.getUuid());
        assertFact(fact, loadedFact);
        assertSameEdges(mentions, driver().episodicEdgeOps().getByGroupIds(List.of(group)));

        List<EntityNode> nodes = new ArrayList<>(
                driver().entityNodeOps().getByUuids(List.of(alice.getUuid(), bob.getUuid())));
        driver().entityNodeOps().loadEmbeddingsBulk(nodes);
        assertVector(alice.getNameEmbedding(), nodes.stream().filter(n -> n.getUuid().equals(alice.getUuid()))
                .findFirst().get().getNameEmbedding());
        assertVector(bob.getNameEmbedding(), nodes.stream().filter(n -> n.getUuid().equals(bob.getUuid()))
                .findFirst().get().getNameEmbedding());
        driver().entityEdgeOps().loadEmbeddings(loadedFact);
        assertVector(fact.getFactEmbedding(), loadedFact.getFactEmbedding());

        // A second call upserts.
        alice.setSummary("Alice, updated");
        driver().addNodesAndEdgesBulk(List.of(), List.of(), List.of(alice), List.of());
        assertEquals("Alice, updated", driver().entityNodeOps().getByUuid(alice.getUuid()).getSummary());
        assertEquals(2, driver().entityNodeOps().getByGroupIds(List.of(group)).size());
        driver().addNodesAndEdgesBulk(List.of(), List.of(), List.of(), List.of());
    }
}
