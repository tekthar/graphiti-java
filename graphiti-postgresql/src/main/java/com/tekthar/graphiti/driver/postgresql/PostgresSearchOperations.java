// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/neo4j/operations/search_ops.py and graphiti_core/search/search_utils.py
// (Graphiti v0.31.2), by way of graphiti-net's src/GraphitiNet.PostgreSql/Operations/SearchOperations.cs: Lucene
// full-text becomes BM25 in SQL, Cypher vector similarity becomes pgvector, and variable-length Cypher paths become
// recursive CTEs.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.FullText;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import com.tekthar.graphiti.utils.Validation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Full-text, vector and graph search in SQL.
 *
 * <p><b>Full-text:</b> Lucene's BM25 in SQL, as upstream's Neo4j indexes and the in-memory driver rank. The query is
 * split into terms like Lucene's standard tokenizer, normalised with each searched group's text search configuration
 * (unchanged under {@code simple}), and a record containing any term is a candidate (Lucene's default OR), found
 * through a GIN index. Candidates are scored with BM25 from the per-field term frequencies and lengths the driver
 * stores with each row and collection statistics over the whole table; best first, ties by uuid.
 *
 * <p><b>Similarity:</b> Neo4j's cosine score, {@code (1 + cosine) / 2} = {@code 1 - (embedding <=> query) / 2},
 * strictly above {@code minScore} as upstream, exact by default; see
 * {@link PostgresGraphOptions#isApproximateVectorSearch()}.
 *
 * <p><b>Breadth-first:</b> a recursive CTE walks facts from source to target and episode-to-entity links outward, up
 * to {@code maxDepth} hops, as upstream's Neo4j queries. Results are distinct and ordered by hop distance, then uuid.
 */
final class PostgresSearchOperations implements SearchOperations {
    private final DriverCore core;

    PostgresSearchOperations(DriverCore core) {
        this.core = core;
    }

    private SqlNames names() {
        return core.names();
    }

    // ----- Entities -----

    @Override
    public List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (!isSearchableText(query, groupIds) || limit <= 0) {
            return new ArrayList<>();
        }
        return fulltext(query, groupIds, SqlNames.ENTITIES, "n", (b, bm25) -> {
            List<String> filters = FilterSql.nodeConditions(b, searchFilter, "n");
            if (filters.isEmpty()) {
                b.append(bm25.topK(RecordMapper.entityColumns("n"), b.intValue(limit)));
                return;
            }
            List<String> conditions = new ArrayList<>();
            conditions.add(bm25.match);
            conditions.addAll(filters);
            addGroupCondition(b, groupIds, "n", conditions);
            b.append("SELECT " + RecordMapper.entityColumns("n") + ", " + bm25.score + " FROM " + bm25.from)
                    .append(FilterSql.where(conditions, " WHERE "))
                    .append(" ORDER BY " + bm25.score + " DESC, n.uuid LIMIT " + b.intValue(limit));
        }, RecordMapper::readEntity, limit);
    }

    @Override
    public List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter,
            List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (limit <= 0) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        String vector = b.vector(searchVector);
        List<String> conditions = new ArrayList<>();
        conditions.add("n.name_embedding IS NOT NULL");
        conditions.addAll(FilterSql.nodeConditions(b, searchFilter, "n"));
        addGroupCondition(b, groupIds, "n", conditions);
        appendSimilarity(b, RecordMapper.entityColumns("n"), names().table(SqlNames.ENTITIES) + " AS n",
                "n.name_embedding", vector, conditions, limit, minScore);
        return list(b, RecordMapper::readEntity);
    }

    @Override
    public List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (originUuids.isEmpty() || maxDepth < 1 || limit <= 0) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        appendBfs(b, originUuids, maxDepth, groupIds);
        List<String> conditions = FilterSql.nodeConditions(b, searchFilter, "n");
        addGroupCondition(b, groupIds, "n", conditions);
        String entities = names().table(SqlNames.ENTITIES);
        // As upstream, only entities in the origin's group, 1 to maxDepth hops away (an origin on a cycle counts).
        b.append(" SELECT " + RecordMapper.entityColumns("n") + " FROM (")
                .append("SELECT bfs.uuid, min(bfs.depth) AS depth FROM bfs ")
                .append("JOIN " + entities + " AS r ON r.uuid = bfs.uuid AND r.group_id = bfs.origin_group ")
                .append("WHERE bfs.depth >= 1 GROUP BY bfs.uuid) AS hit ")
                .append("JOIN " + entities + " AS n ON n.uuid = hit.uuid")
                .append(FilterSql.where(conditions, " WHERE "))
                .append(" ORDER BY hit.depth, n.uuid LIMIT " + b.intValue(limit));
        return list(b, RecordMapper::readEntity);
    }

    // ----- Facts -----

    @Override
    public List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (!isSearchableText(query, groupIds) || limit <= 0) {
            return new ArrayList<>();
        }
        return fulltext(query, groupIds, SqlNames.ENTITY_EDGES, "e", (b, bm25) -> {
            List<String> filters = FilterSql.edgeConditions(b, searchFilter, "e", "n", "m");
            if (filters.isEmpty() && !FilterSql.needsEndpoints(searchFilter)) {
                b.append(bm25.topK(RecordMapper.entityEdgeColumns("e"), b.intValue(limit)));
                return;
            }
            List<String> conditions = new ArrayList<>();
            conditions.add(bm25.match);
            conditions.addAll(filters);
            addGroupCondition(b, groupIds, "e", conditions);
            b.append("SELECT " + RecordMapper.entityEdgeColumns("e") + ", " + bm25.score + " FROM " + bm25.from)
                    .append(endpointJoins(searchFilter, "e"))
                    .append(FilterSql.where(conditions, " WHERE "))
                    .append(" ORDER BY " + bm25.score + " DESC, e.uuid LIMIT " + b.intValue(limit));
        }, RecordMapper::readEntityEdge, limit);
    }

    @Override
    public List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid, String targetNodeUuid,
            SearchFilters searchFilter, List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (limit <= 0) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        String vector = b.vector(searchVector);
        List<String> conditions = new ArrayList<>();
        conditions.add("e.fact_embedding IS NOT NULL");
        conditions.addAll(FilterSql.edgeConditions(b, searchFilter, "e", "n", "m"));
        addGroupCondition(b, groupIds, "e", conditions);
        // Upstream applies the endpoint ids only when group ids are given; the contract applies them always.
        if (sourceNodeUuid != null) {
            conditions.add("e.source_node_uuid = " + b.text(sourceNodeUuid));
        }
        if (targetNodeUuid != null) {
            conditions.add("e.target_node_uuid = " + b.text(targetNodeUuid));
        }
        appendSimilarity(b, RecordMapper.entityEdgeColumns("e"),
                names().table(SqlNames.ENTITY_EDGES) + " AS e" + endpointJoins(searchFilter, "e"), "e.fact_embedding",
                vector, conditions, limit, minScore);
        return list(b, RecordMapper::readEntityEdge);
    }

    @Override
    public List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (originUuids.isEmpty() || maxDepth < 1 || limit <= 0) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        // A fact is on a path of at most maxDepth hops when its source is at most maxDepth - 1 hops away.
        appendBfs(b, originUuids, maxDepth - 1, null);
        List<String> conditions = FilterSql.edgeConditions(b, searchFilter, "e", "n", "m");
        addGroupCondition(b, groupIds, "e", conditions);
        String facts = names().table(SqlNames.ENTITY_EDGES);
        b.append(", frontier AS (SELECT uuid, min(depth) AS depth FROM bfs GROUP BY uuid), ")
                .append("hit AS (SELECT f.uuid, min(fr.depth) AS depth FROM frontier fr ")
                .append("JOIN " + facts + " f ON f.source_node_uuid = fr.uuid GROUP BY f.uuid) ")
                .append("SELECT " + RecordMapper.entityEdgeColumns("e") + " FROM hit JOIN " + facts
                        + " AS e ON e.uuid = hit.uuid")
                .append(endpointJoins(searchFilter, "e"))
                .append(FilterSql.where(conditions, " WHERE "))
                .append(" ORDER BY hit.depth, e.uuid LIMIT " + b.intValue(limit));
        return list(b, RecordMapper::readEntityEdge);
    }

    // ----- Episodes and communities -----

    @Override
    public List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        // As upstream, the search filter does not apply to episodes: its fields describe facts and entities.
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (!isSearchableText(query, groupIds) || limit <= 0) {
            return new ArrayList<>();
        }
        return fulltext(query, groupIds, SqlNames.EPISODES, "ep",
                (b, bm25) -> b.append(bm25.topK(RecordMapper.episodeColumns("ep"), b.intValue(limit))),
                RecordMapper::readEpisode, limit);
    }

    @Override
    public List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit) {
        if (!isSearchableText(query, groupIds) || limit <= 0) {
            return new ArrayList<>();
        }
        return fulltext(query, groupIds, SqlNames.COMMUNITIES, "c",
                (b, bm25) -> b.append(bm25.topK(RecordMapper.communityColumns("c"), b.intValue(limit))),
                RecordMapper::readCommunity, limit);
    }

    @Override
    public List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
            double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        if (limit <= 0) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        String vector = b.vector(searchVector);
        List<String> conditions = new ArrayList<>();
        conditions.add("c.name_embedding IS NOT NULL");
        addGroupCondition(b, groupIds, "c", conditions);
        appendSimilarity(b, RecordMapper.communityColumns("c"), names().table(SqlNames.COMMUNITIES) + " AS c",
                "c.name_embedding", vector, conditions, limit, minScore);
        return list(b, RecordMapper::readCommunity);
    }

    @Override
    public Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids) {
        Objects.requireNonNull(centerNodeUuid, "centerNodeUuid");
        Objects.requireNonNull(candidateUuids, "candidateUuids");
        Set<String> distinct = new LinkedHashSet<>(candidateUuids);
        distinct.remove(centerNodeUuid);
        if (distinct.isEmpty()) {
            return new HashSet<>();
        }
        List<String> candidates = new ArrayList<>(distinct);
        String facts = names().table(SqlNames.ENTITY_EDGES);
        String sql = "SELECT f.target_node_uuid FROM " + facts + " f WHERE f.source_node_uuid = ? "
                + "AND f.target_node_uuid = ANY(?) "
                + "UNION SELECT f.source_node_uuid FROM " + facts + " f WHERE f.target_node_uuid = ? "
                + "AND f.source_node_uuid = ANY(?)";
        List<String> rows = core.withConnection(c -> Jdbc.query(c, sql, r -> r.getString(1),
                Param.text(centerNodeUuid), Param.textArray(candidates), Param.text(centerNodeUuid),
                Param.textArray(candidates)));
        return new HashSet<>(rows);
    }

    // ----- Full-text -----

    /**
     * Upstream's checks before a full-text query: group ids must be valid; an empty query or an empty group list
     * matches nothing. Unlike upstream, long queries are not cut off.
     */
    private static boolean isSearchableText(String query, List<String> groupIds) {
        Validation.validateGroupIds(groupIds);
        return !(groupIds != null && groupIds.isEmpty()) && !FullText.tokenize(query).isEmpty();
    }

    /** Writes the statement from the BM25 parts. */
    private interface Build {
        void build(SqlBuilder b, Bm25Sql bm25);
    }

    /** A row and its score. */
    private static final class Scored<T> {
        final T row;
        final double score;

        Scored(T row, double score) {
            this.row = row;
            this.score = score;
        }
    }

    /**
     * Runs a BM25 full-text query over {@code table} (aliased {@code alias}): works out the query's terms and reads
     * the collection statistics, then {@code build} writes the statement from the {@link Bm25Sql} parts. Everything
     * runs in one repeatable-read snapshot, so the statistics are exactly those of the rows scored, whatever is
     * written concurrently.
     */
    private <T> List<T> fulltext(String query, List<String> groupIds, String table, String alias, Build build,
            Jdbc.RowMapper<T> map, int limit) {
        return core.inTransaction("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY", connection -> {
            core.checkSearchStatistics(connection);
            List<ConfigTerms> terms = queryTerms(connection, query, groupIds, table);
            Set<String> distinctSet = new LinkedHashSet<>();
            for (ConfigTerms q : terms) {
                distinctSet.addAll(q.terms);
            }
            List<String> distinct = new ArrayList<>(distinctSet);
            if (distinct.isEmpty()) {
                return new ArrayList<T>();
            }

            Bm25Statistics statistics = statistics(connection, table, distinct);

            // First, if it can settle the answer, a cheap pass over the rows with the query's rarest terms only.
            List<Scored<T>> rows = null;
            Prune prune = prune(terms, statistics);
            if (prune != null) {
                rows = run(connection, terms, statistics, prune.terms, groupIds, table, alias, build, map);
                if (rows != null && (rows.size() < limit || rows.get(rows.size() - 1).score <= prune.bound)) {
                    rows = null;
                }
            }
            if (rows == null) {
                rows = run(connection, terms, statistics, null, groupIds, table, alias, build, map);
            }

            List<T> result = new ArrayList<>();
            if (rows != null) {
                for (Scored<T> row : rows) {
                    result.add(row.row);
                }
            }
            return result;
        });
    }

    private <T> List<Scored<T>> run(Connection connection, List<ConfigTerms> terms, Bm25Statistics statistics,
            Set<String> candidates, List<String> groupIds, String table, String alias, Build build,
            Jdbc.RowMapper<T> map) throws SQLException {
        SqlBuilder b = new SqlBuilder();
        Bm25Sql bm25 = bm25(b, terms, statistics, candidates, groupIds, table, alias);
        if (bm25 == null) {
            return null;
        }
        build.build(b, bm25);
        return Jdbc.query(connection, b,
                r -> new Scored<>(map.map(r), r.getDouble(r.getMetaData().getColumnCount())));
    }

    /** The query's terms under one text search configuration. */
    private static final class ConfigTerms {
        final String config;
        final List<String> terms;

        ConfigTerms(String config, List<String> terms) {
            this.config = config;
            this.terms = terms;
        }
    }

    /**
     * The query's terms under each text search configuration in play, in query order with repeats: the searched
     * groups' configurations, or, for every group, each configuration the options name (or, with a selector, each one
     * the table holds). Under {@code simple} they are the tokenizer's terms; under a language configuration each is
     * normalised exactly as the rows' terms were.
     */
    private List<ConfigTerms> queryTerms(Connection connection, String query, List<String> groupIds, String table)
            throws SQLException {
        PostgresGraphOptions options = core.options();
        List<String> configs = new ArrayList<>();
        if (groupIds != null) {
            for (String groupId : groupIds) {
                configs.add(options.resolveTextSearchConfig(groupId));
            }
        } else if (options.getTextSearchConfigSelector() == null) {
            configs.add(options.getDefaultTextSearchConfig());
            if (options.getTextSearchConfigs() != null) {
                configs.addAll(options.getTextSearchConfigs().values());
            }
        } else {
            configs.addAll(Jdbc.query(connection,
                    "SELECT DISTINCT text_search_config::text FROM " + names().table(table), r -> r.getString(1)));
        }

        List<String> tokens = FullText.tokenize(query);
        Set<String> distinctSet = new LinkedHashSet<>();
        for (String config : configs) {
            distinctSet.add(SearchIndex.canonicalConfig(config));
        }
        List<SearchIndex.ConfigToken> pairs = new ArrayList<>();
        for (String config : distinctSet) {
            if (!SearchIndex.isSimple(config)) {
                for (String token : tokens) {
                    pairs.add(new SearchIndex.ConfigToken(config, token));
                }
            }
        }
        Map<SearchIndex.ConfigToken, List<String>> lexemes = SearchIndex.normalise(connection, pairs);

        List<ConfigTerms> result = new ArrayList<>();
        for (String config : distinctSet) {
            if (SearchIndex.isSimple(config)) {
                result.add(new ConfigTerms(config, tokens));
            } else {
                List<String> normalised = new ArrayList<>();
                for (String token : tokens) {
                    normalised.addAll(lexemes.get(new SearchIndex.ConfigToken(config, token)));
                }
                result.add(new ConfigTerms(config, normalised));
            }
        }
        return result;
    }

    /** Collection statistics: per field, documents with any term and total length; per term and field, df. */
    private static final class Bm25Statistics {
        final long[] docCount;
        final long[] totalLength;
        final Map<String, long[]> documentFrequency;

        Bm25Statistics(long[] docCount, long[] totalLength, Map<String, long[]> documentFrequency) {
            this.docCount = docCount;
            this.totalLength = totalLength;
            this.documentFrequency = documentFrequency;
        }
    }

    /**
     * The collection statistics of {@code table} for the given terms, over the whole table (every group), as a Lucene
     * index keeps them: per field, how many rows have any term and their total length, from the table the statistics
     * triggers keep; and per term and field, how many rows contain the term, counted from the GIN index on
     * {@code search_keys}.
     */
    private Bm25Statistics statistics(Connection connection, String table, List<String> terms) throws SQLException {
        int fieldCount = SearchIndex.COLUMNS.get(table).size();
        List<String> collection = new ArrayList<>();
        for (int f = 1; f <= fieldCount; f++) {
            collection.add("coalesce(sum(docs" + f + "), 0)::bigint, coalesce(sum(length" + f + "), 0)::bigint");
        }
        long[][] totals = Jdbc.query(connection,
                "SELECT " + String.join(", ", collection) + " FROM "
                        + names().table(GraphitiSchemaSql.STATISTICS_TABLE) + " WHERE table_name = ?",
                r -> {
                    long[] docs = new long[fieldCount];
                    long[] lengths = new long[fieldCount];
                    for (int f = 1; f <= fieldCount; f++) {
                        docs[f - 1] = r.getLong(2 * f - 1);
                        lengths[f - 1] = r.getLong(2 * f);
                    }
                    return new long[][] {docs, lengths};
                },
                Param.text(names().name(table))).get(0);

        List<String> keys = new ArrayList<>();
        for (String term : terms) {
            for (int f = 0; f < fieldCount; f++) {
                keys.add(SearchIndex.key(f, term));
            }
        }
        // Answered from the GIN index on search_keys: no row value is read.
        List<Long> counts = Jdbc.query(connection,
                "SELECT (SELECT count(*) FROM " + names().table(table) + " AS s WHERE s.search_keys @> ARRAY[k.key]) "
                        + "FROM unnest(CAST(? AS text[])) WITH ORDINALITY AS k(key, i) ORDER BY k.i",
                r -> r.getLong(1), Param.textArray(keys));
        Map<String, long[]> documentFrequency = new LinkedHashMap<>();
        int i = 0;
        for (String term : terms) {
            long[] df = new long[fieldCount];
            for (int f = 0; f < fieldCount; f++) {
                df[f] = counts.get(i++);
            }
            documentFrequency.put(term, df);
        }
        return new Bm25Statistics(totals[0], totals[1], documentFrequency);
    }

    /**
     * The parts of a BM25 full-text statement: {@code from}, the candidate rows (any query term, found through the
     * GIN index on {@code search_keys}, in the searched groups) under the table's alias, with their score;
     * {@code score}, the score column; {@code match}, the condition keeping the rows that contain a query term under
     * their own configuration; and {@link #topK}, a statement picking the best ids from narrow rows first.
     */
    private static final class Bm25Sql {
        final String from;
        final String score;
        final String match;
        private final String narrow;
        private final String table;
        private final String alias;

        Bm25Sql(String from, String score, String match, String narrow, String table, String alias) {
            this.from = from;
            this.score = score;
            this.match = match;
            this.narrow = narrow;
            this.table = table;
            this.alias = alias;
        }

        /** Without filters on the records, the best ids are picked from narrow rows first, then joined. */
        String topK(String columns, String limit) {
            return "SELECT " + columns + ", top.bm_score FROM (SELECT sc.uuid, sc.bm_score FROM " + narrow
                    + " AS sc WHERE sc.bm_score > 0 ORDER BY sc.bm_score DESC, sc.uuid LIMIT " + limit + ") AS top "
                    + "JOIN " + table + " AS " + alias + " ON " + alias + ".uuid = top.uuid "
                    + "ORDER BY top.bm_score DESC, top.uuid";
        }
    }

    /** A query term some row has, its column index and the fields it occurs in. */
    private static final class Present {
        final String term;
        final int index;
        final List<Integer> fields;

        Present(String term, int index, List<Integer> fields) {
            this.term = term;
            this.index = index;
            this.fields = fields;
        }
    }

    /**
     * The BM25 statement parts, or {@code null} when no row can match.
     *
     * <p>The score is Lucene's BM25 as the in-memory driver computes it: for each field, then each query term (repeats
     * included), {@code idf * (tf * (k1 + 1)) / (tf + k1 * (1 - b + b * length / averageLength))} with
     * {@code idf = ln(1 + (N - df + 0.5) / (df + 0.5))}, added up in that order. The inverse document frequencies and
     * average lengths are computed here, in Java, with the in-memory driver's expressions, and sent as parameters;
     * PostgreSQL does the rest with the same floating-point operations in the same order (a term a row lacks adds
     * exactly zero), so scores, and so ties, come out bit for bit the same.
     */
    private Bm25Sql bm25(SqlBuilder b, List<ConfigTerms> terms, Bm25Statistics statistics, Set<String> candidates,
            List<String> groupIds, String table, String alias) {
        int fieldCount = SearchIndex.COLUMNS.get(table).size();

        // The (term, field) pairs some row has; any other pair adds nothing to any score.
        Map<String, Present> present = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> entry : statistics.documentFrequency.entrySet()) {
            List<Integer> fields = new ArrayList<>();
            for (int f = 0; f < fieldCount; f++) {
                if (entry.getValue()[f] > 0) {
                    fields.add(f);
                }
            }
            if (!fields.isEmpty()) {
                present.put(entry.getKey(), new Present(entry.getKey(), present.size() + 1, fields));
            }
        }
        if (present.isEmpty()) {
            return null;
        }

        String k1 = b.doubleValue(FullText.K1);
        String k1Plus1 = b.doubleValue(FullText.K1 + 1);
        String oneMinusB = b.doubleValue(1 - FullText.B);
        String bp = b.doubleValue(FullText.B);
        String[] average = new String[fieldCount];
        for (int f = 0; f < fieldCount; f++) {
            average[f] = statistics.docCount[f] > 0
                    ? b.doubleValue((double) statistics.totalLength[f] / statistics.docCount[f])
                    : null;
        }
        Map<String, String> idf = new HashMap<>();
        for (Present p : present.values()) {
            for (int f : p.fields) {
                long n = statistics.docCount[f];
                long df = statistics.documentFrequency.get(p.term)[f];
                idf.put(p.term + "\u0000" + f, b.doubleValue(Math.log(1 + ((n - df + 0.5) / (df + 0.5)))));
            }
        }

        StringBuilder cases = new StringBuilder();
        for (ConfigTerms q : terms) {
            List<String> sum = new ArrayList<>();
            sum.add("0::float8");
            for (int f = 0; f < fieldCount; f++) {
                for (String term : q.terms) {
                    Present p = present.get(term);
                    if (p != null && p.fields.contains(f)) {
                        String tf = "x.bm_t" + p.index + "_" + f;
                        sum.add("coalesce(" + idf.get(term + "\u0000" + f) + " * (" + tf + " * " + k1Plus1 + ") / ("
                                + tf + " + (" + k1 + " * (" + oneMinusB + " + (" + bp + " * x.bm_len" + f + " / "
                                + average[f] + ")))), 0)");
                    }
                }
            }
            if (sum.size() > 1) {
                cases.append(" WHEN CAST(").append(b.text(q.config)).append(" AS regconfig) THEN ")
                        .append(String.join(" + ", sum));
            }
        }
        if (cases.length() == 0) {
            return null;
        }

        // Nested derived tables, each fenced with OFFSET 0 so that the planner neither repeats work in every use nor
        // caches it: each candidate's term map is decompressed once (jsonb || '{}' returns it detoasted), its query
        // terms' entries are looked up once, its frequencies and lengths decoded once, and its score computed once.
        List<String> termColumns = new ArrayList<>();
        List<String> valueColumns = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Present p : present.values()) {
            termColumns.add("s1.bm_terms -> " + b.text(p.term) + " AS bm_t" + p.index);
            for (int f : p.fields) {
                valueColumns.add(SearchIndex.frequencySql("tf.bm_t" + p.index, f) + "::float8 AS bm_t" + p.index + "_"
                        + f);
                if (candidates == null || candidates.contains(p.term)) {
                    keys.add(SearchIndex.key(f, p.term));
                }
            }
        }
        for (int f = 0; f < fieldCount; f++) {
            valueColumns.add("tf.search_lengths[" + (f + 1) + "]::float8 AS bm_len" + f);
        }
        String groups = groupIds == null ? "" : " AND s.group_id = ANY(" + b.textArray(groupIds) + ")";
        String where = "WHERE s.search_keys && " + b.textArray(keys) + groups;
        String qualified = names().table(table);
        String caseSql = cases.toString();
        String terms1 = String.join(", ", termColumns);
        String values = String.join(", ", valueColumns);
        String wide = scored(true, caseSql, values, terms1, qualified, where);
        String narrow = scored(false, caseSql, values, terms1, qualified, where);
        return new Bm25Sql(wide + " AS " + alias, alias + ".bm_score", alias + ".bm_score > 0", narrow, qualified,
                alias);
    }

    private static String scored(boolean wide, String cases, String values, String termColumns, String table,
            String where) {
        return "(SELECT " + (wide ? "x.*" : "x.uuid") + ", CASE x.text_search_config" + cases + " END AS bm_score FROM ("
                + "SELECT " + (wide ? "tf.*" : "tf.uuid, tf.text_search_config") + ", " + values + " FROM ("
                + "SELECT " + (wide ? "s1.*" : "s1.uuid, s1.text_search_config, s1.search_lengths") + ", "
                + termColumns + " FROM ("
                + "SELECT " + (wide ? "s.*" : "s.uuid, s.text_search_config, s.search_lengths") + ", "
                + "s.search_terms || '{}'::jsonb AS bm_terms FROM " + table + " AS s " + where + " OFFSET 0) AS s1 "
                + "OFFSET 0) AS tf OFFSET 0) AS x OFFSET 0)";
    }

    /** The rarest terms to try first, and the most any row without them can score. */
    private static final class Prune {
        final Set<String> terms;
        final double bound;

        Prune(Set<String> terms, double bound) {
            this.terms = terms;
            this.bound = bound;
        }
    }

    /** A query term's most possible score and how many rows hold it. */
    private static final class RankedTerm {
        final String term;
        final double bound;
        final long rows;

        RankedTerm(String term, double bound, long rows) {
            this.term = term;
            this.bound = bound;
            this.rows = rows;
        }
    }

    /**
     * Lucene's MaxScore idea, for queries mixing rare and common terms: a term adds less than {@code idf * (k1 + 1)}
     * per field and occurrence in the query, however often a row repeats it. Taking the query's highest-scoring terms
     * first, while the rows containing them stay few, a row with none of them scores below {@code bound}, the sum of
     * the other terms' maxima. So if the rows containing one of {@code terms} already give {@code limit} results
     * scoring above {@code bound}, those are the answer, exactly as a full pass would rank them, and the many rows
     * holding only common terms are never read. Returns {@code null} when no split is worth trying (one configuration
     * only).
     */
    private static Prune prune(List<ConfigTerms> terms, Bm25Statistics statistics) {
        List<ConfigTerms> withTerms = new ArrayList<>();
        for (ConfigTerms q : terms) {
            if (!q.terms.isEmpty()) {
                withTerms.add(q);
            }
        }
        if (withTerms.size() != 1) {
            return null;
        }

        Map<String, Integer> occurrences = new LinkedHashMap<>();
        for (String term : withTerms.get(0).terms) {
            occurrences.merge(term, 1, Integer::sum);
        }
        List<RankedTerm> ranked = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : occurrences.entrySet()) {
            long[] df = statistics.documentFrequency.get(entry.getKey());
            double bound = 0.0;
            long rows = 0;
            for (int f = 0; f < df.length; f++) {
                rows += df[f];
                if (df[f] > 0) {
                    long n = statistics.docCount[f];
                    bound += Math.log(1 + ((n - df[f] + 0.5) / (df[f] + 0.5))) * (FullText.K1 + 1);
                }
            }
            if (rows > 0) {
                ranked.add(new RankedTerm(entry.getKey(), bound * entry.getValue(), rows));
            }
        }
        // A stable sort, as LINQ's OrderByDescending(...).ThenBy(...).
        ranked.sort(Comparator.comparingDouble((RankedTerm t) -> t.bound).reversed()
                .thenComparingLong(t -> t.rows));

        // Worth it only when a full pass would read many rows, and the first pass reads a quarter of them at most.
        long maxDocs = 0;
        for (long d : statistics.docCount) {
            maxDocs = Math.max(maxDocs, d);
        }
        long totalRows = 0;
        for (RankedTerm t : ranked) {
            totalRows += t.rows;
        }
        long fullPass = Math.min(maxDocs, totalRows);
        if (fullPass < 4_000) {
            return null;
        }

        long budget = fullPass / 4;
        Set<String> chosen = new HashSet<>();
        long rows = 0;
        for (RankedTerm term : ranked) {
            if (rows + term.rows > budget) {
                break;
            }
            rows += term.rows;
            chosen.add(term.term);
        }
        if (chosen.isEmpty() || chosen.size() == ranked.size()) {
            return null;
        }

        // A margin far above floating-point rounding keeps the bound strict.
        double rest = 0.0;
        for (RankedTerm t : ranked) {
            if (!chosen.contains(t.term)) {
                rest += t.bound;
            }
        }
        return new Prune(Collections.unmodifiableSet(chosen), (rest * (1 + 1e-9)) + 1e-9);
    }

    // ----- Similarity and graph helpers -----

    private void appendSimilarity(SqlBuilder b, String columns, String from, String embedding, String vector,
            List<String> conditions, int limit, double minScore) {
        String min = b.doubleValue(minScore);
        String limitParam = b.intValue(limit);
        b.append("SELECT s.* FROM (SELECT " + columns + ", 1 - (" + embedding + " <=> " + vector + ") / 2 AS score FROM "
                + from)
                .append(FilterSql.where(conditions, " WHERE "));
        if (core.options().isApproximateVectorSearch()) {
            // Ordering by the distance operator lets the HNSW index answer the inner query.
            b.append(" ORDER BY " + embedding + " <=> " + vector + " LIMIT " + limitParam);
        }
        // NaN (a zero vector) is excluded explicitly: PostgreSQL sorts NaN above every number.
        // The minimum is exclusive, as upstream (score > min_score).
        b.append(") AS s WHERE s.score > " + min + " AND s.score <> 'NaN'::float8 ")
                .append("ORDER BY s.score DESC, s.uuid LIMIT " + limitParam);
    }

    /**
     * Starts a {@code WITH RECURSIVE} clause defining {@code bfs(origin, origin_group, uuid, depth)}: every entity
     * reachable from each origin within {@code maxDepth} hops. Entity origins are at depth 0; entities an episode
     * origin mentions are at depth 1; each fact, followed from source to target as upstream's directed Cypher paths,
     * adds a hop. Shortest walks are simple paths, so the reachable set equals upstream's relationship-unique paths.
     */
    private void appendBfs(SqlBuilder b, List<String> originUuids, int maxDepth, List<String> groupIds) {
        String origins = b.textArray(new ArrayList<>(new LinkedHashSet<>(originUuids)));
        String depth = b.intValue(maxDepth);
        String originGroup = groupIds == null ? "" : " AND o.group_id = ANY(" + b.textArray(groupIds) + ")";
        SqlNames n = names();
        String facts = n.table(SqlNames.ENTITY_EDGES);
        b.append("WITH RECURSIVE ")
                .append("origins AS (")
                .append("SELECT o.uuid, o.group_id, FALSE AS is_episode FROM " + n.table(SqlNames.ENTITIES) + " o ")
                .append("WHERE o.uuid = ANY(" + origins + ")" + originGroup + " ")
                .append("UNION ALL SELECT o.uuid, o.group_id, TRUE FROM " + n.table(SqlNames.EPISODES) + " o ")
                .append("WHERE o.uuid = ANY(" + origins + ")" + originGroup + "), ")
                .append("bfs(origin, origin_group, uuid, depth) AS (")
                .append("SELECT o.uuid, o.group_id, o.uuid, 0 FROM origins o WHERE NOT o.is_episode ")
                .append("UNION SELECT o.uuid, o.group_id, me.target_node_uuid, 1 FROM origins o ")
                .append("JOIN " + n.table(SqlNames.EPISODIC_EDGES) + " me ON me.source_node_uuid = o.uuid ")
                .append("WHERE o.is_episode AND " + depth + " >= 1 ")
                .append("UNION SELECT b.origin, b.origin_group, f.target_node_uuid, b.depth + 1 FROM bfs b ")
                .append("JOIN " + facts + " f ON f.source_node_uuid = b.uuid WHERE b.depth < " + depth + ")");
    }

    private String endpointJoins(SearchFilters filters, String e) {
        if (!FilterSql.needsEndpoints(filters)) {
            return "";
        }
        String entities = names().table(SqlNames.ENTITIES);
        return " JOIN " + entities + " AS n ON n.uuid = " + e + ".source_node_uuid "
                + "JOIN " + entities + " AS m ON m.uuid = " + e + ".target_node_uuid";
    }

    private static void addGroupCondition(SqlBuilder b, List<String> groupIds, String alias, List<String> c) {
        if (groupIds != null) {
            c.add(alias + ".group_id = ANY(" + b.textArray(groupIds) + ")");
        }
    }

    private <T> List<T> list(SqlBuilder b, Jdbc.RowMapper<T> map) {
        return core.withConnection(c -> Jdbc.query(c, b, map));
    }
}
