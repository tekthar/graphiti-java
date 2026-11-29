// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.StringLength;

/** Columns every node table has. Not a table itself. */
public interface AoNode extends AoRecord {
    /** {@code NODE_NAME}: the name ({@code NAME} is a PostgreSQL keyword). */
    @StringLength(StringLength.UNLIMITED)
    String getNodeName();

    void setNodeName(String nodeName);

    /** {@code LABELS}: a JSON array of strings. */
    @StringLength(StringLength.UNLIMITED)
    String getLabels();

    void setLabels(String labels);
}
