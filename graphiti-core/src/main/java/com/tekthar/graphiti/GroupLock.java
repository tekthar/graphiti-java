// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's GroupLock.cs (a graphiti-net addition; upstream leaves ordering to the caller).

package com.tekthar.graphiti;

/**
 * Serialises writes to one group. {@link Graphiti} holds a group's lock for the whole of {@code addEpisode},
 * {@code addEpisodeBulk}, {@code addTriplet}, {@code removeEpisode}, {@code summarizeSaga}, {@code buildCommunities}
 * and {@code clearData}, so two episodes added to one group at once cannot both create the same entity unseen by each
 * other's deduplication. A graphiti-net addition: upstream leaves ordering to the caller (its MCP server queues
 * episodes per group).
 *
 * <p>The default, {@link InProcessGroupLock#SHARED}, works within one JVM. A host running several nodes against one
 * database plugs in a cluster-wide lock. For example, in a Jira or Confluence Data Center plugin, with Atlassian's
 * {@code ClusterLockService}:
 *
 * <pre>{@code
 * GroupLock clusterLock = (groupId, token) -> {
 *     ClusterLock lock = clusterLockService.getLockForName("graphiti.group." + groupId);
 *     try {
 *         while (!lock.tryLock(1, TimeUnit.SECONDS)) {
 *             token.throwIfCancellationRequested();
 *         }
 *     } catch (InterruptedException e) {
 *         Thread.currentThread().interrupt();
 *         throw new CancellationException("Interrupted while waiting for the group lock.");
 *     }
 *     return lock::unlock;
 * };
 * Graphiti graphiti = Graphiti.builder(driver).llmClient(llm).embedder(embedder).groupLock(clusterLock).build();
 * }</pre>
 *
 * <p>{@code Graphiti} acquires and releases a lock on the same thread (an operation's blocking body runs on one
 * executor thread), so thread-owned locks such as {@link java.util.concurrent.locks.ReentrantLock} and Atlassian's
 * cluster locks work. Locks are not re-entrant from {@code Graphiti}'s point of view: do not start another write to the
 * same group from inside a model call of a running write.
 */
@FunctionalInterface
public interface GroupLock {
    /**
     * Waits until the group is free and takes it.
     *
     * @param groupId the group
     * @param cancellationToken cancels waiting; never {@code null}
     * @return a handle that releases the group when closed
     * @throws java.util.concurrent.CancellationException the token was cancelled while waiting
     */
    Handle acquire(String groupId, CancellationToken cancellationToken);

    /** A held group; {@link #close()} releases it. */
    @FunctionalInterface
    interface Handle extends AutoCloseable {
        /** Releases the group. */
        @Override
        void close();
    }
}
