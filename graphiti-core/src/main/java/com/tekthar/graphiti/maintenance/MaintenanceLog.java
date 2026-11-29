// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Maintenance/MaintenanceLog.cs (a graphiti-net addition).

package com.tekthar.graphiti.maintenance;

import java.util.Locale;
import org.slf4j.Logger;

/** Log messages of the entity pipeline. Texts follow upstream's log lines. */
final class MaintenanceLog {
    private MaintenanceLog() {
    }

    /** .NET's {@code {x:F0}}. */
    static String ms(double milliseconds) {
        return String.format(Locale.ROOT, "%.0f", milliseconds);
    }

    static void attributeCapSkippedRequired(Logger logger, String promptName, String groupId, String entityUuid,
            String field, String reason, int length, int cap) {
        logger.warn("attribute_length_cap_skipped_required prompt={} group_id={} entity_uuid={} field={} reason={} "
                + "length={} cap={}", promptName, groupId, entityUuid, field, reason, length, cap);
    }

    static void attributeCapExceeded(Logger logger, String promptName, String groupId, String entityUuid,
            String field, String reason, int length, int cap) {
        logger.info("attribute_length_cap_exceeded prompt={} group_id={} entity_uuid={} field={} reason={} "
                + "length={} cap={}", promptName, groupId, entityUuid, field, reason, length, cap);
    }

    static void invalidAttributeMaxLength(Logger logger, String variable, String value, int defaultValue) {
        logger.warn("Ignoring invalid {}={}; expected a positive integer. Using default={}.", variable, value,
                defaultValue);
    }

    static void noEntityTypesAfterExclusions(Logger logger) {
        logger.debug("No entity types available for extraction after exclusions");
    }

    static void extractedEntities(Logger logger, int count, double milliseconds) {
        if (logger.isDebugEnabled()) {
            logger.debug("Extracted {} entities in {} ms", count, ms(milliseconds));
        }
    }

    static void identityLookupFailed(Logger logger, Throwable exception, String nodeUuid, String groupId,
            String identityType) {
        logger.warn("Identity-property node candidate lookup failed; falling back (node_uuid={}, group_id={}, "
                + "identity_type={})", nodeUuid, groupId, identityType, exception);
    }

    static void exactNameLookupFailed(Logger logger, Throwable exception, int count, int groupCount) {
        logger.warn("Exact-name node candidate lookup failed; falling back to semantic search "
                + "(extracted_node_count={}, group_count={})", count, groupCount, exception);
    }

    static void missingResolutions(Logger logger, String ids) {
        logger.warn("LLM did not return resolutions for IDs: {}", ids);
    }

    static void extraResolutions(Logger logger, int max, String extraIds, String allIds) {
        logger.warn("LLM returned invalid IDs outside valid range 0-{}: {} (all returned IDs: {})", max, extraIds,
                allIds);
    }

    static void invalidDedupeId(Logger logger, int id, int max, int count) {
        logger.warn("Skipping invalid LLM dedupe id {} (valid range: 0-{}, received {} resolutions)", id, max, count);
    }

    static void duplicateDedupeId(Logger logger, int id) {
        logger.warn("Duplicate LLM dedupe id {} received; ignoring.", id);
    }

    static void invalidDuplicateCandidateId(Logger logger, int candidateId, String nodeUuid) {
        logger.warn("Invalid duplicate_candidate_id {} for extracted node {}; treating as no duplicate.", candidateId,
                nodeUuid);
    }

    static void crossGroupDuplicate(Logger logger, int candidateId, String nodeUuid) {
        logger.warn("duplicate_candidate_id {} for extracted node {} is in another group; treating as no duplicate.",
                candidateId, nodeUuid);
    }

    static void unknownSummaryEntity(Logger logger, String name) {
        logger.warn("LLM returned summary for unknown entity (first 30 chars): {}", name);
    }
}
