// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Search.cs (no
// upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchDefaults;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Full-text, similarity and breadth-first search, and connected-node lookups. Part of {@link DriverConformanceSuite}. */
public abstract class SearchConformance extends EpisodeConformance {
    /** The default limit of graphiti-net's search methods. */
    protected static final int LIMIT = SearchDefaults.RELEVANT_SCHEMA_LIMIT;

    /** The default minimum similarity score of graphiti-net's search methods. */
    protected static final double MIN_SCORE = SearchDefaults.DEFAULT_MIN_SCORE;

    private static final SearchFilters NO_FILTER = SearchFilters.NONE;

    protected SearchOperations search() {
        return driver().searchOps();
    }

    // ---------------------------------------------------------------- full-text

    @Test
    public void nodeFulltextSearchRanksByRelevanceOnNameAndSummary() {
        String group = newGroup();
        EntityNode both = entity(group, "Quokka Zebra", "A quokka zebra habitat survey.");
        EntityNode nameOnly = entity(group, "Quokka", "Lives on islands.");
        EntityNode summaryOnly = entity(group, "Rottnest", "Home of the zebra crossing.");
        EntityNode neither = entity(group, "Wombat", "Burrowing marsupial.");
        save(both, nameOnly, summaryOnly, neither);

        List<EntityNode> result = search().nodeFulltextSearch("quokka zebra", NO_FILTER, List.of(group), LIMIT);
        assertEquals(both.getUuid(), result.get(0).getUuid());
        assertSameNodes(List.of(both, nameOnly, summaryOnly), result);
        assertEntity(both, result.get(0));

        assertSameNodes(List.of(summaryOnly), search().nodeFulltextSearch("crossing", NO_FILTER, List.of(group),
                LIMIT));
        assertSameNodes(List.of(neither), search().nodeFulltextSearch("MARSUPIAL", NO_FILTER, List.of(group),
                LIMIT));
        assertEquals(1, search().nodeFulltextSearch("quokka zebra", NO_FILTER, List.of(group), 1).size());
    }

    @Test
    public void factFulltextSearchRanksByRelevanceOnNameAndFact() {
        String group = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        save(alice, bob);
        EntityEdge both = fact(group, alice, bob, "MENTORS", "Alice mentors Bob in pottery and pottery glazing.");
        EntityEdge nameOnly = fact(group, bob, alice, "MENTORS", "Bob coaches Alice at chess.");
        EntityEdge factOnly = fact(group, alice, bob, "KNOWS", "Alice knows Bob from a pottery class.");
        EntityEdge neither = fact(group, bob, alice, "KNOWS", "Bob knows Alice from school.");
        save(both, nameOnly, factOnly, neither);

        List<EntityEdge> result = search().edgeFulltextSearch("mentors pottery", NO_FILTER, List.of(group), LIMIT);
        assertEquals(both.getUuid(), result.get(0).getUuid());
        assertSameEdges(List.of(both, nameOnly, factOnly), result);
        assertFact(both, result.get(0));
        assertEquals(2, search().edgeFulltextSearch("mentors pottery", NO_FILTER, List.of(group), 2).size());
        assertSameEdges(List.of(nameOnly), search().edgeFulltextSearch("chess", NO_FILTER, List.of(group), LIMIT));
    }

    @Test
    public void episodeFulltextSearchRanksByRelevanceOnContentSourceAndSourceDescription() {
        String group = newGroup();
        EpisodicNode both = episode(group, "e1", "Meeting about the lighthouse budget and lighthouse repairs.",
                e -> e.setSourceDescription("lighthouse minutes"));
        EpisodicNode contentOnly = episode(group, "e2", "The budget was approved.",
                e -> e.setSourceDescription("email"));
        EpisodicNode descriptionOnly = episode(group, "e3", "Nothing to report.",
                e -> e.setSourceDescription("lighthouse log"));
        EpisodicNode neither = episode(group, "e4", "Weather was fine.", e -> e.setSourceDescription("diary"));
        save(both, contentOnly, descriptionOnly, neither);

        List<EpisodicNode> result = search().episodeFulltextSearch("lighthouse budget", NO_FILTER, List.of(group),
                LIMIT);
        assertEquals(both.getUuid(), result.get(0).getUuid());
        assertSameNodes(List.of(both, contentOnly, descriptionOnly), result);
        assertEpisode(both, result.get(0));
        assertSameNodes(List.of(descriptionOnly, both),
                search().episodeFulltextSearch("lighthouse", NO_FILTER, List.of(group), LIMIT));

        // As upstream, the source type is indexed too, by its stored name.
        EpisodicNode json = episode(group, "e5", "Nothing to see.", e -> {
            e.setSource(EpisodeType.JSON);
            e.setSourceDescription("api");
        });
        save(json);
        assertSameNodes(List.of(json), search().episodeFulltextSearch("json", NO_FILTER, List.of(group), LIMIT));
    }

    @Test
    public void communityFulltextSearchRanksByRelevanceOnName() {
        String group = newGroup();
        CommunityNode both = community(group, "Glacier Hikers Glacier Club", null, "unrelated words");
        CommunityNode one = community(group, "Hikers", null, "glacier");
        CommunityNode neither = community(group, "Chess players");
        save(both, one, neither);

        List<CommunityNode> result = search().communityFulltextSearch("glacier hikers", List.of(group), LIMIT);
        assertEquals(nodeIds(both, one), nodeIds(result));
        assertCommunity(both, result.get(0));
        assertEquals(1, search().communityFulltextSearch("glacier hikers", List.of(group), 1).size());
    }

    @Test
    public void fulltextStatisticsCoverEveryGroupAsOneLuceneIndex() {
        String group = newGroup();
        String other = newGroup();
        String common = uniqueWord();
        String rare = uniqueWord();
        List<String> ids = new ArrayList<>(List.of(newUuid(), newUuid()));
        Collections.sort(ids);
        EntityNode withCommon = entity(group, common, n -> {
            n.setUuid(ids.get(0));
            n.setCreatedAt(day(1));
        });
        EntityNode withRare = entity(group, rare, n -> {
            n.setUuid(ids.get(1));
            n.setCreatedAt(day(1));
        });
        save(withCommon, withRare);
        List<EntityNode> others = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            others.add(entity(other, common));
        }
        save(others.toArray(new EntityNode[0]));

        // Within the searched group both terms occur once, and the tie would go to the smaller id; across the whole
        // index (upstream's Lucene statistics) the term the other group shares is common and weighs less.
        List<EntityNode> result = search().nodeFulltextSearch(common + " " + rare, NO_FILTER, List.of(group), LIMIT);
        assertEquals(List.of(withRare.getUuid(), withCommon.getUuid()), nodeIds(result));
    }

    @Test
    public void fulltextRepeatedQueryTermsCountEachTime() {
        String group = newGroup();
        String first = uniqueWord();
        String second = uniqueWord();
        List<String> ids = new ArrayList<>(List.of(newUuid(), newUuid()));
        Collections.sort(ids);
        EntityNode withFirst = entity(group, first, n -> {
            n.setUuid(ids.get(0));
            n.setCreatedAt(day(1));
        });
        EntityNode withSecond = entity(group, second, n -> {
            n.setUuid(ids.get(1));
            n.setCreatedAt(day(1));
        });
        save(withFirst, withSecond);

        // Equal scores tie by id; a repeated term adds its score again, as in Lucene's OR query.
        assertEquals(List.of(withFirst.getUuid(), withSecond.getUuid()),
                nodeIds(search().nodeFulltextSearch(second + " " + first, NO_FILTER, List.of(group), LIMIT)));
        assertEquals(List.of(withSecond.getUuid(), withFirst.getUuid()), nodeIds(search().nodeFulltextSearch(
                second + " " + second + " " + first, NO_FILTER, List.of(group), LIMIT)));
    }

    @Test
    public void fulltextSplitsWordsLikeLucenesStandardTokenizer() {
        String group = newGroup();
        String word = uniqueWord() + "x"; // ends in a letter, so that an apostrophe joins it to the next
        EntityNode ann = entity(group, "Ann");
        EntityNode ben = entity(group, "Ben");
        save(ann, ben);
        EntityEdge fact = fact(group, ann, ben, "ADDED_" + word.toUpperCase(Locale.ROOT) + "_TO",
                word + "'s plan grew to 1,000 seats");
        save(fact);

        // Underscores join words; an apostrophe joins letters and a comma digits.
        assertSameEdges(List.of(fact),
                search().edgeFulltextSearch("added_" + word + "_to", NO_FILTER, List.of(group), LIMIT));
        assertSameEdges(List.of(fact), search().edgeFulltextSearch(word.toUpperCase(Locale.ROOT) + "'S", NO_FILTER,
                List.of(group), LIMIT));
        assertSameEdges(List.of(fact), search().edgeFulltextSearch("1,000", NO_FILTER, List.of(group), LIMIT));
        assertTrue(search().edgeFulltextSearch(word + " added 000", NO_FILTER, List.of(group), LIMIT).isEmpty());
    }

    @Test
    public void fulltextSearchRestrictsToTheGivenGroups() {
        String group = newGroup();
        String otherGroup = newGroup();
        String word = uniqueWord();
        EntityNode mine = entity(group, word + " one");
        EntityNode theirs = entity(otherGroup, word + " two");
        save(mine, theirs);
        EntityEdge fact = fact(group, mine, mine, "SAYS", word + " fact");
        EntityEdge otherFact = fact(otherGroup, theirs, theirs, "SAYS", word + " fact");
        save(fact, otherFact);
        EpisodicNode episode = episode(group, "e", word + " episode");
        EpisodicNode otherEpisode = episode(otherGroup, "e", word + " episode");
        save(episode, otherEpisode);
        CommunityNode community = community(group, word + " community");
        CommunityNode otherCommunity = community(otherGroup, word + " community");
        save(community, otherCommunity);

        assertSameNodes(List.of(mine), search().nodeFulltextSearch(word, NO_FILTER, List.of(group), LIMIT));
        assertSameNodes(List.of(mine, theirs),
                search().nodeFulltextSearch(word, NO_FILTER, List.of(group, otherGroup), LIMIT));
        assertSameNodes(List.of(mine, theirs), search().nodeFulltextSearch(word, NO_FILTER, null, LIMIT));
        assertTrue(search().nodeFulltextSearch(word, NO_FILTER, List.of(), LIMIT).isEmpty());

        assertSameEdges(List.of(fact), search().edgeFulltextSearch(word, NO_FILTER, List.of(group), LIMIT));
        assertSameEdges(List.of(fact, otherFact), search().edgeFulltextSearch(word, NO_FILTER, null, LIMIT));
        assertTrue(search().edgeFulltextSearch(word, NO_FILTER, List.of(), LIMIT).isEmpty());

        assertSameNodes(List.of(episode), search().episodeFulltextSearch(word, NO_FILTER, List.of(group), LIMIT));
        assertSameNodes(List.of(episode, otherEpisode), search().episodeFulltextSearch(word, NO_FILTER, null, LIMIT));
        assertTrue(search().episodeFulltextSearch(word, NO_FILTER, List.of(), LIMIT).isEmpty());

        assertSameNodes(List.of(community), search().communityFulltextSearch(word, List.of(group), LIMIT));
        assertSameNodes(List.of(community, otherCommunity), search().communityFulltextSearch(word, null, LIMIT));
        assertTrue(search().communityFulltextSearch(word, List.of(), LIMIT).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t\n"})
    public void emptyFulltextQueriesReturnNothing(String query) {
        String group = newGroup();
        EntityNode node = entity(group, "Alice", "An engineer.");
        save(node);
        save(fact(group, node, node, "IS", "Alice is Alice."));
        save(episode(group, "e", "Alice spoke."));
        save(community(group, "Alice fans"));

        assertTrue(search().nodeFulltextSearch(query, NO_FILTER, List.of(group), LIMIT).isEmpty());
        assertTrue(search().edgeFulltextSearch(query, NO_FILTER, List.of(group), LIMIT).isEmpty());
        assertTrue(search().episodeFulltextSearch(query, NO_FILTER, List.of(group), LIMIT).isEmpty());
        assertTrue(search().communityFulltextSearch(query, List.of(group), LIMIT).isEmpty());
    }

    @Test
    public void fulltextSearchIgnoresCaseAndPunctuation() {
        String group = newGroup();
        EntityNode node = entity(group, "Zanzibar-Archipelago", "Spice islands, near TANZANIA.");
        save(node);

        assertSameNodes(List.of(node), search().nodeFulltextSearch("zanzibar", NO_FILTER, List.of(group), LIMIT));
        assertSameNodes(List.of(node), search().nodeFulltextSearch("Tanzania?", NO_FILTER, List.of(group), LIMIT));
        assertSameNodes(List.of(node), search().nodeFulltextSearch("archipelago!", NO_FILTER, List.of(group), LIMIT));
    }

    // ---------------------------------------------------------------- similarity

    @Test
    public void nodeSimilaritySearchRanksByCosineWithAMinimumScore() {
        String group = newGroup();
        EntityNode exact = entity(group, "exact", n -> n.setNameEmbedding(vec(1, 0, 0)));
        EntityNode close = entity(group, "close", n -> n.setNameEmbedding(vec(0.8f, 0.6f, 0)));
        EntityNode far = entity(group, "far", n -> n.setNameEmbedding(vec(0.5f, 0.8660254f, 0)));
        EntityNode orthogonal = entity(group, "orthogonal", n -> n.setNameEmbedding(vec(0, 1, 0)));
        EntityNode opposite = entity(group, "opposite", n -> n.setNameEmbedding(vec(-1, 0, 0)));
        EntityNode none = entity(group, "none");
        save(exact, close, far, orthogonal, opposite, none);
        float[] query = vec(1, 0, 0);
        List<String> groups = List.of(group);

        List<EntityNode> result = search().nodeSimilaritySearch(query, NO_FILTER, groups, LIMIT, 0.85);
        assertEquals(nodeIds(exact, close), nodeIds(result));
        assertEntity(exact, result.get(0));

        assertEquals(nodeIds(exact, close, far),
                nodeIds(search().nodeSimilaritySearch(query, NO_FILTER, groups, LIMIT, 0.7)));
        assertEquals(nodeIds(exact, close, far, orthogonal),
                nodeIds(search().nodeSimilaritySearch(query, NO_FILTER, groups, LIMIT, 0.25)));
        assertEquals(nodeIds(exact, close), nodeIds(search().nodeSimilaritySearch(query, NO_FILTER, groups, 2, 0)));

        // Scores are Neo4j's (1 + cosine) / 2, and the minimum is exclusive, as upstream (score > min_score): the
        // orthogonal vector scores exactly 0.5 and the opposite one 0.
        assertEquals(nodeIds(exact, close, far),
                nodeIds(search().nodeSimilaritySearch(query, NO_FILTER, groups, LIMIT, 0.5)));
        assertEquals(nodeIds(exact, close, far, orthogonal),
                nodeIds(search().nodeSimilaritySearch(query, NO_FILTER, groups, LIMIT, 0)));

        // The default minimum score is 0.6 (a raw cosine above 0.2). Cosine ignores length.
        assertEquals(nodeIds(exact, close, far),
                nodeIds(search().nodeSimilaritySearch(vec(3, 0, 0), NO_FILTER, groups, LIMIT, MIN_SCORE)));
    }

    @Test
    public void factSimilaritySearchRanksByCosineAndCanBeRestrictedToEndpoints() {
        String group = newGroup();
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        save(a, b, c);
        EntityEdge ab = fact(group, a, b, "RELATES_TO", "", e -> e.setFactEmbedding(vec(1, 0, 0)));
        EntityEdge ab2 = fact(group, a, b, "RELATES_TO", "", e -> e.setFactEmbedding(vec(0.8f, 0.6f, 0)));
        EntityEdge ba = fact(group, b, a, "RELATES_TO", "", e -> e.setFactEmbedding(vec(0.6f, 0.8f, 0)));
        EntityEdge ac = fact(group, a, c, "RELATES_TO", "", e -> e.setFactEmbedding(vec(0.8f, 0, 0.6f)));
        EntityEdge bc = fact(group, b, c, "RELATES_TO", "", e -> e.setFactEmbedding(vec(0, 1, 0)));
        EntityEdge noEmbedding = fact(group, a, b);
        save(ab, ab2, ba, ac, bc, noEmbedding);
        float[] query = vec(1, 0, 0);
        List<String> groups = List.of(group);

        List<EntityEdge> result = search().edgeSimilaritySearch(query, null, null, NO_FILTER, groups, LIMIT, 0.5);
        assertEquals(ab.getUuid(), result.get(0).getUuid());
        assertSameEdges(List.of(ab, ab2, ac, ba), result);
        assertEquals(ba.getUuid(), result.get(result.size() - 1).getUuid());
        assertFact(ab, result.get(0));

        assertEquals(edgeIds(ab, ab2), edgeIds(search().edgeSimilaritySearch(query, a.getUuid(), b.getUuid(),
                NO_FILTER, groups, LIMIT, 0)));
        assertSameEdges(List.of(ab, ab2, ac),
                search().edgeSimilaritySearch(query, a.getUuid(), null, NO_FILTER, groups, LIMIT, 0));
        assertSameEdges(List.of(ac, bc),
                search().edgeSimilaritySearch(query, null, c.getUuid(), NO_FILTER, groups, LIMIT, -0.5));

        // Endpoint restriction applies with no group ids too (upstream only applies it with group ids).
        assertEquals(edgeIds(ba), edgeIds(search().edgeSimilaritySearch(query, b.getUuid(), a.getUuid(), NO_FILTER,
                null, LIMIT, 0)));
        assertTrue(search().edgeSimilaritySearch(query, c.getUuid(), a.getUuid(), NO_FILTER, null, LIMIT, -1)
                .isEmpty());
        assertEquals(1, search().edgeSimilaritySearch(query, null, null, NO_FILTER, groups, 1, 0).size());
    }

    @Test
    public void communitySimilaritySearchRanksByCosineWithAMinimumScore() {
        String group = newGroup();
        CommunityNode exact = community(group, "exact", vec(0, 0, 1));
        CommunityNode close = community(group, "close", vec(0, 0.6f, 0.8f));
        CommunityNode far = community(group, "far", vec(1, 0, 0));
        CommunityNode none = community(group, "none");
        save(exact, close, far, none);
        List<String> groups = List.of(group);

        List<CommunityNode> result = search().communitySimilaritySearch(vec(0, 0, 1), groups, LIMIT, MIN_SCORE);
        assertEquals(nodeIds(exact, close), nodeIds(result));
        assertCommunity(exact, result.get(0));
        assertEquals(nodeIds(exact, close, far),
                nodeIds(search().communitySimilaritySearch(vec(0, 0, 1), groups, LIMIT, -1)));
        assertEquals(1, search().communitySimilaritySearch(vec(0, 0, 1), groups, 1, MIN_SCORE).size());
    }

    @Test
    public void similaritySearchRestrictsToTheGivenGroups() {
        String group = newGroup();
        String otherGroup = newGroup();
        EntityNode mine = entity(group, "mine", n -> n.setNameEmbedding(vec(1, 0, 0)));
        EntityNode theirs = entity(otherGroup, "theirs", n -> n.setNameEmbedding(vec(1, 0, 0)));
        save(mine, theirs);
        EntityEdge fact = fact(group, mine, mine, "RELATES_TO", "", e -> e.setFactEmbedding(vec(1, 0, 0)));
        EntityEdge otherFact = fact(otherGroup, theirs, theirs, "RELATES_TO", "",
                e -> e.setFactEmbedding(vec(1, 0, 0)));
        save(fact, otherFact);
        CommunityNode community = community(group, "c", vec(1, 0, 0));
        CommunityNode otherCommunity = community(otherGroup, "c", vec(1, 0, 0));
        save(community, otherCommunity);
        float[] query = vec(1, 0, 0);

        assertSameNodes(List.of(mine), search().nodeSimilaritySearch(query, NO_FILTER, List.of(group), LIMIT,
                MIN_SCORE));
        assertSameNodes(List.of(mine, theirs), search().nodeSimilaritySearch(query, NO_FILTER,
                List.of(group, otherGroup), LIMIT, MIN_SCORE));
        assertTrue(search().nodeSimilaritySearch(query, NO_FILTER, List.of(), LIMIT, MIN_SCORE).isEmpty());
        assertSameEdges(List.of(fact), search().edgeSimilaritySearch(query, null, null, NO_FILTER, List.of(group),
                LIMIT, MIN_SCORE));
        assertTrue(search().edgeSimilaritySearch(query, null, null, NO_FILTER, List.of(), LIMIT, MIN_SCORE)
                .isEmpty());
        assertSameNodes(List.of(community), search().communitySimilaritySearch(query, List.of(group), LIMIT,
                MIN_SCORE));
        assertTrue(search().communitySimilaritySearch(query, List.of(), LIMIT, MIN_SCORE).isEmpty());

        if (isIsolated()) {
            assertSameNodes(List.of(mine, theirs), search().nodeSimilaritySearch(query, NO_FILTER, null, LIMIT,
                    MIN_SCORE));
            assertSameEdges(List.of(fact, otherFact), search().edgeSimilaritySearch(query, null, null, NO_FILTER,
                    null, LIMIT, MIN_SCORE));
            assertSameNodes(List.of(community, otherCommunity), search().communitySimilaritySearch(query, null,
                    LIMIT, MIN_SCORE));
        }
    }

    // ---------------------------------------------------------------- breadth-first

    /**
     * A -f1-> B -f2-> C -f3-> D, E -f4-> A, episode P mentions A, and F stands alone. B and D are Persons.
     * Breadth-first search follows facts from source to target only, as upstream's
     * {@code (origin)-[:RELATES_TO|MENTIONS*1..depth]->(n:Entity)}.
     */
    private BfsGraph saveBfsGraph() {
        BfsGraph g = new BfsGraph();
        g.group = newGroup();
        g.a = entity(g.group, "A");
        g.b = entity(g.group, "B", n -> n.setLabels(List.of("Person")));
        g.c = entity(g.group, "C");
        g.d = entity(g.group, "D", n -> n.setLabels(List.of("Person")));
        g.e = entity(g.group, "E");
        g.f = entity(g.group, "F");
        save(g.a, g.b, g.c, g.d, g.e, g.f);
        g.f1 = fact(g.group, g.a, g.b);
        g.f2 = fact(g.group, g.b, g.c);
        g.f3 = fact(g.group, g.c, g.d);
        g.f4 = fact(g.group, g.e, g.a);
        save(g.f1, g.f2, g.f3, g.f4);
        g.p = episode(g.group, "P");
        save(g.p);
        save(mention(g.group, g.p, g.a));
        return g;
    }

    private static final class BfsGraph {
        String group;
        EntityNode a;
        EntityNode b;
        EntityNode c;
        EntityNode d;
        EntityNode e;
        EntityNode f;
        EntityEdge f1;
        EntityEdge f2;
        EntityEdge f3;
        EntityEdge f4;
        EpisodicNode p;
    }

    private List<EntityNode> nodeBfs(BfsGraph g, int depth, String... origins) {
        return search().nodeBfsSearch(Arrays.asList(origins), NO_FILTER, depth, List.of(g.group), 100);
    }

    private List<EntityEdge> edgeBfs(BfsGraph g, int depth, String... origins) {
        return search().edgeBfsSearch(Arrays.asList(origins), depth, NO_FILTER, List.of(g.group), 100);
    }

    @Test
    public void nodeBfsFollowsFactsFromSourceToTargetUpToTheDepth() {
        BfsGraph g = saveBfsGraph();

        assertSameNodes(List.of(g.b), nodeBfs(g, 1, g.a.getUuid()));
        assertSameNodes(List.of(g.b, g.c), nodeBfs(g, 2, g.a.getUuid()));
        assertSameNodes(List.of(g.b, g.c, g.d), nodeBfs(g, 3, g.a.getUuid()));
        assertSameNodes(List.of(g.b, g.c, g.d), nodeBfs(g, 5, g.a.getUuid()));
        assertSameNodes(List.of(g.a, g.b), nodeBfs(g, 2, g.e.getUuid()));

        // Facts are never followed backwards: D has only an incoming fact.
        assertTrue(nodeBfs(g, 3, g.d.getUuid()).isEmpty());
        assertSameNodes(List.of(g.c, g.b), nodeBfs(g, 1, g.b.getUuid(), g.d.getUuid(), g.a.getUuid()));
        assertTrue(nodeBfs(g, 3, g.f.getUuid()).isEmpty());
        assertTrue(nodeBfs(g, 0, g.a.getUuid()).isEmpty());
        assertTrue(nodeBfs(g, 2).isEmpty());
        assertTrue(nodeBfs(g, 2, newUuid()).isEmpty());

        List<EntityNode> found = nodeBfs(g, 1, g.a.getUuid());
        assertEntity(g.b, found.stream().filter(n -> n.getUuid().equals(g.b.getUuid())).findFirst().get());
        assertEquals(2, search().nodeBfsSearch(List.of(g.a.getUuid()), NO_FILTER, 3, List.of(g.group), 2).size());
    }

    @Test
    public void nodeBfsReturnsTheOriginOnlyThroughACycle() {
        String group = newGroup();
        EntityNode x = entity(group, "X");
        EntityNode y = entity(group, "Y");
        EntityNode z = entity(group, "Z");
        save(x, y, z);
        save(fact(group, x, y), fact(group, y, x), fact(group, y, z));

        // X -> Y -> X is a path of two hops back to the origin.
        assertSameNodes(List.of(y), search().nodeBfsSearch(List.of(x.getUuid()), NO_FILTER, 1, List.of(group), 100));
        assertSameNodes(List.of(y, x, z),
                search().nodeBfsSearch(List.of(x.getUuid()), NO_FILTER, 2, List.of(group), 100));
        assertSameNodes(List.of(y),
                search().nodeBfsSearch(List.of(z.getUuid(), x.getUuid()), NO_FILTER, 1, List.of(group), 100));
    }

    @Test
    public void nodeBfsStartsFromEpisodesThroughTheirMentions() {
        BfsGraph g = saveBfsGraph();

        // The mention is the first hop.
        assertSameNodes(List.of(g.a), nodeBfs(g, 1, g.p.getUuid()));
        assertSameNodes(List.of(g.a, g.b), nodeBfs(g, 2, g.p.getUuid()));
        assertSameNodes(List.of(g.a, g.b, g.c), nodeBfs(g, 3, g.p.getUuid()));

        // Mentions are followed only from the episode to the entity, never back.
        EpisodicNode other = episode(g.group, "other");
        save(other);
        save(mention(g.group, other, g.f), mention(g.group, other, g.d));
        assertSameNodes(List.of(g.f, g.d), nodeBfs(g, 3, other.getUuid()));
    }

    @Test
    public void nodeBfsAppliesGroupsAndFilters() {
        BfsGraph g = saveBfsGraph();
        List<String> origin = List.of(g.a.getUuid());

        assertTrue(search().nodeBfsSearch(origin, NO_FILTER, 3, List.of(newGroup()), 100).isEmpty());
        assertTrue(search().nodeBfsSearch(origin, NO_FILTER, 3, List.of(), 100).isEmpty());
        assertSameNodes(List.of(g.b, g.c, g.d), search().nodeBfsSearch(origin, NO_FILTER, 3, null, 100));
        assertSameNodes(List.of(g.b, g.d), search().nodeBfsSearch(origin,
                SearchFilters.builder().nodeLabels(List.of("Person")).build(), 3, List.of(g.group), 100));

        // Entities in another group than the origin are not returned, even when joined by a fact.
        String strangerGroup = newGroup();
        EntityNode stranger = entity(strangerGroup, "Stranger");
        save(stranger);
        save(fact(g.group, g.a, stranger));
        assertSameNodes(List.of(g.b), search().nodeBfsSearch(origin, NO_FILTER, 1, null, 100));
        assertTrue(search().nodeBfsSearch(origin, NO_FILTER, 1, List.of(strangerGroup), 100).isEmpty());
    }

    @Test
    public void edgeBfsReturnsTheFactsOnPathsUpToTheDepth() {
        BfsGraph g = saveBfsGraph();

        assertSameEdges(List.of(g.f1), edgeBfs(g, 1, g.a.getUuid()));
        assertSameEdges(List.of(g.f1, g.f2), edgeBfs(g, 2, g.a.getUuid()));
        assertSameEdges(List.of(g.f1, g.f2, g.f3), edgeBfs(g, 3, g.a.getUuid()));
        assertSameEdges(List.of(g.f4, g.f1), edgeBfs(g, 2, g.e.getUuid()));
        assertSameEdges(List.of(g.f2, g.f3), edgeBfs(g, 2, g.b.getUuid()));

        // Facts are never followed backwards.
        assertTrue(edgeBfs(g, 3, g.d.getUuid()).isEmpty());
        assertSameEdges(List.of(g.f2, g.f3), edgeBfs(g, 1, g.d.getUuid(), g.b.getUuid(), g.c.getUuid()));
        assertTrue(edgeBfs(g, 3, g.f.getUuid()).isEmpty());
        assertTrue(edgeBfs(g, 0, g.a.getUuid()).isEmpty());
        assertTrue(edgeBfs(g, 2).isEmpty());

        // From an episode, the mention is the first hop.
        assertTrue(edgeBfs(g, 1, g.p.getUuid()).isEmpty());
        assertSameEdges(List.of(g.f1), edgeBfs(g, 2, g.p.getUuid()));
        assertSameEdges(List.of(g.f1, g.f2), edgeBfs(g, 3, g.p.getUuid()));

        List<EntityEdge> found = edgeBfs(g, 1, g.a.getUuid());
        assertFact(g.f1, found.stream().filter(e -> e.getUuid().equals(g.f1.getUuid())).findFirst().get());
        List<String> origin = List.of(g.a.getUuid());
        assertEquals(1, search().edgeBfsSearch(origin, 3, NO_FILTER, List.of(g.group), 1).size());
        assertTrue(search().edgeBfsSearch(origin, 3, NO_FILTER, List.of(newGroup()), 100).isEmpty());
        assertTrue(search().edgeBfsSearch(origin, 3, NO_FILTER, List.of(), 100).isEmpty());
        assertSameEdges(List.of(g.f1, g.f2, g.f3), search().edgeBfsSearch(origin, 3, NO_FILTER, null, 100));

        // Group ids restrict the facts, not the origin.
        String otherGroup = newGroup();
        EntityNode stranger = entity(otherGroup, "Stranger");
        save(stranger);
        EntityEdge crossing = fact(otherGroup, g.d, stranger);
        save(crossing);
        assertSameEdges(List.of(crossing),
                search().edgeBfsSearch(List.of(g.c.getUuid()), 2, NO_FILTER, List.of(otherGroup), 100));
    }

    // ---------------------------------------------------------------- connected nodes

    @Test
    public void connectedNodeUuidsAreTheCandidatesJoinedByAFactEitherWay() {
        String group = newGroup();
        EntityNode center = entity(group, "center");
        EntityNode outgoing = entity(group, "outgoing");
        EntityNode incoming = entity(group, "incoming");
        EntityNode twoHops = entity(group, "two hops");
        EntityNode unrelated = entity(group, "unrelated");
        save(center, outgoing, incoming, twoHops, unrelated);
        save(fact(group, center, outgoing), fact(group, incoming, center), fact(group, outgoing, twoHops));
        EpisodicNode episode = episode(group, "episode");
        save(episode);
        save(mention(group, episode, center));

        Set<String> connected = search().getConnectedNodeUuids(center.getUuid(), List.of(outgoing.getUuid(),
                incoming.getUuid(), twoHops.getUuid(), unrelated.getUuid(), episode.getUuid(), newUuid()));
        assertSameSet(List.of(outgoing.getUuid(), incoming.getUuid()), connected);
        assertTrue(search().getConnectedNodeUuids(center.getUuid(), List.of()).isEmpty());
        assertTrue(search().getConnectedNodeUuids(unrelated.getUuid(), List.of(center.getUuid(),
                outgoing.getUuid())).isEmpty());
    }
}
