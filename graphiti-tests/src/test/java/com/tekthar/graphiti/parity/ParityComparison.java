// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/ParityComparison.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import com.tekthar.graphiti.parity.ParityRun.ParityEntity;
import com.tekthar.graphiti.parity.ParityRun.ParityFact;
import com.tekthar.graphiti.parity.ParityRun.ParityResult;
import com.tekthar.graphiti.parity.ParityRun.ParitySearch;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** How closely the port's result matches upstream's. */
final class ParityComparison {
    final int upstreamFacts;
    final int portFacts;
    final int matchedFacts;
    final List<String> differences;

    private ParityComparison(int upstreamFacts, int portFacts, int matchedFacts, List<String> differences) {
        this.upstreamFacts = upstreamFacts;
        this.portFacts = portFacts;
        this.matchedFacts = matchedFacts;
        this.differences = differences;
    }

    /** Compares entity names, facts (endpoints, name, text, validity window, expiry) and search results. */
    static ParityComparison compare(ParityResult upstream, ParityResult port) {
        List<String> differences = new ArrayList<>();
        Set<String> upstreamNames = new LinkedHashSet<>();
        for (ParityEntity e : upstream.entities) {
            upstreamNames.add(e.name);
        }
        Set<String> portNames = new LinkedHashSet<>();
        for (ParityEntity e : port.entities) {
            portNames.add(e.name);
        }
        for (String n : upstreamNames) {
            if (!portNames.contains(n)) {
                differences.add("entity only upstream: " + n);
            }
        }
        for (String n : portNames) {
            if (!upstreamNames.contains(n)) {
                differences.add("entity only in port: " + n);
            }
        }
        for (ParityEntity u : upstream.entities) {
            ParityEntity p = null;
            for (ParityEntity e : port.entities) {
                if (e.name.equals(u.name)) {
                    p = e;
                    break;
                }
            }
            if (p != null && !p.labels.equals(u.labels)) {
                differences.add("labels differ for " + u.name + ": upstream [" + String.join(",", u.labels)
                        + "], port [" + String.join(",", p.labels) + "]");
            }
            if (p != null && !p.summary.equals(u.summary)) {
                differences.add("summary differs for " + u.name + ":\n    upstream: " + u.summary + "\n    port:     "
                        + p.summary);
            }
        }

        List<ParityFact> remaining = new ArrayList<>(port.facts);
        int matched = 0;
        for (ParityFact f : upstream.facts) {
            if (remaining.remove(f)) {
                matched++;
            } else {
                differences.add("fact only upstream: " + describe(f));
            }
        }
        for (ParityFact f : remaining) {
            differences.add("fact only in port: " + describe(f));
        }

        int n = Math.min(upstream.searches.size(), port.searches.size());
        for (int i = 0; i < n; i++) {
            ParitySearch u = upstream.searches.get(i);
            ParitySearch p = port.searches.get(i);
            if (!u.facts.equals(p.facts)) {
                differences.add("search '" + u.query + "' facts:\n    upstream: " + String.join(" | ", u.facts)
                        + "\n    port:     " + String.join(" | ", p.facts));
            }
            if (!u.combinedNodes.equals(p.combinedNodes)) {
                differences.add("search '" + u.query + "' nodes:\n    upstream: "
                        + String.join(" | ", u.combinedNodes) + "\n    port:     "
                        + String.join(" | ", p.combinedNodes));
            }
        }

        return new ParityComparison(upstream.facts.size(), port.facts.size(), matched, differences);
    }

    private static String describe(ParityFact f) {
        return f.source + " -[" + f.name + "]-> " + f.target + ": \"" + f.fact + "\" valid " + date(f.validAt)
                + " invalid " + date(f.invalidAt) + " expired " + f.expired;
    }

    private static String date(Instant value) {
        return value == null ? "" : value.toString();
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("facts: upstream ").append(upstreamFacts).append(", port ").append(portFacts).append(", matched ")
                .append(matchedFacts).append('\n');
        for (String d : differences) {
            sb.append("- ").append(d).append('\n');
        }
        return sb.toString();
    }
}
