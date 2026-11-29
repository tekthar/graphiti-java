// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/RecordMapper.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.driver.inprocess.JsonValues;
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
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Maps rows to core records. Reads never select embeddings or the full-text columns (the contract leaves embeddings
 * unloaded), so each type has a column list that skips them, read back in that order.
 */
final class RecordMapper {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RecordMapper() {
    }

    /** Creates a plain edge from its columns. */
    interface EdgeFactory<E> {
        E create(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt);
    }

    static String episodeColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".name, " + a + ".labels, " + a + ".created_at, " + a
                + ".source, " + a + ".source_description, " + a + ".content, " + a + ".valid_at, " + a
                + ".entity_edges, " + a + ".episode_metadata::text";
    }

    static String entityColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".name, " + a + ".labels, " + a + ".created_at, " + a
                + ".summary, " + a + ".attributes::text";
    }

    static String communityColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".name, " + a + ".labels, " + a + ".created_at, " + a
                + ".summary";
    }

    static String sagaColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".name, " + a + ".labels, " + a + ".created_at, " + a
                + ".summary, " + a + ".first_episode_uuid, " + a + ".last_episode_uuid, " + a
                + ".last_summarized_at, " + a + ".last_summarized_episode_valid_at";
    }

    static String entityEdgeColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".source_node_uuid, " + a + ".target_node_uuid, " + a
                + ".created_at, " + a + ".name, " + a + ".fact, " + a + ".episodes, " + a + ".expired_at, " + a
                + ".valid_at, " + a + ".invalid_at, " + a + ".reference_time, " + a + ".attributes::text";
    }

    static String plainEdgeColumns(String a) {
        return a + ".uuid, " + a + ".group_id, " + a + ".source_node_uuid, " + a + ".target_node_uuid, " + a
                + ".created_at";
    }

    static EpisodicNode readEpisode(ResultSet r) throws SQLException {
        EpisodicNode node = new EpisodicNode(r.getString(3), r.getString(2), EpisodeType.fromStorageName(r.getString(6)),
                r.getString(7), r.getString(8), Jdbc.time(r, 9));
        node.setUuid(r.getString(1));
        node.setLabels(Jdbc.strings(r, 4));
        node.setCreatedAt(Jdbc.time(r, 5));
        node.setEntityEdges(Jdbc.strings(r, 10));
        String metadata = r.getString(11);
        node.setEpisodeMetadata(metadata == null ? null : parseObject(metadata));
        return node;
    }

    static EntityNode readEntity(ResultSet r) throws SQLException {
        EntityNode node = new EntityNode(r.getString(3), r.getString(2));
        node.setUuid(r.getString(1));
        node.setLabels(Jdbc.strings(r, 4));
        node.setCreatedAt(Jdbc.time(r, 5));
        node.setSummary(r.getString(6));
        node.setAttributes(parseObject(r.getString(7)));
        return node;
    }

    static CommunityNode readCommunity(ResultSet r) throws SQLException {
        CommunityNode node = new CommunityNode(r.getString(3), r.getString(2));
        node.setUuid(r.getString(1));
        node.setLabels(Jdbc.strings(r, 4));
        node.setCreatedAt(Jdbc.time(r, 5));
        node.setSummary(r.getString(6));
        return node;
    }

    static SagaNode readSaga(ResultSet r) throws SQLException {
        SagaNode node = new SagaNode(r.getString(3), r.getString(2));
        node.setUuid(r.getString(1));
        node.setLabels(Jdbc.strings(r, 4));
        node.setCreatedAt(Jdbc.time(r, 5));
        node.setSummary(r.getString(6));
        node.setFirstEpisodeUuid(r.getString(7));
        node.setLastEpisodeUuid(r.getString(8));
        node.setLastSummarizedAt(Jdbc.time(r, 9));
        node.setLastSummarizedEpisodeValidAt(Jdbc.time(r, 10));
        return node;
    }

    static EntityEdge readEntityEdge(ResultSet r) throws SQLException {
        EntityEdge edge = new EntityEdge(r.getString(2), r.getString(3), r.getString(4), Jdbc.time(r, 5),
                r.getString(6), r.getString(7));
        edge.setUuid(r.getString(1));
        edge.setEpisodes(Jdbc.strings(r, 8));
        edge.setExpiredAt(Jdbc.time(r, 9));
        edge.setValidAt(Jdbc.time(r, 10));
        edge.setInvalidAt(Jdbc.time(r, 11));
        edge.setReferenceTime(Jdbc.time(r, 12));
        edge.setAttributes(parseObject(r.getString(13)));
        return edge;
    }

    static <E extends com.tekthar.graphiti.models.Edge> E readPlainEdge(ResultSet r, EdgeFactory<E> factory)
            throws SQLException {
        E edge = factory.create(r.getString(2), r.getString(3), r.getString(4), Jdbc.time(r, 5));
        edge.setUuid(r.getString(1));
        return edge;
    }

    static final EdgeFactory<EpisodicEdge> EPISODIC_EDGE = EpisodicEdge::new;
    static final EdgeFactory<CommunityEdge> COMMUNITY_EDGE = CommunityEdge::new;
    static final EdgeFactory<HasEpisodeEdge> HAS_EPISODE_EDGE = HasEpisodeEdge::new;
    static final EdgeFactory<NextEpisodeEdge> NEXT_EPISODE_EDGE = NextEpisodeEdge::new;

    /** Parses a JSON object into plain values (see {@link JsonValues}); anything but an object gives an empty map. */
    static Map<String, Object> parseObject(String json) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (json == null || json.isEmpty()) {
            return result;
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException("Stored JSON could not be read.", e);
        }
        if (node == null || !node.isObject()) {
            return result;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> values = (Map<String, Object>) JsonValues.fromNode(node);
        return values;
    }
}
