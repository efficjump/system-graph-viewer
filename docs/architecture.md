# System Graph Viewer architecture

## Product principle

System Graph Viewer is an evidence-first system map. Parsers and database
metadata providers establish facts; language models may later explain those
facts, but they must not invent nodes or relationships.

Every inferred relationship carries:

- its derivation (`DECLARED`, `STATIC_RESOLVED`, `STATIC_POSSIBLE`,
  `INFERRED`, `RUNTIME`, or `USER_CONFIRMED`);
- a confidence score;
- one or more evidence references.

Each snapshot separately records the analyzer ID, version, status, and coverage
for the run that produced those relationships. Attaching that provenance
directly to every normalized fact is a persistence-phase follow-up.

The UI must keep physical foreign keys separate from relationships inferred
from SQL joins. A partial result is useful and must remain explorable, but its
coverage and diagnostics must be visible.

## Components

```mermaid
flowchart LR
    UI["React explorer"] --> API["Spring Boot API"]
    UI --> WORKSPACE["Read-only workspace API"]
    API --> ORCH["Analysis orchestrator"]
    ORCH --> QUEUE["Bounded analysis executor"]
    ORCH --> DISC["Source discovery"]
    ORCH --> WEB["Web client request analyzer"]
    ORCH --> SPRING["Spring Java AST analyzer"]
    ORCH --> JPA["Spring Data JPA analyzer"]
    ORCH --> MYBATIS["MyBatis analyzer"]
    ORCH --> DDL["SQL schema analyzer"]
    ORCH --> JDBC["MariaDB metadata provider"]
    ORCH --> MANIFEST["Content manifest + analyzer cache"]
    API --> DIFF["Retained snapshot diff"]
    API --> OPS["Local health + freshness + settings"]
    API --> EXPORT["Local report exporters"]
    API --> INTEL["Bounded review projections"]
    API --> RUNTIME["Local runtime evidence ingest"]
    WEB --> FACTS["Normalized facts"]
    SPRING --> FACTS["Normalized facts"]
    JPA --> FACTS
    MYBATIS --> FACTS
    DDL --> FACTS
    JDBC --> FACTS
    FACTS --> GRAPH["Evidence graph"]
    GRAPH --> FINDINGS["Registry-driven finding rules"]
    FINDINGS --> REVIEW["Persisted review overlay"]
    GRAPH --> STATE["Atomic local snapshot store"]
    GRAPH --> INTEL
    RUNTIME --> GRAPH
    GRAPH --> API
    WORKSPACE --> POLICY["Canonical path policy"]
    POLICY --> SOURCE["Local source tree"]
    UI --> ASSIST["Assistant API"]
    ASSIST --> CONTEXT["Bounded file + graph context"]
    CONTEXT --> LOCALMODEL["Allowlisted local model"]
```

The first release keeps analysis state local and does not send source code,
metadata, or graph content to an external service.

## Analysis pipeline

1. Canonicalize the selected source root, honor its Git ignore rules, and apply
   safe exclusions. Nested release copies are detected from overlapping module
   topology or exact path-suffix duplicates instead of repository-specific
   directory names.
2. Detect technologies from build files, imports, resources, and
   configuration.
3. Discover supported artifacts while separately counting every configured code
   extension that no detected analyzer can interpret.
4. Parse TypeScript and JavaScript browser request sites, resolve bounded local
   string constants and template paths at the call position within the owning
   function scope, and emit only calls that reduce to a local `/api/...` route.
   Fetch-style wrappers and API-client methods retain their enclosing frontend
   function and source evidence. Reused local names in neighboring functions do
   not share their last assignment.
5. Parse Java one file at a time with JavaParser, extract compact Spring
   declarations, routes, overload signatures, constructor dependencies, calls,
   unscoped self-calls inside lambdas, method references, and exact source
   positions, then release the AST before reading the next file.
6. Extract JPA entities, columns, repository declarations and inherited or
   derived operations, and connect them to entity tables with read/write intent.
7. Link MyBatis mapper interfaces to XML namespaces and statement identifiers.
8. Parse SQL operations, referenced tables, joins, and read/write intent.
9. Parse ordered SQL schema and migration files for table, column, key, and
   constraint declarations without executing them.
10. Optionally inspect MariaDB metadata through a read-only JDBC connection.
11. Canonicalize blank and absent schemas to the same table identity, group
    composite constraints by name, and merge complementary source, ORM, and
    metadata facts instead of discarding
   columns or relationships from either analyzer.
12. Resolve cross-analyzer facts into stable nodes and evidence-backed edges.
    Component IDs include module and source-set scope, while method IDs also
    include normalized parameter types. MyBatis binding nodes are reconciled
    only after declarations have been materialized. Browser requests are joined
    to backend endpoints by HTTP method and parameter-normalized route, producing
    a `CALLS_API` edge only when both sides exist in the analyzed graph.
13. Apply persisted runtime observations to matching static relations or add
    runtime-only observed edges.
14. Run every registered finding rule over the normalized graph and diagnostics.
    Rules use configurable limits and return stable finding IDs, affected nodes,
    recommendations, and source evidence; no rule may invent a graph fact.
15. Calculate ratio and count metrics separately, derive `completed`, `partial`,
    or `unsupported`, record stage timings, atomically persist the immutable
    snapshot, then publish its read-only query view with the persisted finding
    review overlay.

An analyzer failure should produce a partial snapshot when other analyzers
created useful facts.

Before analyzer detection, the orchestrator hashes every eligible source file
selected through the target repository's Git ignore rules. Each analyzer
declares the files that can affect its output. The analyzer ID, version, and
selected file hashes form its cache key. An unchanged key reuses the complete
analyzer contribution while cross-analyzer reconciliation, flow construction,
coverage, and diagnostics still run for every snapshot. Failed analyzer runs
are never cached. Analyzer versions are part of the key, so parser or evidence
semantics must bump the descriptor version before a previous contribution can
be reused.

The orchestrator runs behind a bounded executor. The default permits one active
analysis so multiple large repositories cannot simultaneously retain parser and
reconciliation working sets. This queue changes scheduling only; every project
still has an independent immutable snapshot and analyzer cache.

If the process stops while a persisted run is `queued` or `running`, startup
closes that run as an interrupted failure and restores the project to a
terminal state. A parser `Error` is handled through the same failure path as an
ordinary exception, so a run cannot remain active after its worker disappears.

The browser stores only the current project's active run ID. It can therefore
reattach to the server-owned run after reload and keep polling through temporary
transport failures without fabricating a successful local mutation. Cancellation
is cooperative: the executor task receives a cancellation request, the run ends
as `cancelled`, and the latest completed snapshot remains available. A terminal
run can be retried as a new run with its own identity.

## Structural change and finding review

`GET /api/projects/{projectId}/changes` compares two retained immutable
snapshots, defaulting to the latest and its predecessor. The service first
validates that both snapshot IDs belong to the requested project, then
canonicalizes top-level node, edge, table, and flow facts by stable identity.
Added, removed, and modified facts expose changed fields and bounded before and
after payloads. Evidence from both versions and a bounded graph neighborhood
keep each change traceable without returning both complete graphs to the UI.

Findings are produced by a registry of independent rules after graph
reconciliation. Diagnostic promotion, strongly connected dependency cycles,
configurable fan-out, SQL joins without a declared foreign key, and runtime-only
relations all use the same contract. Rule thresholds and output budgets are
configuration, not repository names or fixed business vocabulary.

Review state is stored separately from immutable analysis snapshots. A stable
finding ID is the join key, so acknowledge, resolve, suppress, and reopen
decisions can be projected onto a later snapshot without rewriting analyzer
output. Notes, update times, and optional future expiry remain local. An expired
decision has an effective `open` status while retaining its stored review for
context. When a rule no longer emits the finding, its historical review record
is retained but does not create a finding on its own. The mutation boundary is
`PATCH /api/projects/{projectId}/findings/{findingId}`.

Inferred graph edges and inferred table relations use a parallel review overlay,
addressed by stable relation identity.
`GET /api/projects/{projectId}/relation-reviews` returns only current inferred
candidates, while
`PATCH /api/projects/{projectId}/relation-reviews/{relationId}` stores
`confirmed`, `hidden`, `on_hold`, or `default`, together with a note and optional
future expiry. A hidden effective decision is removed from graph, ERD,
flow-detail relation context, and effective edge diff read models; retained flow
facts and snapshots stay immutable. Confirmation and hold are review metadata
rather than a claim that runtime execution was observed. Expired decisions
revert to the analyzer default at projection time.

## Local operations and export

The operations surface composes independent read models instead of treating a
single health probe as proof that the whole tool is usable. API reachability,
the configured project database, the allowlisted local assistant, and the
bounded analysis queue each report their own state. Source freshness builds a
current content manifest and compares it with the analyzer cache manifest; it
does not mutate or silently replace the selected snapshot.

Project name and analyzer selection reuse the normal project registration. A
database replacement is accepted only after the same bounded connection path
establishes a read-only JDBC session. The JDBC driver and URL prefixes are
configuration-driven, credentials and raw URLs are never returned by settings
or health responses, and connection input remains out of the persisted state
index.

The non-cacheable operations API is split by responsibility:

- `GET /api/system/health?projectId={projectId}` for API, database, assistant,
  and analysis status;
- `GET|PATCH /api/projects/{projectId}/settings` for project metadata, analyzer
  selection, and a tested database replacement;
- `POST /api/projects/{projectId}/database/test` for the currently registered
  connection and `POST /api/connections/test` for new connection input;
- `GET /api/projects/{projectId}/freshness` for a read-only manifest comparison;
- `GET /api/analysis-queue`, `POST /api/analysis-runs/{runId}/cancel`, and
  `POST /api/analysis-runs/{runId}/retry` for bounded execution control.

The export endpoint is a local presentation layer over the latest immutable
snapshot. Markdown summarizes request flows, catalog facts, and findings; JSON
preserves the complete snapshot contract; GraphML transports nodes, edges,
derivation, confidence, and compact evidence locations. Filenames are
sanitized, XML content is escaped, payloads respect the local state-size budget,
and responses use attachment plus `Cache-Control: no-store`. Export does not
invoke the assistant or any external service.

The browser downloads these artifacts from
`GET /api/projects/{projectId}/exports?format=markdown|json|graphml`; the server
does not publish or retain a separate exported copy.

## Review intelligence projections

The review hub reads bounded projections over latest local snapshots. These
services do not add facts to a snapshot and do not ask a model to fill gaps:

- `GET /api/projects/{projectId}/runtime-divergence` classifies eligible
  relations as `observed_static`, `runtime_only`, or `static_only` from graph
  derivation and merged runtime metadata. Its response contains total and
  returned counts, truncation, and a coverage note. No ingested observation means
  no basis for treating a static-only relation as unused or broken.
- `GET /api/system/landscape` compares current project snapshots by normalized
  HTTP method and parameterized path, and by discovered message contract. An
  HTTP source is exact only when it has one viable cross-project target; multiple
  targets remain candidates. Registered projects without a snapshot stay in the
  project list with null snapshot metadata and zero graph counts. Exact and
  candidate connections describe contract compatibility only;
  deployment address, environment, version selection, traffic, and success are
  outside the projection.
- `GET /api/projects/{projectId}/field-lineage` traverses the evidence graph from
  catalog columns toward data operations, flows, and endpoints within depth and
  node budgets. A result marked `column-evidence` requires a non-containment edge
  touching a column node or `READS`/`WRITES` evidence that names the column;
  catalog-only containment and DDL declaration are not usage lineage.
  `table-fallback` inherits table reachability and must remain visibly advisory.
  Sensitive classification reuses the configurable catalog classifier.
- `POST /api/projects/{projectId}/review-routing` accepts a bounded list of graph
  node IDs, resolves project-relative evidence paths, checks common `CODEOWNERS`
  locations in `.github`, repository root, then `docs` precedence, uses the first
  readable file, applies its last matching supported glob rule, and ranks bounded
  local test files from path and symbol affinity. Only validated existing
  workspace evidence paths are matched. Unknown nodes and unmatched evidence are
  returned rather than silently discarded. The result recommends reviewers and
  tests; it neither assigns people nor runs tests.

Projection limits are configuration, including returned runtime relations,
landscape connections, lineage columns, traversal depth, selected review nodes,
scanned test files, file bytes, candidates, and evidence per result. This keeps
the API useful on large local repositories without claiming complete coverage.

Saved investigations are a browser-only continuity aid. The `v1` local-storage
record contains an opaque ID, title, project ID and name, selected node IDs,
notes, same-origin return URL, and save time. A cross-project load uses a
session-storage handoff while the workspace changes project, then clears the
temporary URL state after restoring the selection. Deletion offers an in-page
undo. The record is not persisted by the Spring API or synchronized across
browsers. Snapshot downloads use the separate export endpoint and do not include
the saved investigation record or mutable finding and relation review overlays.

Runtime divergence, landscape, and lineage load independently in the browser.
A failed projection does not discard successful sections; only its own panel
shows the failure. File-backed evidence opens the read-only workspace, while
virtual runtime or JDBC provenance remains visible without fabricating a source
file link.

## IDE workspace

The workspace API is intentionally read-only and independent from analyzer
extension support. Directory entries are loaded one level at a time, while a
file content request returns a bounded UTF-8 prefix with language and
truncation metadata.

Both directory and file requests pass through the same path policy:

1. accept only a project-relative path;
2. normalize it against the project's canonical root;
3. reject absolute paths, traversal, symbolic links, excluded segments, and
   sensitive filenames;
4. resolve the real path immediately before reading and verify that it still
   starts with the canonical root;
5. reject binary or invalid UTF-8 content.

The browser never uploads a directory. In Docker, the host source is mounted
read-only. Project creation first queries the configured analysis roots and
browses visible directories by opaque root identifier and relative path. The
backend applies the same canonical path policy before returning a directory or
accepting the selected folder, so the user never has to type a container path.

The editor keeps both line numbers and source text in a viewport-sized window
with overscan instead of placing the full bounded response in the DOM. An
individual rendered line is capped with a visible truncation notice so a
minified or malformed multi-megabyte line cannot create an unbounded layout.

## Flow semantics and natural-language discovery

Persisted flows remain evidence-backed graph paths. A separate `FlowProfileFactory`
projects each path into a read model containing its route, handler, module,
frontend callers, qualified methods, services, persistence components,
operations, data resources, edge relations, and graph depth. This projection is
deterministic and always available, so the request-flow UI does not depend on a
model to explain what a step represents.

Natural-language search is a bounded two-stage enhancement:

1. a local model may map the query to terms copied from a vocabulary extracted
   from the current snapshot;
2. the server ranks all profiles structurally and sends only the top bounded
   candidates for optional model grouping, reranking, and human-readable wording.

The grouping response is a separate presentation contract: one user-facing
feature can own multiple verified flow IDs and exposes the qualified frontend
functions and backend methods found on those paths. This keeps identical labels
such as `updateUser` distinguishable by owner and by the feature context that
reaches them. If the model omits or returns invalid groups, the server derives a
deterministic fallback from the first meaningful API route segment; no
project-specific feature dictionary is stored in code.

Every model result uses an opaque candidate alias. The server rejects unknown
aliases, duplicate or cross-feature flow assignments, feature groups that
cannot fit completely inside the bounded result set, malformed JSON, oversized
text, and output that does not satisfy the requested language. Machine aliases
embedded in natural-language fields are replaced with their verified flow
titles before presentation. A failed stage falls back to the structural score
or structural explanation. Model text never creates nodes, edges, flows,
resources, or execution claims. Search and explanation caches are bounded and
keyed by snapshot ID, so a new analysis cannot reuse stale semantic results.

The API surface is local and non-cacheable:

- `POST /api/projects/{projectId}/flows/search`
- `POST /api/projects/{projectId}/flows/explanation`
- `POST /api/projects/{projectId}/queries/generate`

These endpoints share the assistant request-size filter, local endpoint
allowlist, direct no-proxy transport, response budgets, and concurrency slots.

## Local assistant

The assistant is an explanation layer over existing source and graph facts. It
does not add or mutate graph nodes and it has no file, shell, database, or
deployment tools.

For each question the backend builds a bounded context from:

- the current file or explicitly selected text;
- graph nodes and evidence ranked against the question;
- a limited recent conversation history.

Credential-like values are redacted from model context. The provider URL is
server configuration rather than browser input and must use an allowlisted
local host (`localhost`, loopback, or Docker's local host bridge). The default
state is unconfigured. When no model is connected, the API returns an honest
configuration notice and any server-ranked evidence instead of fabricating an
answer.

The model client explicitly bypasses the JVM proxy selector, refuses redirects,
and enforces request, response, context, history, and concurrency budgets.
Every configured or unconfigured question acquires its concurrency slot before
file and graph context construction, so the budget covers preprocessing as well
as the provider call. The Docker reverse proxy waits slightly longer than the
backend's 120-second provider budget rather than falling back to Nginx's
60-second default.
Selected text must occur in the verified current file. Model text is
transported as explanation; `[source N]` references are checked against the
exact supplied context before an answer is marked grounded, and separately
returned source records remain the trusted, clickable grounding surface in the
UI.

### Schema-grounded query generation

Query generation is a review surface over the latest analysis snapshot, not a
database client. The backend ranks schema context from explicit table
selection, request terms, relationship neighbors, keys, and configurable table
and column budgets. It sends physical identifiers and structural metadata to
the same allowlisted local model transport; database rows, credentials, and
source files are not part of the prompt.

The model must return structured JSON containing SQL, statement type,
parameters, opaque table refs, column refs, assumptions, and dialect. The
backend resolves those refs against the exact supplied catalog, verifies
schema-qualified table tokens and alias-qualified columns in the SQL body, and
returns only actual snapshot identities to the browser. Unknown identifiers,
malformed output, more than one statement, DDL and control statements, and an
unbounded `UPDATE` or `DELETE` fail closed without exposing the raw model
output. Read-only mode additionally rejects every non-`SELECT` result.

Generated SQL is never submitted to a database. The UI presents it with
parameters, verified schema references, model assumptions, sensitive-column
warnings, and an explicit execution-review notice.

## Extension model

The application is organized around analyzer descriptors rather than a closed
technology enum. A descriptor announces:

- a stable string identifier and version;
- its category and capabilities;
- detection confidence and reasons;
- configuration requirements;
- supported node and edge namespaces.

Future integrations such as TypeScript, jOOQ, PostgreSQL, Oracle, Kotlin, messaging,
schedulers, and runtime traces should implement the same analyzer contracts.
Unknown namespaced graph kinds remain visible through a generic renderer, so a
new backend plugin does not require an immediate frontend release.

The runtime evidence provider accepts idempotent local batches. A relation may
address nodes by stable ID or by a unique qualified name; ambiguous names are
rejected. Raw credentials and application payloads are outside this contract.
Observed counts and time ranges augment a matching static edge, while a
runtime-only relationship uses the `runtime-trace` derivation. Persisted
observations are reapplied after later source analyses.

## Core graph

Typical nodes:

- HTTP endpoint
- Java type and method
- Spring component
- Spring Data repository and entity table
- MyBatis mapper and statement
- SQL operation
- database schema, table, and column
- derived feature group

Typical edges:

- `EXPOSES`
- `CALLS`
- `INJECTS`
- `MAPS_TO`
- `EXECUTES`
- `READS`
- `WRITES`
- `JOINS`
- `REFERENCES`
- `CONTAINS`

Node and edge kinds are transported as strings. Stable keys are derived from a
project-relative module, source set, and canonical qualified identity. Method
keys include a normalized signature, preventing overloads and same-package
classes in different modules from collapsing into one node.

MyBatis XML is expanded as a fragment tree before SQL lineage is parsed.
Static `include` references and include properties are resolved recursively;
cycles, missing fragments, and runtime identifiers remain explicit
diagnostics. Read/write intent follows the actual SQL verb rather than the XML
element name.

## Security boundaries

- Bind the product to `127.0.0.1` by default.
- Only inspect canonical paths within explicitly allowed roots.
- Reject symlink escapes and exclude secrets, VCS data, build outputs, and
  dependencies by default.
- Never return connection passwords through the API or write them to logs.
- Database analysis reads metadata only; it never executes application DML,
  DDL, `EXPLAIN`, or arbitrary user queries.
- The source schema analyzer parses DDL text and never submits it to a
  database.
- External telemetry and model calls are off by default.
- Runtime evidence is accepted only through the loopback API, is batch-ID
  idempotent, and stores aggregate relation facts rather than request payloads.
- Review intelligence reads local snapshots and source-policy-approved files;
  browser investigations stay in same-browser storage and exports are generated
  by the local API without an external transport.
- Evidence uses project-relative paths and sanitized snippets.
- Workspace content responses are non-cacheable and expose no absolute path.
- Assistant endpoints reject arbitrary remote hosts, cap context and response
  size, and never log prompts, source context, credentials, or full answers.
- Query generation resolves model identifiers against the latest bounded
  schema context and never executes the returned SQL.

## Scale direction

The workspace snapshot contains catalog, flow, coverage, and diagnostic
summaries plus a bounded representative graph. The representative projection
is selected by layer, evidence, and connectivity rather than analyzer insertion
order. The full graph stays on the backend.

`GET /api/projects/{projectId}/graph` performs bounded subgraph queries by
search text, layer, derivation, confidence, depth, relation scope, direction,
and root node. `AUTO` expands endpoints downstream, tables upstream, and other
logic in both directions. Exact symbol and signature matches rank ahead of
metadata or evidence-only matches, then paths are expanded within explicit node
and edge budgets. Response compression is enabled for JSON transport.

The bidirectional traversal keeps direction in the queue state. From a selected
logic node, an upstream branch continues only through incoming edges and a
downstream branch continues only through outgoing edges. This preserves callers
and callees without expanding sideways through every sibling of an intermediate
node.

`NodePresentationFactory` derives a separate presentation model from the
immutable node, edge, and flow facts. It detects label collisions across the
full snapshot and progressively qualifies them with owner, node role, concise
signature, and module. It also resolves the request flows that contain a node,
nearest HTTP entrypoints, reachable tables or external systems, and access
operations. These values are response-only context: analyzer IDs, labels,
evidence, and stored snapshots are never rewritten. Feature references in the
node detail resolve to real flow IDs, so the browser can open the evidence-backed
flow view and optionally request its bounded local-model explanation.

The ERD uses a separate projection. With no focus it chooses representative
tables by degree and usage. A searched or selected table keeps the direct match
and one-hop neighbors instead of filling the entire connected component. The
canvas drops edges whose endpoints are absent and gives self-referencing keys
explicit loop endpoints, direction, and sweep.

Snapshots and analyzer contributions are stored as bounded gzip JSON files
behind an atomic local state service. The state index intentionally excludes
database connection input, and POSIX installations restrict state files to the
owning user. Retention is configurable and removes old snapshot files and their
lookup entries.

Runtime evidence, finding reviews, and inferred-relation reviews use separate
per-project bounded gzip records, so their mutable local lifecycle does not
rewrite an immutable snapshot. Browser-saved investigations are deliberately
outside this server state and remain in that browser's local storage.

Only the latest graph snapshot for each project is resident in the JVM. A
retained historical snapshot is resolved through its snapshot-to-project index
and deserialized on demand without being added to the resident snapshot map.
Analysis runs embed the lightweight coverage, analyzer execution, diagnostic,
and timing summary needed by the history UI, so rendering history never loads
the corresponding full graphs. In persistent mode, analyzer contribution
caches are likewise loaded for one analysis and released with that analysis;
only the non-persistent test store keeps an ephemeral cache map.

The next scale boundary is dependency-aware file-level invalidation inside
individual analyzers and indexed diff queries for very large retained snapshots.
The query and persistence boundaries sit behind services so a relational or
graph store can replace the local files without changing analyzer contracts or
the browser query model.
