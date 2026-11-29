# Porting conventions

graphiti-java is ported from [graphiti-net](https://github.com/tekthar/graphiti-net), the team's .NET port of
Graphiti v0.31.2. graphiti-net is the reference: port its behaviour, its graphiti-net additions (call context, model-call
gate, group lock, episode access filter and so on) and its tests. Where graphiti-net cites upstream Python, keep the
citation.

## Language and build

- Java 11 (`maven.compiler.release` 11). No records, no `var` in public signatures, no text blocks, no switch
  expressions, no `instanceof` patterns, no `List.toList()` on streams (use `Collectors.toList()`).
  `String.repeat`, `isBlank`, `strip`, `List.of`, `Map.of`, `java.net.http` are fine.
- Maven, groupId `com.tekthar.graphiti`, root package `com.tekthar.graphiti`.
- Dependencies of `graphiti-core`: Jackson databind, SLF4J API. Nothing else without a good reason: the library must
  embed in hosts such as Jira and Confluence plugins (OSGi), so every dependency is a cost.
- Tests: JUnit 5 (`junit-jupiter`). Name test classes `*Test`.

## Mapping .NET to Java

| graphiti-net | graphiti-java |
| --- | --- |
| `namespace GraphitiNet.X` | `package com.tekthar.graphiti.x` (lowercase: `llm`, `embedder`, `crossencoder`, `driver`, `driver.inmemory`, `search`, `prompts`, `maintenance`, `namespaces`, `utils`, `telemetry`) |
| `FooAsync(...)` returning `Task<T>` inside the library | blocking `foo(...)` returning `T` |
| Public `Graphiti` methods returning `Task<T>` | `CompletableFuture<T> foo(...)` |
| `CancellationToken` | `com.tekthar.graphiti.CancellationToken` (`NONE` when absent). Driver methods take none. |
| `Task.WhenAll` / `SemaphoreGatherAsync` | `Concurrency.semaphoreGather` (carries `GraphitiCallContext` to workers) |
| `AsyncLocal` call context | `GraphitiCallContext` thread-local, `try (Scope s = GraphitiCallContext.begin(...))` |
| `DateTimeOffset` | `java.time.OffsetDateTime` (UTC in storage) |
| `JsonElement` / `System.Text.Json` | Jackson `JsonNode` / `ObjectMapper` |
| `IReadOnlyList<T>` | `List<T>` |
| `IDictionary<string, object?>` | `Map<String, Object>` (`LinkedHashMap` to keep order) |
| `float[]?` embeddings | `float[]` (nullable) |
| `ILogger` | SLF4J `Logger` |
| `ActivitySource` tracing | a small `telemetry` package with a no-op default; no OpenTelemetry dependency |
| `record` with `init` properties | immutable class with a `Builder` and `toBuilder()`, or a plain mutable class where the pipeline mutates it |
| Optional parameters | overloads, or a nullable boxed parameter (`Integer limit`) |
| `NotSupportedException` | `UnsupportedOperationException` |
| `ArgumentException` / `ArgumentNullException` | `IllegalArgumentException` / `NullPointerException` (`Objects.requireNonNull`) |
| `StringComparer.Ordinal` ordering | `String.compareTo` |

Enum constants are `UPPER_SNAKE_CASE`. Getters are `getX()` / `isX()`.

## Text must match byte for byte

Prompt text, response schemas and anything sent to a model must match graphiti-net (and so upstream) byte for byte.
graphiti-net's prompt golden fixtures are copied into `graphiti-core/src/test/resources` and checked by tests. Use
`\n` line endings in string literals; never `System.lineSeparator()` or `%n`.

## File header

```java
// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/<file>.py (Graphiti v0.31.2), by way of graphiti-net.
```

Files with no upstream counterpart say which graphiti-net file they come from, or that they are a graphiti-java
addition.
