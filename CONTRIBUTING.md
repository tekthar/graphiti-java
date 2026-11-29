# Contributing

Thanks for helping. Issues and pull requests are welcome.

Before 1.0 the API may still change. Open an issue before large changes so we can agree on the approach.

## Building and testing

```bash
mvn install
```

The build targets Java 11 bytecode and runs on any JDK from 11 up; CI runs it on JDK 11, 17 and 21. Tests that need a
database skip when it isn't configured. To run them, start PostgreSQL 13+ with pgvector 0.5+ and set:

| Variable | Runs |
| --- | --- |
| `GRAPHITI_TEST_POSTGRES` | The PostgreSQL driver's tests, and the parity and acceptance suites on PostgreSQL. A JDBC URL, for example `jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres&password=postgres`. Each test uses its own schema and drops it. |
| `GRAPHITI_AO_TEST_POSTGRES_URL` (and `_USER`, `_PASSWORD`) | The Active Objects driver's conformance suite on PostgreSQL, in addition to H2. Use an empty database of its own. |

The Active Objects tests run on an embedded H2 database and need nothing.

## Porting rules

graphiti-java ports [graphiti-net](https://github.com/tekthar/graphiti-net), which ports Python Graphiti.
[docs/porting.md](docs/porting.md) maps every .NET construct to its Java form.

1. **Port from the pinned release.** Upstream behaviour is Graphiti v0.31.2, as graphiti-net ports it. Not upstream
   `main`.
2. **Keep Zep's copyright.** A file translated from Graphiti's source, prompts or tests starts with a header like this,
   and is listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md):

   ```java
   // Copyright 2024, Zep Software, Inc.
   // Copyright 2026, graphiti-java contributors
   // Licensed under the Apache License, Version 2.0. See LICENSE.
   //
   // Ported from graphiti_core/<path>.py (Graphiti v0.31.2), by way of graphiti-net.
   ```

3. **Same results as upstream.** Python Graphiti on the same inputs is the definition of correct; the parity replay
   and the differential tests check it. If you change behaviour on purpose, write down what and why in the docs.
4. **Prompts match upstream byte for byte.** The prompt golden tests check every prompt and response schema.
5. **Same results on every JDK.** Use `Unicode15` rather than `Character` or `String.toLowerCase` for anything that
   reaches a prompt, a comparison or a keyword index ([scripts/unicode](scripts/unicode/README.md)).
6. **Java 11 and few dependencies.** The library must embed in hosts such as Jira and Confluence plugins; every new
   runtime dependency needs a good reason.
7. **No secrets in commits.** Keep keys in environment variables.
8. **Sign off your commits** (`git commit -s`). By signing off you certify the
   [Developer Certificate of Origin](https://developercertificate.org/): you wrote the change or have the right to
   submit it under the project's licence.

## Naming

Don't name packages, artifacts or features in a way that suggests an official Zep product. Graphiti is Zep's brand;
this project is an independent rewrite.

## Code of conduct

Be respectful and assume good intent. Harassment or discrimination of any kind isn't tolerated. Report problems to the
maintainers privately.
