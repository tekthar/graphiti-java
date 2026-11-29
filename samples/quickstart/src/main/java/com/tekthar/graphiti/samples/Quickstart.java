// Copyright 2025, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from examples/quickstart/quickstart_neo4j.py (Graphiti v0.31.2), by way of graphiti-net's samples/Quickstart.
//
// The graph lives in PostgreSQL when GRAPH_JDBC_URL is set, and in memory otherwise. See README.md next to this file.

package com.tekthar.graphiti.samples;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.AddEpisodeRequest;
import com.tekthar.graphiti.Graphiti;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.crossencoder.OpenAIRerankerClient;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresGraphOptions;
import com.tekthar.graphiti.embedder.OpenAIEmbedder;
import com.tekthar.graphiti.embedder.OpenAIEmbedderConfig;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.OpenAIClient;
import com.tekthar.graphiti.llm.TokenUsage;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.search.SearchConfig;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import com.tekthar.graphiti.search.SearchResults;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.postgresql.ds.PGSimpleDataSource;

/** Adds four episodes about California politicians, then searches facts and entities. */
public final class Quickstart {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss'Z'");

    private Quickstart() {
    }

    public static void main(String[] args) throws Exception {
        //////////////////////////////////////////////////
        // CONFIGURATION
        //////////////////////////////////////////////////
        // Models and storage come from environment variables.
        // The OpenAI clients read OPENAI_API_KEY themselves.
        //////////////////////////////////////////////////

        if (setting("OPENAI_API_KEY", "").isEmpty()) {
            System.err.println("Set OPENAI_API_KEY first.");
            System.exit(1);
        }

        String model = setting("LLM_MODEL", "gpt-5-mini");
        LLMConfig llmConfig = LLMConfig.builder().model(model).smallModel(setting("SMALL_LLM_MODEL", model)).build();
        OpenAIEmbedderConfig embedderConfig = OpenAIEmbedderConfig.builder()
                .embeddingModel(setting("EMBEDDING_MODEL", OpenAIEmbedderConfig.DEFAULT_EMBEDDING_MODEL))
                .embeddingDim(Integer.parseInt(setting("EMBEDDING_DIM", "1024")))
                .build();
        LLMConfig rerankerConfig = LLMConfig.builder()
                .model(setting("RERANKER_MODEL", OpenAIRerankerClient.DEFAULT_MODEL))
                .build();

        String jdbcUrl = setting("GRAPH_JDBC_URL", "");
        GraphDriver driver;
        if (jdbcUrl.isEmpty()) {
            driver = new InMemoryGraphDriver();
            System.out.println("Storage: in memory. Models: " + model + ", " + embedderConfig.getEmbeddingModel() + ".");
        } else {
            // In an application server or a Jira/Confluence plugin, pass the host's pooled DataSource instead.
            PGSimpleDataSource dataSource = new PGSimpleDataSource();
            dataSource.setUrl(jdbcUrl);
            driver = new PostgresDriver(dataSource, PostgresGraphOptions.builder()
                    .schema("graphiti_quickstart") // the sample clears this schema on every run
                    .embeddingDimension(embedderConfig.getEmbeddingDim())
                    .build());
            System.out.println("Storage: PostgreSQL. Models: " + model + ", " + embedderConfig.getEmbeddingModel()
                    + ".");
        }

        //////////////////////////////////////////////////
        // INITIALIZATION
        //////////////////////////////////////////////////
        // Create the tables and indexes. This is
        // required before using other Graphiti
        // functionality, and safe to repeat.
        //////////////////////////////////////////////////

        OpenAIClient llmClient = new OpenAIClient(llmConfig);
        try (Graphiti graphiti = Graphiti.builder(driver)
                .llmClient(llmClient)
                .embedder(new OpenAIEmbedder(embedderConfig))
                .crossEncoder(new OpenAIRerankerClient(rerankerConfig, llmClient))
                .build()) {
            graphiti.buildIndicesAndConstraints().join();

            // Start from an empty graph, so every run prints the same kind of output. In PostgreSQL this clears only
            // the sample's own schema.
            graphiti.clearData().join();

            //////////////////////////////////////////////////
            // ADDING EPISODES
            //////////////////////////////////////////////////
            // Episodes are the primary units of information
            // in Graphiti. They can be text or structured JSON
            // and are automatically processed to extract entities
            // and relationships.
            //////////////////////////////////////////////////

            ObjectMapper json = new ObjectMapper();
            Map<String, Object> newsom = new LinkedHashMap<>();
            newsom.put("name", "Gavin Newsom");
            newsom.put("position", "Governor");
            newsom.put("state", "California");
            newsom.put("previous_role", "Lieutenant Governor");
            newsom.put("previous_location", "San Francisco");
            Map<String, Object> newsomTerm = new LinkedHashMap<>();
            newsomTerm.put("name", "Gavin Newsom");
            newsomTerm.put("position", "Governor");
            newsomTerm.put("term_start", "January 7, 2019");
            newsomTerm.put("term_end", "Present");

            List<Object[]> episodes = List.of(
                    new Object[] {"Kamala Harris is the Attorney General of California. She was previously "
                            + "the district attorney for San Francisco.", EpisodeType.TEXT, "podcast transcript"},
                    new Object[] {"As AG, Harris was in office from January 3, 2011 – January 3, 2017",
                            EpisodeType.TEXT, "podcast transcript"},
                    new Object[] {json.writeValueAsString(newsom), EpisodeType.JSON, "podcast metadata"},
                    new Object[] {json.writeValueAsString(newsomTerm), EpisodeType.JSON, "podcast metadata"});

            for (int i = 0; i < episodes.size(); i++) {
                Object[] episode = episodes.get(i);
                EpisodeType type = (EpisodeType) episode[1];
                graphiti.addEpisode(AddEpisodeRequest.builder("Freakonomics Radio " + i, (String) episode[0],
                                (String) episode[2], OffsetDateTime.now(ZoneOffset.UTC))
                        .source(type)
                        .build()).join();
                System.out.println("Added episode: Freakonomics Radio " + i + " (" + type.toStorageName() + ")");
            }

            //////////////////////////////////////////////////
            // BASIC SEARCH
            //////////////////////////////////////////////////
            // The simplest way to retrieve relationships (edges)
            // is search, which runs a hybrid search combining
            // semantic similarity and BM25-style keyword retrieval.
            //////////////////////////////////////////////////

            String query = "Who was the California Attorney General?";
            System.out.println("\nSearching for: '" + query + "'");
            List<EntityEdge> results = graphiti.search(query).join();

            System.out.println("\nSearch Results:");
            printFacts(results);

            //////////////////////////////////////////////////
            // CENTER NODE SEARCH
            //////////////////////////////////////////////////
            // For more contextually relevant results, use a
            // center node to rerank search results by their
            // graph distance to a specific node.
            //////////////////////////////////////////////////

            if (!results.isEmpty()) {
                String centerNodeUuid = results.get(0).getSourceNodeUuid();
                System.out.println("\nReranking search results based on graph distance:");
                System.out.println("Using center node UUID: " + centerNodeUuid);

                List<EntityEdge> reranked = graphiti
                        .search(query, SearchOptions.builder().centerNodeUuid(centerNodeUuid).build())
                        .join();

                System.out.println("\nReranked Search Results:");
                printFacts(reranked);
            } else {
                System.out.println("No results found in the initial search to use as center node.");
            }

            //////////////////////////////////////////////////
            // NODE SEARCH USING SEARCH RECIPES
            //////////////////////////////////////////////////
            // Predefined search recipes cover common
            // scenarios. NODE_HYBRID_SEARCH_RRF retrieves
            // nodes (entities) instead of edges (facts).
            //////////////////////////////////////////////////

            System.out.println("\nPerforming node search with the standard recipe NODE_HYBRID_SEARCH_RRF:");

            // Recipes are immutable: copy one with a different limit.
            SearchConfig nodeSearchConfig = SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF.toBuilder().limit(5).build();
            SearchResults nodeResults = graphiti.search("California Governor", nodeSearchConfig).join();

            System.out.println("\nNode Search Results:");
            for (EntityNode node : nodeResults.getNodes()) {
                System.out.println("Node UUID: " + node.getUuid());
                System.out.println("Node Name: " + node.getName());
                String summary = node.getSummary().replaceAll("\\R", " ");
                summary = summary.length() > 100 ? summary.substring(0, 100) + "..." : summary;
                System.out.println("Content Summary: " + summary);
                System.out.println("Node Labels: " + String.join(", ", node.getLabels()));
                System.out.println("Created At: " + FORMAT.format(node.getCreatedAt()));
                if (!node.getAttributes().isEmpty()) {
                    System.out.println("Attributes:");
                    node.getAttributes().forEach((key, value) -> System.out.println("  " + key + ": " + value));
                }
                System.out.println("---");
            }

            TokenUsage usage = graphiti.getTokenTracker().getTotalUsage();
            System.out.println("\nTokens used: " + usage.getInputTokens() + " input, " + usage.getOutputTokens()
                    + " output.");

            //////////////////////////////////////////////////
            // CLEANUP
            //////////////////////////////////////////////////
            // try-with-resources closes Graphiti, which
            // releases the driver's resources.
            //////////////////////////////////////////////////
        }
        System.out.println("\nConnection closed");
    }

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static void printFacts(List<EntityEdge> facts) {
        for (EntityEdge fact : facts) {
            System.out.println("UUID: " + fact.getUuid());
            System.out.println("Fact: " + fact.getFact());
            if (fact.getValidAt() != null) {
                System.out.println("Valid from: "
                        + FORMAT.format(fact.getValidAt().withOffsetSameInstant(ZoneOffset.UTC)));
            }
            if (fact.getInvalidAt() != null) {
                System.out.println("Valid until: "
                        + FORMAT.format(fact.getInvalidAt().withOffsetSameInstant(ZoneOffset.UTC)));
            }
            System.out.println("---");
        }
    }
}
