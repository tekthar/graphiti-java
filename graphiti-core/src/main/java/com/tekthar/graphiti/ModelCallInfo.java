// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition).

package com.tekthar.graphiti;

import java.util.Map;

/** A model call about to be made, as shown to a {@link ModelCallGate}. */
public final class ModelCallInfo {
    private final ModelCallKind kind;
    private final String promptName;
    private final String operation;
    private final String groupId;
    private final String episodeUuid;
    private final Map<String, Object> episodeMetadata;

    public ModelCallInfo(ModelCallKind kind, String promptName, String operation, String groupId, String episodeUuid,
            Map<String, Object> episodeMetadata) {
        this.kind = kind;
        this.promptName = promptName;
        this.operation = operation;
        this.groupId = groupId;
        this.episodeUuid = episodeUuid;
        this.episodeMetadata = episodeMetadata;
    }

    /** LLM, embedding or rerank. */
    public ModelCallKind getKind() {
        return kind;
    }

    /** The prompt, for LLM calls. */
    public String getPromptName() {
        return promptName;
    }

    /** The Graphiti operation, such as {@code add_episode}. */
    public String getOperation() {
        return operation;
    }

    /** The group the operation works in. */
    public String getGroupId() {
        return groupId;
    }

    /** The episode being processed, if any. */
    public String getEpisodeUuid() {
        return episodeUuid;
    }

    /** The episode's host data, if any. */
    public Map<String, Object> getEpisodeMetadata() {
        return episodeMetadata;
    }

    @Override
    public String toString() {
        return "ModelCallInfo{kind=" + kind + ", promptName=" + promptName + ", operation=" + operation
                + ", groupId=" + groupId + ", episodeUuid=" + episodeUuid + "}";
    }
}
