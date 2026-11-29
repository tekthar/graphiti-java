// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition).

package com.tekthar.graphiti;

/**
 * A {@link ModelCallGate} refused a model call. When it happens in {@code Graphiti.addEpisode}, the episode is already
 * saved, unprocessed, and {@link #getEpisodeUuid()} names it: pass it as {@code uuid} to {@code addEpisode} later to
 * process it.
 */
public final class ModelCallRefusedException extends GraphitiException {
    private final ModelCallInfo call;

    public ModelCallRefusedException(ModelCallInfo call) {
        super(describe(call));
        this.call = call;
    }

    /** The refused call. */
    public ModelCallInfo getCall() {
        return call;
    }

    /** The episode being processed when the call was refused, if any. */
    public String getEpisodeUuid() {
        return call.getEpisodeUuid();
    }

    private static String describe(ModelCallInfo call) {
        String prompt = call.getPromptName() == null ? "" : " (" + call.getPromptName() + ")";
        return "The model call gate refused a " + call.getKind().displayName() + " call" + prompt + " in "
                + call.getOperation() + ".";
    }
}
