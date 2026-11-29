# Third-party notices

## Graphiti

graphiti-java is a rewrite of [Graphiti](https://github.com/getzep/graphiti) in Java, by way of
[graphiti-net](https://github.com/tekthar/graphiti-net), the team's C# rewrite. Graphiti is Copyright 2024 Zep Software,
Inc., and licensed under the Apache License, Version 2.0.

Files translated from Graphiti's Python source, prompts, tests or examples keep Graphiti's copyright line and name the
upstream file and release they come from. They are listed below. Files that port only graphiti-net additions, or that
graphiti-java adds, carry the graphiti-java copyright line alone.

Baseline: Graphiti v0.31.2.

| graphiti-java file | Upstream file |
| --- | --- |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AddBulkEpisodeResults.java` | graphiti_core/graphiti.py (AddBulkEpisodeResults) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AddEpisodeBulkRequest.java` | graphiti_core/graphiti.py (the parameters of add_episode_bulk) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AddEpisodeRequest.java` | graphiti_core/graphiti.py (the parameters of add_episode) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AddEpisodeResults.java` | graphiti_core/graphiti.py (AddEpisodeResults) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AddTripletResults.java` | graphiti_core/graphiti.py (AddTripletResults) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/AdvancedSearchOptions.java` | graphiti_core/graphiti.py (the parameters of search_) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/BuildCommunitiesResults.java` | graphiti_core/graphiti.py (the (community_nodes, community_edges) tuple build_communities returns) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/EdgeNotFoundException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/EdgesNotFoundException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/EntityTypeValidationException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/Graphiti.java` | `graphiti_core/graphiti.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/GraphitiClients.java` | `graphiti_core/graphiti_types.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/GraphitiException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/GroupIdValidationException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/GroupsEdgesNotFoundException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/GroupsNodesNotFoundException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/NodeLabelValidationException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/NodeNotFoundException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/PythonFormat.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/RawEpisode.java` | graphiti_core/utils/bulk_utils.py (RawEpisode) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/RetrieveEpisodesRequest.java` | graphiti_core/graphiti.py (the parameters of retrieve_episodes) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/SagaEpisodeContent.java` | graphiti_core/graphiti.py (the (content, valid_at, created_at) tuples of summarize_saga) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/SagaEpisodeSelection.java` | graphiti_core/graphiti.py (the tuple select_saga_summary_episodes returns) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/SagaReference.java` | graphiti_core/graphiti.py (the saga: str | SagaNode | None parameter) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/SearchOptions.java` | graphiti_core/graphiti.py (the parameters of search) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/SearchRerankerException.java` | `graphiti_core/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/crossencoder/CrossEncoderClient.java` | `graphiti_core/cross_encoder/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/crossencoder/OpenAIRerankerClient.java` | `graphiti_core/cross_encoder/openai_reranker_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/crossencoder/RankedPassage.java` | `graphiti_core/cross_encoder/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/CommunityEdgeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/CommunityNodeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/EntityEdgeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/EntityNodeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/EpisodeNodeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/EpisodicEdgeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/GraphDriver.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/GraphMaintenanceOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/HasEpisodeEdgeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/Neighbor.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/NextEpisodeEdgeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/NodeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/RecordOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/SagaNodeOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/driver/SearchOperations.java` | `graphiti_core/driver/driver.py`, `graphiti_core/driver/operations/*.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/embedder/AzureOpenAIEmbedderClient.java` | `graphiti_core/embedder/azure_openai.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/embedder/EmbedderClient.java` | `graphiti_core/embedder/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/embedder/EmbedderConfig.java` | `graphiti_core/embedder/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/embedder/OpenAIEmbedder.java` | `graphiti_core/embedder/openai.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/embedder/OpenAIEmbedderConfig.java` | `graphiti_core/embedder/openai.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/AzureOpenAILLMClient.java` | `graphiti_core/llm_client/azure_openai_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/BaseOpenAIClient.java` | `graphiti_core/llm_client/openai_base_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/EmptyResponseException.java` | `graphiti_core/llm_client/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/GenerateOptions.java` | the optional parameters of LLMClient.generate_response in graphiti_core/llm_client/client.py |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/LLMCache.java` | `graphiti_core/llm_client/cache.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/LLMClient.java` | `graphiti_core/llm_client/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/LLMClientResponse.java` | `graphiti_core/llm_client/client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/LLMConfig.java` | `graphiti_core/llm_client/config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/LLMUtils.java` | `graphiti_core/llm_client/utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/ModelSize.java` | `graphiti_core/llm_client/config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/OpenAIClient.java` | `graphiti_core/llm_client/openai_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/OpenAIGenericClient.java` | `graphiti_core/llm_client/openai_generic_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/PromptTokenUsage.java` | `graphiti_core/llm_client/token_tracker.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/RateLimitException.java` | `graphiti_core/llm_client/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/RefusalException.java` | `graphiti_core/llm_client/errors.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/StructuredOutputMode.java` | `graphiti_core/llm_client/openai_generic_client.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/TokenUsage.java` | `graphiti_core/llm_client/token_tracker.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/TokenUsageSortBy.java` | `graphiti_core/llm_client/token_tracker.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/llm/TokenUsageTracker.java` | `graphiti_core/llm_client/token_tracker.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/AttributeUtils.java` | `graphiti_core/utils/maintenance/attribute_utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/BulkUtils.java` | `graphiti_core/utils/bulk_utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/CombinedExtractionOperations.java` | `graphiti_core/utils/maintenance/combined_extraction.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/CommunityOperations.java` | `graphiti_core/utils/maintenance/community_operations.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/DanglingEndpoints.java` | `graphiti_core/utils/maintenance/dangling_endpoints.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/DedupHelpers.java` | `graphiti_core/utils/maintenance/dedup_helpers.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/EdgeOperations.java` | `graphiti_core/utils/maintenance/edge_operations.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/EntityTypesUtils.java` | `graphiti_core/utils/ontology_utils/entity_types_utils.py`, validate_excluded_entity_types in graphiti_core/helpers.py |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/GraphDataOperations.java` | `graphiti_core/utils/maintenance/graph_data_operations.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/NodeOperations.java` | `graphiti_core/utils/maintenance/node_operations.py`, create_entity_node_embeddings in graphiti_core/nodes.py |
| `graphiti-core/src/main/java/com/tekthar/graphiti/maintenance/TemporalEdgeUtils.java` | `graphiti_core/utils/maintenance/temporal_edge_utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/CommunityEdge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/CommunityNode.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/Edge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/EntityEdge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/EntityNode.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/EpisodeType.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/EpisodicEdge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/EpisodicNode.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/HasEpisodeEdge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/NextEpisodeEdge.java` | `graphiti_core/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/Node.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/models/SagaNode.java` | `graphiti_core/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/namespaces/EdgeNamespace.java` | `graphiti_core/namespaces/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/namespaces/NodeNamespace.java` | `graphiti_core/namespaces/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/namespaces/NodeRecordNamespace.java` | `graphiti_core/namespaces/nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/namespaces/RecordNamespace.java` | `graphiti_core/namespaces/nodes.py`, `graphiti_core/namespaces/edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/BatchEdgeTimestamps.java` | `graphiti_core/prompts/extract_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ChatPrompt.java` | `graphiti_core/prompts/models.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ChatPromptBuilder.java` | `graphiti_core/prompts/models.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/CombinedEntity.java` | `graphiti_core/prompts/extract_nodes_and_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/CombinedExtraction.java` | `graphiti_core/prompts/extract_nodes_and_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/CombinedFact.java` | `graphiti_core/prompts/extract_nodes_and_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/DedupeEdgesPrompts.java` | `graphiti_core/prompts/dedupe_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/DedupeNodesPrompts.java` | `graphiti_core/prompts/dedupe_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EdgeDuplicate.java` | `graphiti_core/prompts/dedupe_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EdgeTimestamps.java` | `graphiti_core/prompts/extract_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EntitySummary.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EvalAddEpisodeResults.java` | `graphiti_core/prompts/eval.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EvalPrompts.java` | `graphiti_core/prompts/eval.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/EvalResponse.java` | `graphiti_core/prompts/eval.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractEdgesPrompts.java` | `graphiti_core/prompts/extract_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractNodesAndEdgesPrompts.java` | `graphiti_core/prompts/extract_nodes_and_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractNodesPrompts.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractedEdge.java` | `graphiti_core/prompts/extract_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractedEdges.java` | `graphiti_core/prompts/extract_edges.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractedEntities.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/ExtractedEntity.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/Message.java` | `graphiti_core/prompts/models.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/NodeDuplicate.java` | `graphiti_core/prompts/dedupe_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/NodeResolutions.java` | `graphiti_core/prompts/dedupe_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/PromptGroupNames.java` | `graphiti_core/prompts/names.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/PromptHelpers.java` | `graphiti_core/prompts/prompt_helpers.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/PromptLibrary.java` | `graphiti_core/prompts/lib.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/PromptNames.java` | `graphiti_core/prompts/names.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/PromptSpec.java` | `graphiti_core/prompts/models.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/QAResponse.java` | `graphiti_core/prompts/eval.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/QueryExpansion.java` | `graphiti_core/prompts/eval.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SagaSummary.java` | `graphiti_core/prompts/summarize_sagas.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/Snippets.java` | `graphiti_core/prompts/snippets.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SummarizeNodesPrompts.java` | `graphiti_core/prompts/summarize_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SummarizeSagasPrompts.java` | `graphiti_core/prompts/summarize_sagas.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SummarizedEntities.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SummarizedEntity.java` | `graphiti_core/prompts/extract_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/Summary.java` | `graphiti_core/prompts/summarize_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/prompts/SummaryDescription.java` | `graphiti_core/prompts/summarize_nodes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/CommunityReranker.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/CommunitySearchConfig.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/CommunitySearchMethod.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/ComparisonOperator.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/DateFilter.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EdgeReranker.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EdgeSearchConfig.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EdgeSearchMethod.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EpisodeReranker.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EpisodeSearchConfig.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/EpisodeSearchMethod.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/NodeReranker.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/NodeSearchConfig.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/NodeSearchMethod.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/PropertyFilter.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchConfig.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchConfigRecipes.java` | `graphiti_core/search/search_config_recipes.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchDefaults.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchEngine.java` | `graphiti_core/search/search.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchFilters.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchHelpers.java` | `graphiti_core/search/search_helpers.py`, graphiti_core/prompts/prompt_helpers.py (to_prompt_json) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchResults.java` | `graphiti_core/search/search_config.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchTracing.java` | graphiti_core/search/search.py (_trace_phase), `graphiti_core/tracer.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/search/SearchUtils.java` | `graphiti_core/search/search_utils.py`, graphiti_core/helpers.py (normalize_l2) |
| `graphiti-core/src/main/java/com/tekthar/graphiti/utils/Concurrency.java` | graphiti_core/helpers.py semaphore_gather |
| `graphiti-core/src/main/java/com/tekthar/graphiti/utils/ContentChunking.java` | `graphiti_core/utils/content_chunking.py`, the CHUNK_* settings of graphiti_core/helpers.py |
| `graphiti-core/src/main/java/com/tekthar/graphiti/utils/DateTimeUtils.java` | `graphiti_core/utils/datetime_utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/utils/TextUtils.java` | `graphiti_core/utils/text_utils.py` |
| `graphiti-core/src/main/java/com/tekthar/graphiti/utils/Validation.java` | `graphiti_core/helpers.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/AddEpisodeBulkTest.java` | tests/test_graphiti_mock.py (test_add_bulk) |
| `graphiti-core/src/test/java/com/tekthar/graphiti/GraphitiTest.java` | tests/test_graphiti_mock.py (the parts that need no extraction), `tests/test_request_scope_concurrency.py`, tests/test_add_triplet.py (signature-level parts) |
| `graphiti-core/src/test/java/com/tekthar/graphiti/SagaTest.java` | `tests/test_saga_refetch_episode_uuids.py`, `tests/test_saga_summary_budget.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/embedder/OpenAIEmbedderTest.java` | `tests/embedder/test_openai.py`, `tests/embedder/embedder_fixtures.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/LLMCacheTest.java` | `tests/llm_client/test_cache.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/LLMClientTest.java` | `tests/llm_client/test_client.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/LLMErrorsTest.java` | `tests/llm_client/test_errors.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/OpenAIClientTest.java` | `tests/llm_client/test_openai_client.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/OpenAIGenericClientTest.java` | `tests/llm_client/test_openai_generic_client.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/llm/TokenUsageTrackerTest.java` | `tests/llm_client/test_token_tracker.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/AttributeUtilsTest.java` | `tests/utils/maintenance/test_attribute_utils.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/BulkUtilsTest.java` | `tests/utils/maintenance/test_bulk_utils.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/CombinedExtractionTest.java` | `tests/utils/maintenance/test_combined_extraction.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/CommunityOperationsTest.java` | `tests/utils/maintenance/test_remove_communities.py`, the community tests of tests/test_graphiti_mock.py |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/DedupHelpersTest.java` | `tests/utils/maintenance/test_node_operations.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/EdgeOperationsTest.java` | `tests/utils/maintenance/test_edge_operations.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/EntityExtractionTest.java` | `tests/utils/maintenance/test_entity_extraction.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/EntityTypesAndIsolationTest.java` | `tests/test_entity_exclusion_int.py`, tests/utils/maintenance/test_dangling_endpoint_merge.py (in part) |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/NodeOperationsTest.java` | `tests/utils/maintenance/test_node_operations.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/maintenance/TemporalEdgeUtilsTest.java` | `tests/utils/maintenance/test_temporal_edge_utils.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/prompts/PromptLibraryTest.java` | `tests/prompts/test_configurable_prompt_library.py`, `test_prompt_names.py`, `test_prompt_exports.py`, `test_legacy_prompt_compatibility.py`, `test_complete_prompt.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/EdgeCrossEncoderRrfShortlistTest.java` | `tests/utils/search/test_edge_cross_encoder_rrf_shortlist.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/EpisodeMentionsRerankerTest.java` | `tests/utils/search/test_episode_mentions_reranker.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/SearchEngineTest.java` | `graphiti_core/search/search.py`, `search_config.py`, `search_config_recipes.py`, search_helpers.py (behaviour under test) |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/SearchSecurityTest.java` | `tests/utils/search/test_search_security.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/SearchTracingTest.java` | `tests/utils/search/test_search_tracing.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/search/SearchUtilsTest.java` | `tests/utils/search/search_utils_test.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/utils/ContentChunkingTest.java` | `tests/utils/test_content_chunking.py` |
| `graphiti-core/src/test/java/com/tekthar/graphiti/utils/TextUtilsTest.java` | `tests/test_text_utils.py`, `tests/utils/test_concatenate_episodes.py` |
| `graphiti-postgresql/src/main/java/com/tekthar/graphiti/driver/postgresql/FilterSql.java` | `graphiti_core/search/search_filters.py` |
| `graphiti-postgresql/src/main/java/com/tekthar/graphiti/driver/postgresql/PostgresGraphMaintenanceOperations.java` | `graphiti_core/driver/neo4j/operations/graph_ops.py` |
| `graphiti-postgresql/src/main/java/com/tekthar/graphiti/driver/postgresql/PostgresNodeOperations.java` | `graphiti_core/driver/neo4j/operations/episode_node_ops.py`, `entity_node_ops.py`, `community_node_ops.py`, `saga_node_ops.py`, `entity_edge_ops.py` |
| `graphiti-postgresql/src/main/java/com/tekthar/graphiti/driver/postgresql/PostgresSearchOperations.java` | `graphiti_core/driver/neo4j/operations/search_ops.py`, `graphiti_core/search/search_utils.py` |
| `samples/quickstart/src/main/java/com/tekthar/graphiti/samples/Quickstart.java` | `examples/quickstart/quickstart_neo4j.py` |

The parity recordings in `parity/recordings/` and the differential fixtures in
`graphiti-core/src/test/resources/differential/` hold prompts and answers recorded from Graphiti v0.31.2, and the
prompt fixtures in `graphiti-core/src/test/resources/prompts/` hold Graphiti's prompt text.

## Runtime dependencies

| Dependency | Licence | Used by |
| --- | --- | --- |
| [Jackson](https://github.com/FasterXML/jackson) (databind, core, annotations) | Apache-2.0 | `graphiti-core` |
| [SLF4J API](https://www.slf4j.org/) | MIT | `graphiti-core` |

`graphiti-postgresql` needs a PostgreSQL JDBC driver, and `graphiti-activeobjects` needs Atlassian Active Objects and
SAL; the host application supplies them.
