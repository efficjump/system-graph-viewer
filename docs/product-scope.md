# Product scope and quality gates

## Release goal

The release makes an existing TypeScript or JavaScript browser client, Spring
MVC, Spring Data JPA, MyBatis, SQL DDL, and MariaDB system understandable
without executing its business code. A user can register a local source
directory, run an analysis, browse database structures, and trace a frontend
request through an API to the tables it reads or writes.

## Included capabilities

- Local project registration with an allowlisted folder explorer and technology detection
- TypeScript and JavaScript fetch-wrapper and API-client request discovery with template-route resolution
- Java AST-based Spring Controller, Service, route, overload, self-call, method-reference, and collaborator-call discovery
- Spring Data JPA entity, repository method, inherited operation, and table-lineage discovery
- MyBatis XML and annotation SQL discovery
- Ordered SQL schema and migration parsing for tables, columns, primary keys, and foreign keys
- MariaDB table, column, primary key, and foreign key metadata
- Frontend-call-to-endpoint-to-table flow graph
- Structural feature profiles with frontend caller, handler, qualified method, service, persistence, operation, resource, relation, and depth summaries
- Natural-language feature grouping and request-flow search with verified candidate references and model-free fallback
- Physical and inferred ER relationships
- Table catalog and table-centered impact analysis
- Search and graph filters
- Server-side bounded subgraph queries and layer-balanced representative views
- Evidence, confidence, coverage, and parse diagnostics
- Automatically analyzed local demonstration project and offline UI fallback
- Analyzer descriptors that leave room for additional stacks
- IDE-style lazy source tree and read-only multi-tab code viewer
- Optional evidence-grounded assistant through a local OpenAI-compatible model
- Schema-grounded natural-language SQL generation with read-only defaults,
  verified table and column references, and no database execution
- Atomic, bounded-memory local persistence for projects, recent snapshots, run summaries, and analyzer contributions
- Content-fingerprint incremental analysis with analyzer-level invalidation
- Idempotent local runtime evidence ingestion and observed graph relations
- Searchable, severity- and analyzer-filtered diagnostic triage
- Explicit `unsupported` and `partial` states with extension-level unsupported-file counts
- Stage timing, analyzer execution/reuse status, and bounded concurrent analysis execution
- Direction-aware (`AUTO`, upstream, downstream, both) and relation-scope-aware graph queries
- Focused ERD projections for exact tables, composite and self-referencing foreign keys,
  canonical table identity, and configurable sensitive-column classification

## Important follow-up capabilities

- Structural snapshot diff
- Dependency-aware file-level invalidation within each analyzer
- Flyway and Liquibase migration fallback
- OpenAPI linking
- MyBatis `${...}` and architecture risk findings
- JSON and GraphML export
- User-confirmed or hidden relationships
- Streaming responses and additional explicitly approved provider adapters
- Persistent, reviewable assistant sessions
- File quick-open, symbol navigation, and snapshot-to-working-tree staleness
  detection
- OpenTelemetry collector adapter and runtime/static divergence findings
- General TypeScript and JavaScript symbol-call graphs, plus Kotlin, jOOQ, PostgreSQL, Oracle, batch, scheduler, and message analyzers

## Acceptance scenarios

The repository includes `samples/order-service` as a deterministic analysis
fixture. A release is acceptable when:

1. Class-level and method-level Spring routes combine into the expected
   endpoints.
2. Searching a controller or service method expands an explorable path through
   endpoint, mapper, statement, SQL, and table nodes instead of showing only a
   single graph hop.
3. Both XML mapper statements and annotation SQL contribute table lineage.
4. `SELECT`, `INSERT`, and `UPDATE` operations are distinguished as reads and
   writes.
5. Declared foreign keys do not appear as if they were SQL-inferred joins, and
   vice versa.
6. Selecting a table reveals upstream endpoints and mappers.
7. Selecting an endpoint reveals downstream read and write tables.
8. Malformed or unresolved input produces diagnostics instead of fabricated
   edges.
9. Evidence points to project-relative files and does not expose credentials.
10. The backend and frontend builds, backend tests, and a browser smoke test
    pass locally.
11. Workspace traversal, external symlinks, sensitive files, and binary input
    are rejected without exposing an absolute path.
12. The assistant sends bounded context only to an allowlisted local endpoint,
    distinguishes model text from server-validated sources, and remains honest
    when no model is configured.
13. Rapid project switching cannot expose a previous project's snapshot, open
    files, or assistant session.
14. Large source files keep both code and line numbers in a bounded viewport
    window, extreme single-line input is visibly capped, and an in-flight
    assistant request can be stopped from the UI.
15. Project registration selects a source directory from the configured
    read-only roots without accepting a free-form absolute path.
16. Source DDL supplies ERD columns and declared keys when no database is
    connected, while SQL clauses and CTE aliases do not become false tables.
17. ERD search matches table and column metadata and preserves directly
    related table context.
18. Same-FQCN components in separate modules and overloaded methods retain
    distinct stable IDs and declaration evidence.
19. Static MyBatis includes are expanded before lineage parsing, the actual SQL
    verb decides read/write intent, and runtime table identifiers do not create
    fabricated table nodes.
20. Large graphs and ERDs use ranked, bounded representative projections;
    omitted scope is reported with total counts rather than silently paginating
    insertion-ordered nodes.
21. Restarting the backend restores projects and the latest retained snapshot
    without persisting database credentials, and unchanged source inputs reuse
    analyzer contributions.
22. Runtime evidence batches are idempotent, reject ambiguous node identities,
    survive later analyses, and distinguish observed edges from static or
    inferred relationships.
23. Diagnostics can be searched and filtered by severity and analyzer, while
    analysis history shows which analyzer results were executed or reused.
24. Multiline Spring annotations and overloaded methods are parsed from the AST,
    thrown exception constructors are not fabricated as methods, and evidence
    points to the actual annotation or declaration line.
25. Request flows have useful structural titles and step explanations without a
    model; when a local model is configured, natural-language intent expansion,
    feature grouping, reranking, and wording can reference only bounded
    candidates that resolve to actual flow IDs in the current snapshot, with
    malformed or unavailable model output falling back to graph-derived groups.
26. Duplicate graph labels are qualified by declaration owner, role, concise
    signature, and module as needed; selecting a node shows every matching
    request-flow count, representative entrypoints, and reachable data targets
    without changing the underlying analyzer identity.
27. Bidirectional root exploration maintains separate upstream and downstream
    traversal state so an intermediate node cannot pull unrelated sibling
    branches into the selected path.
28. Spring Data repository declarations and inherited calls such as `save`,
    `flush`, and derived `findBy...` methods connect to the owning entity table
    with read/write intent.
29. A repository made entirely of unsupported code produces an `unsupported`
    snapshot with zero coverage and per-extension diagnostics instead of a
    misleading completed graph.
30. Switching projects clears node and table URL state before the next snapshot
    is rendered, so a stale ID cannot create an empty or cross-project view.
31. Large Java repositories release each parsed AST after compact extraction,
    analyzer-version changes invalidate stale cache entries, and the bounded
    executor prevents simultaneous analyses from exhausting the JVM.
32. Blank and absent schema names resolve to one table identity, exact ERD
    searches show only direct relationship context, and self-referencing keys
    render without invalid-edge warnings.
33. Restart and repeated-analysis recovery keeps only each project's latest
    graph resident, renders historical run coverage and diagnostics without
    deserializing old graphs, and loads analyzer caches only for the active run.
34. A frontend fetch wrapper or API client call that resolves to a local route
    appears before its matching backend endpoint, while unmatched or ambiguous
    routes do not fabricate a server relationship.
35. Unscoped calls inside Java lambdas and method references resolve to declared
    methods in the same owner so wrapper methods do not truncate the visible
    business path.
36. Reused frontend variable names resolve from the nearest preceding assignment
    in the owning function, and standard module markers remove structurally
    overlapping nested deployment snapshots without project-specific paths.
37. Fatal analyzer errors and application restarts close persisted active runs,
    while model feature groups expose only complete, disjoint sets of verified
    flows and never leak opaque candidate aliases into user-facing text.
38. Query generation uses only bounded schema facts from the latest snapshot,
    rejects unknown table or column refs, DDL, multiple statements, and
    unbounded updates or deletes, and presents generated SQL without executing
    it against the database.

## Known static-analysis limits

Reflection, conditional beans, runtime-generated SQL, MyBatis provider methods,
stored procedures, AOP, and calls crossing process boundaries cannot always be
resolved from source. The TypeScript and JavaScript analyzer currently targets
local browser HTTP requests rather than a complete language call graph; Kotlin
and other languages need a matching installed analyzer. The product preserves
ambiguity as possible or unresolved relationships and reports unsupported files
and corresponding coverage instead of silently claiming a complete graph.
