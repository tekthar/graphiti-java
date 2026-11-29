// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the tuple select_saga_summary_episodes returns) (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti;

import java.util.List;

/** What {@link Graphiti#selectSagaSummaryEpisodes} picked. */
public final class SagaEpisodeSelection {
    private final List<SagaEpisodeContent> selected;
    private final int selectedBytes;
    private final boolean dropped;

    public SagaEpisodeSelection(List<SagaEpisodeContent> selected, int selectedBytes, boolean dropped) {
        this.selected = Results.list(selected);
        this.selectedBytes = selectedBytes;
        this.dropped = dropped;
    }

    /** The selected episodes, oldest first by ingestion; the first may be cut. */
    public List<SagaEpisodeContent> getSelected() {
        return selected;
    }

    /** The UTF-8 size of the selected content. */
    public int getSelectedBytes() {
        return selectedBytes;
    }

    /** Whether any episode was left out or cut. */
    public boolean isDropped() {
        return dropped;
    }
}
