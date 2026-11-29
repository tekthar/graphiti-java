// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/eval.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code eval.eval_add_episode_results}. */
public final class EvalAddEpisodeResults {
    @JsonProperty(value = "candidate_is_worse", required = true)
    @JsonPropertyDescription("boolean if the baseline extraction is higher quality than the candidate extraction.")
    private boolean candidateIsWorse;

    @JsonProperty(value = "reasoning", required = true)
    @JsonPropertyDescription("why you determined the response was correct or incorrect")
    private String reasoning;

    private EvalAddEpisodeResults() {
    }

    public EvalAddEpisodeResults(boolean candidateIsWorse, String reasoning) {
        this.candidateIsWorse = candidateIsWorse;
        this.reasoning = Objects.requireNonNull(reasoning, "reasoning");
    }

    /** Whether the baseline is better than the candidate. */
    public boolean isCandidateWorse() {
        return candidateIsWorse;
    }

    /** Why. */
    public String getReasoning() {
        return reasoning;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EvalAddEpisodeResults)) {
            return false;
        }
        EvalAddEpisodeResults other = (EvalAddEpisodeResults) o;
        return candidateIsWorse == other.candidateIsWorse
                && Objects.equals(reasoning, other.reasoning);
    }

    @Override
    public int hashCode() {
        return Objects.hash(candidateIsWorse, reasoning);
    }

    @Override
    public String toString() {
        return "EvalAddEpisodeResults{candidateIsWorse=" + candidateIsWorse + ", reasoning=" + reasoning + "}";
    }
}
