// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's GroupLock.cs (NoGroupLock).

package com.tekthar.graphiti;

/** A {@link GroupLock} that never waits: writes to one group may run concurrently, as upstream. */
public final class NoGroupLock implements GroupLock {
    /** The instance. */
    public static final NoGroupLock INSTANCE = new NoGroupLock();

    private static final Handle RELEASED = () -> {
    };

    private NoGroupLock() {
    }

    @Override
    public Handle acquire(String groupId, CancellationToken cancellationToken) {
        return RELEASED;
    }
}
