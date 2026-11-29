// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's GraphitiCallContext.cs (a graphiti-net addition).

package com.tekthar.graphiti;

import com.tekthar.graphiti.llm.TokenUsageTracker;
import java.util.Map;
import java.util.Objects;

/**
 * Ambient information about the Graphiti operation that is running: which operation, which group, which episode and
 * which prompt. Every model call made on behalf of a {@link Graphiti} method runs inside one, so an LLM, embedder or
 * cross-encoder implementation can read {@link #current()} to route a call (for example, restricted data only to an
 * approved provider) or to charge its cost.
 *
 * <p>The context lives in a thread-local. graphiti-java's own fan-out ({@code Concurrency.semaphoreGather}) carries it
 * to the worker threads, so concurrent operations each see their own. It is immutable: narrower scopes (a prompt
 * name, an episode) are pushed with {@link #begin} and share the parent's {@link #getUsage()} accumulator.
 */
public final class GraphitiCallContext {
    private static final ThreadLocal<GraphitiCallContext> CURRENT = new ThreadLocal<>();

    private final String operation;
    private final String groupId;
    private final String episodeUuid;
    private final Map<String, Object> episodeMetadata;
    private final String promptName;
    private final TokenUsageTracker usage;
    private final ModelCallGate modelCallGate;

    private GraphitiCallContext(Builder b) {
        this.operation = Objects.requireNonNull(b.operation, "operation");
        this.groupId = b.groupId;
        this.episodeUuid = b.episodeUuid;
        this.episodeMetadata = b.episodeMetadata;
        this.promptName = b.promptName;
        this.usage = b.usage == null ? new TokenUsageTracker() : b.usage;
        this.modelCallGate = b.modelCallGate;
    }

    /** Starts a context for an operation, using upstream's method names ({@code add_episode}, {@code search}...). */
    public static Builder builder(String operation) {
        return new Builder().operation(operation);
    }

    /** A builder pre-filled with this context's values, to derive a narrower one. */
    public Builder toBuilder() {
        return new Builder().operation(operation).groupId(groupId).episodeUuid(episodeUuid)
                .episodeMetadata(episodeMetadata).promptName(promptName).usage(usage).modelCallGate(modelCallGate);
    }

    /** The context of the running operation, or {@code null} outside any Graphiti operation. */
    public static GraphitiCallContext current() {
        return CURRENT.get();
    }

    /** The operation, such as {@code add_episode}, {@code search} or {@code summarize_saga}. */
    public String getOperation() {
        return operation;
    }

    /** The group the operation works in, or {@code null} when it spans several groups. */
    public String getGroupId() {
        return groupId;
    }

    /** The episode being processed, if any. */
    public String getEpisodeUuid() {
        return episodeUuid;
    }

    /** The host data on the episode being processed, if any. */
    public Map<String, Object> getEpisodeMetadata() {
        return episodeMetadata;
    }

    /** The prompt the current LLM call runs, such as {@code extract_nodes.extract_message}. */
    public String getPromptName() {
        return promptName;
    }

    /** Token usage of the LLM calls made in this operation so far, per prompt. */
    public TokenUsageTracker getUsage() {
        return usage;
    }

    /** The gate asked before each model call in this operation, if one is configured. */
    public ModelCallGate getModelCallGate() {
        return modelCallGate;
    }

    /**
     * Makes {@code context} current on this thread until the returned scope is closed.
     *
     * @return a scope that restores the previous context when closed
     */
    public static Scope begin(GraphitiCallContext context) {
        Objects.requireNonNull(context, "context");
        GraphitiCallContext previous = CURRENT.get();
        CURRENT.set(context);
        return new Scope(previous);
    }

    /**
     * Makes {@code context} (which may be {@code null}) current on this thread; used to carry a captured context to a
     * worker thread.
     */
    public static Scope restore(GraphitiCallContext context) {
        GraphitiCallContext previous = CURRENT.get();
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
        }
        return new Scope(previous);
    }

    /**
     * Pushes the current context with a different prompt name, if there is a current context and the name differs;
     * otherwise returns a scope that does nothing.
     */
    public static Scope beginPrompt(String promptName) {
        GraphitiCallContext current = CURRENT.get();
        if (current == null || promptName == null || promptName.equals(current.promptName)) {
            return Scope.NOOP;
        }
        return begin(current.toBuilder().promptName(promptName).build());
    }

    /**
     * Asks the current context's gate whether a model call may run, and throws {@link ModelCallRefusedException} if
     * it refuses. Does nothing without a context or a gate.
     */
    public static void ensureAllowed(ModelCallKind kind, String promptName, CancellationToken cancellationToken) {
        GraphitiCallContext current = CURRENT.get();
        if (current == null || current.modelCallGate == null) {
            return;
        }
        ModelCallInfo call = new ModelCallInfo(kind, promptName != null ? promptName : current.promptName,
                current.operation, current.groupId, current.episodeUuid, current.episodeMetadata);
        if (!current.modelCallGate.allow(call, CancellationToken.orNone(cancellationToken))) {
            throw new ModelCallRefusedException(call);
        }
    }

    /** Restores the previous context when closed. Closing twice does nothing. */
    public static final class Scope implements AutoCloseable {
        static final Scope NOOP = new Scope(null, true);

        private final GraphitiCallContext previous;
        private boolean closed;

        private Scope(GraphitiCallContext previous) {
            this(previous, false);
        }

        private Scope(GraphitiCallContext previous, boolean closed) {
            this.previous = previous;
            this.closed = closed;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** Builds a {@link GraphitiCallContext}. */
    public static final class Builder {
        private String operation;
        private String groupId;
        private String episodeUuid;
        private Map<String, Object> episodeMetadata;
        private String promptName;
        private TokenUsageTracker usage;
        private ModelCallGate modelCallGate;

        public Builder operation(String value) {
            this.operation = value;
            return this;
        }

        public Builder groupId(String value) {
            this.groupId = value;
            return this;
        }

        public Builder episodeUuid(String value) {
            this.episodeUuid = value;
            return this;
        }

        public Builder episodeMetadata(Map<String, Object> value) {
            this.episodeMetadata = value;
            return this;
        }

        public Builder promptName(String value) {
            this.promptName = value;
            return this;
        }

        public Builder usage(TokenUsageTracker value) {
            this.usage = value;
            return this;
        }

        public Builder modelCallGate(ModelCallGate value) {
            this.modelCallGate = value;
            return this;
        }

        public GraphitiCallContext build() {
            return new GraphitiCallContext(this);
        }
    }
}
