[한국어](README.md) | **English**

# System Graph Viewer

> A local-first system explorer that reconstructs the path from TypeScript and JavaScript browser API calls through Spring MVC, Spring Data JPA, MyBatis, SQL DDL, and MariaDB, while showing the source evidence and confidence behind every relationship.

System Graph Viewer—whose web interface is named **Atlascope**—explores the structure and data flow of an existing application without running that application. It brings API-to-service-to-mapper-to-SQL-to-table paths, physical and logical table relationships, code evidence, and analysis boundaries into one workspace.

- **Flow-first exploration:** Follow a frontend call function through an HTTP endpoint, controller, service, mapper, SQL operation, and table.
- **Feature-first exploration:** Group related request flows into user-recognizable features and search their frontend functions, handlers, services, data access, and tables in natural language.
- **Context and evidence:** Disambiguate identical method names by owner, signature, and role, and show declared, statically analyzed, and SQL `JOIN`-inferred relationships with file and line evidence.
- **Search-driven path recovery:** Search for a method or class and expand the connected path from upstream endpoints to downstream tables.
- **Source-derived ERD:** Recover tables, columns, primary keys, and foreign keys from JPA entities and `CREATE TABLE` or `ALTER TABLE` DDL without a database connection, then combine them with repository and MyBatis usage evidence.
- **Persistent incremental analysis:** Preserve local snapshots and analyzer contributions, keep only the latest graph per project in JVM memory, and rerun only analyzers whose input fingerprints changed.
- **Runtime evidence merge:** Add locally observed relationship batches to the static graph and identify them as runtime evidence.
- **Local-first operation:** Do not send source, database metadata, or analysis graphs to external services; an optional local model can be connected explicitly.

The current analyzers focus on TypeScript and JavaScript browser HTTP calls, Spring MVC Java AST, Spring Data JPA, MyBatis XML and annotation SQL, SQL DDL, and MariaDB metadata. The analyzer contract is extensible rather than a fixed enum. Unsupported inputs are reported as unsupported or partially complete with counts instead of being presented as successful analysis.

The default entry screen is an IDE-style code workspace with a lazy project tree, multiple read-only source tabs, and optional local-model questions grounded in a bounded selection of the current file, selected code, and graph evidence.

## Screenshots

### Analysis scope and status at a glance

![System overview with components, relationships, tables, and coverage](./docs/images/overview.jpg)

### Explore the system graph through evidence and confidence

![Layered Spring, MyBatis, SQL, and MariaDB graph](./docs/images/system-graph.jpg)

The graph combines Application, API, Persistence, SQL, and Database layers. Nodes with the same short name are labeled with their declaration context, such as `UserController.updateUser`, `UserService.updateUser`, `UserMapper.updateUser`, and `UserMapper.updateUser (SQL)`.

## What you can inspect

- HTTP endpoints created from controller class and method routes
- TypeScript and JavaScript `fetch` wrappers and API-client calls linked to backend endpoints
- Controller → Service → Mapper → SQL → Table flows
- Controller → Service → Spring Data repository → JPA entity table flows
- Read and write targets for `SELECT`, `INSERT`, and `UPDATE`
- Table catalogs with columns, PKs, and FKs from source DDL or database metadata
- Declared foreign keys separated from relationships inferred through SQL `JOIN`
- Downstream impact from an endpoint and upstream impact from a table
- File and line evidence, confidence, coverage, and diagnostics
- Per-project analyzer selection from the server-provided analyzer registry
- Project, snapshot, and run-history management
- Restored local snapshots, interrupted-run recovery, and per-analyzer `reused` state
- A local runtime-evidence API with batch-ID deduplication
- An extension contract based on stable plugin IDs and string graph kinds
- Lazy file trees and multiple source tabs using project-relative paths
- Local-model conversation grounded in the current file, selection, and graph evidence
- Feature summaries, relationship explanations, and optional local-model natural-language search

Relationships that static analysis cannot establish are not turned into facts. Reflection, dynamic SQL, AOP, and stored-procedure behavior remain possible relationships or explicit diagnostics.

## Fastest start

You need Docker Desktop or Docker Engine with Compose v2, `make`, and `curl`.

```bash
make init
make up
make smoke
```

`make init` creates `.env` from `.env.example` and generates a random demo MariaDB password locally. It never overwrites an existing `.env`.

Open [http://127.0.0.1:3000](http://127.0.0.1:3000). The bundled `samples/order-service` project and demo MariaDB are registered and analyzed automatically.

| Service | Default address | Purpose |
| --- | --- | --- |
| Web | `http://127.0.0.1:3000` | React exploration UI |
| API | `http://127.0.0.1:8080` | Spring Boot analysis API |
| Demo MariaDB | `127.0.0.1:3307` | Sample database for metadata analysis |

Every container port is published to loopback only. Run `make down` to stop the containers while preserving MariaDB and analysis-state volumes.

## IDE code workspace

The code workspace reads one directory level at a time instead of serializing the entire source root. Selected files open in read-only tabs with line numbers, language, size, and truncation status. Evidence links open the same tabs.

File APIs accept only project-relative paths below the registered canonical root. Absolute paths, `..`, symlinks, VCS, dependency and build directories, and common credential files are excluded. Non-UTF-8 files are not shown as source.

Large files render only the lines near the current viewport. An abnormally long line is displayed up to 4,096 characters to protect browser layout; this does not modify the source or analysis input.

To open another project through Docker, set `ANALYSIS_SOURCE_ROOT` to the absolute host path in `.env`, mount it read-only, and choose the project from the folder picker. The browser does not upload the files.

## Follow the first analysis

The bundled sample includes a controller, service, MyBatis interface and XML, annotation SQL, and foreign keys.

1. Select `GET /api/orders/{orderId}`.
2. Follow `OrderController.getOrder` to `OrderService.getOrder`.
3. Inspect the SQL for `OrderMapper.findOrderDetail` and its reads from `orders`, `customers`, and `order_items`.
4. Confirm that SQL `JOIN` evidence and the foreign-key evidence in `schema.sql` remain separate.
5. Switch to the `orders` table and navigate backward to its endpoints and mappers.

The write flow under `POST /api/orders` shows separate operations that read `customers`, update `inventory`, and write `orders` and `order_items`.

Search expands connected upstream and downstream paths to the configured depth instead of isolating only the direct name match. The backend computes bounded subgraphs from the original snapshot, so a large graph is not downloaded and then truncated in the browser. Responses include total and displayed node and edge counts plus the truncation reason.

## Find request features in natural language

The Request Flows screen builds structural feature profiles from frontend call functions, controller handlers, connected methods, services, mappers or repositories, SQL operations, and tables. It shows a user-facing title and summary, HTTP entry points, modules, disambiguated methods, data-access components, data targets, operations, graph depth, and incoming relationship kinds.

Search runs only when the user presses Enter or selects the search action. When a local model is connected, it expands intent from a bounded vocabulary derived dynamically from the graph and reranks bounded structural candidates into user-recognizable features. Every returned feature and flow reference is verified against the snapshot. The model cannot add nodes or edges. If the model is unavailable or its response fails validation, deterministic structural grouping takes over immediately.

The public `samples/order-service` fixture supports searches such as order creation and order lookup without including any private project name, structure, or analysis result.

## Demo MariaDB

The Compose `demo-db` executes [`schema.sql`](./samples/order-service/src/main/resources/schema.sql) on first start.

- API inside Docker: host `demo-db`, port `3306`
- API on the host: host `127.0.0.1`, port `DEMO_DB_PORT` from `.env`
- Database and user: `DEMO_DB_NAME`, `DEMO_DB_USER`
- Password: the local `DEMO_DB_PASSWORD` generated by `make init`

Passwords are never included in API responses, logs, or analysis evidence. The analyzer reads metadata only and never executes application DDL, DML, or arbitrary SQL.

## Optional local model

The assistant panel is disabled by default and does not fabricate placeholder answers. It can connect to a local OpenAI-compatible chat-completions API such as Ollama, LM Studio, or vLLM.

```dotenv
SYSTEM_GRAPH_ASSISTANT_ENDPOINT=http://host.docker.internal:11434/v1
SYSTEM_GRAPH_ASSISTANT_MODEL=<local-model-name>
SYSTEM_GRAPH_ASSISTANT_API_KEY=
SYSTEM_GRAPH_ASSISTANT_PROVIDER=OpenAI-compatible local
SYSTEM_GRAPH_ASSISTANT_CONNECT_TIMEOUT=2s
SYSTEM_GRAPH_ASSISTANT_REQUEST_TIMEOUT=120s
SYSTEM_GRAPH_ASSISTANT_STATUS_TIMEOUT=30s
SYSTEM_GRAPH_ASSISTANT_MAX_REQUEST_BYTES=131072
SYSTEM_GRAPH_ASSISTANT_MAX_CONCURRENT_REQUESTS=2
SYSTEM_GRAPH_FLOW_SEMANTICS_MODEL_ENABLED=true
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_QUERY_CHARS=500
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_VOCABULARY_TERMS=800
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_CANDIDATE_FLOWS=24
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_RESULTS=12
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_PROMPT_CHARS=24000
SYSTEM_GRAPH_FLOW_SEMANTICS_CACHE_ENTRIES=256
VITE_ASSISTANT_STATUS_TIMEOUT_MS=35000
```

Use `127.0.0.1` instead of `host.docker.internal` when running the backend on the host. Only `localhost`, `127.0.0.1`, `::1`, and `host.docker.internal` are allowed, and the browser cannot submit an arbitrary endpoint URL.

Discover the actual model ID advertised by the running server instead of fixing a model name in code or documentation:

```bash
curl --fail --silent http://127.0.0.1:<vllm-port>/v1/models | jq -r '.data[].id'
```

Each question sends only a bounded selection of the current file, selected code, and relevant graph evidence. Password-, secret-, and token-like configuration values are redacted. Conversation content is not persisted in browser storage, and model prose is displayed separately from server-verified evidence.

Natural-language flow search uses the same local-only transport and sends bounded graph vocabulary and candidate facts rather than complete source files. Model output remains a presentation layer and never overwrites the analysis snapshot.

## Analyze your own project

Docker requires an explicit read-only mount of host source.

```dotenv
ANALYSIS_SOURCE_ROOT=/Users/me/develop
ANALYSIS_CONTAINER_ROOT=/workspace/develop
ANALYSIS_BOOTSTRAP_SOURCE=/workspace/develop/my-project
```

```bash
make down
make up
```

Choose a project below the mounted root in the new-project folder picker. The backend revalidates the canonical path and analyzes only that project. Set `ANALYSIS_BOOTSTRAP_SOURCE` only when one project should be registered at startup.

For source-only analysis outside the demo, set `ANALYSIS_BOOTSTRAP_DATABASE_URL=` so demo metadata is not merged. To connect a separate read-only database, configure `ANALYSIS_BOOTSTRAP_DATABASE_URL`, `ANALYSIS_BOOTSTRAP_DATABASE_USERNAME`, `ANALYSIS_BOOTSTRAP_DATABASE_PASSWORD`, and `ANALYSIS_BOOTSTRAP_DATABASE_SCHEMA` together.

Analysis runs in a background job. Build output, VCS metadata, dependency directories, common secret files, and nested deployment copies with overlapping source topology are excluded without relying on project-specific names.

Snapshots, run history, source manifests, and per-analyzer contributions are written atomically to the local `analysis-state` volume. Database connection values are not stored. SHA-256 content fingerprints allow unchanged analyzer contributions to be reused. Interrupted queued or running work becomes a completed failure on the next start instead of remaining stuck.

```dotenv
SYSTEM_GRAPH_STATE_ENABLED=true
SYSTEM_GRAPH_INCREMENTAL_ENABLED=true
SYSTEM_GRAPH_SNAPSHOT_RETENTION=5
SYSTEM_GRAPH_MAX_STATE_FILE_BYTES=268435456
SYSTEM_GRAPH_MAX_CONCURRENT_ANALYSES=1
```

Analysis concurrency defaults to one to avoid overlapping large repositories in JVM memory.

## Runtime evidence

An application instrumenter can send observed relationships by exact node ID or unique qualified name. Reusing a `batchId` does not double count the observations.

```bash
curl --fail --silent \
  --request POST \
  --header 'Content-Type: application/json' \
  --data '{
    "batchId":"collector-run-42",
    "producer":"local-otel-bridge",
    "relations":[{
      "sourceNodeId":"method:module::main:example.Controller#load()",
      "targetNodeId":"method:module::main:example.Service#load()",
      "kind":"CALLS",
      "observedCount":12
    }]
  }' \
  http://127.0.0.1:8080/api/projects/<project-id>/runtime-evidence
```

Runtime evidence remains in the local state store and is merged into future static analysis. It enriches an existing edge with `runtimeObserved` and a count or creates an `OBSERVED` relationship. The API is only an ingestion boundary and does not require a specific agent or SDK in the target application.

Deleting a registered project removes Atlascope registration, snapshots, and run history only; it does not change read-only source or database data.

## Local development

Host development requires Java 21, Maven 3.9, Node.js 22, and Corepack.

```bash
# Terminal 1
make backend

# Terminal 2
make frontend
```

The development UI opens at [http://127.0.0.1:5173](http://127.0.0.1:5173) and proxies `/api` to `127.0.0.1:8080`.

```bash
make verify
make smoke
```

`make verify` runs backend tests, available frontend lint and test scripts, the production build, and Docker Compose validation. Override occupied ports for one invocation without editing `.env`:

```bash
BACKEND_PORT=18081 FRONTEND_PORT=13000 make up
BACKEND_PORT=18081 FRONTEND_PORT=13000 make smoke
```

## Repository layout

```text
frontend/                 React + TypeScript explorer
backend/                  Spring Boot API and static-analysis pipeline
samples/order-service/    Deterministic analysis and demo fixture
docs/                     Product scope and architecture decisions
scripts/                  Local run and verification helpers
docker-compose.yml        Loopback-only integrated environment
```

The pipeline discovers sources, analyzes TypeScript and JavaScript browser calls, Spring Java AST, Spring Data JPA, MyBatis, SQL DDL, and optional MariaDB metadata, links frontend calls to endpoints, merges normalized facts, and builds the evidence graph. See [`docs/architecture.md`](./docs/architecture.md) and [`docs/product-scope.md`](./docs/product-scope.md).

## Local security principles

- Web, API, and MariaDB ports bind to `127.0.0.1` only.
- Source is read only inside user-selected allowed roots and Docker mounts are read-only.
- Symlinks cannot escape the allowed root.
- Passwords are generated locally in ignored `.env` files.
- Source, database metadata, and graphs are not sent to external models, telemetry, or hosting services.
- Runtime evidence is accepted only through the loopback API and stores batch IDs and aggregated relationships.
- Evidence uses project-relative paths and cleaned snippets.
- The optional model endpoint is limited to a local-host allowlist, and full prompts and responses are not logged.

## Troubleshooting and current boundaries

If `make up` reports a port conflict, change `FRONTEND_PORT`, `BACKEND_PORT`, or `DEMO_DB_PORT`. `make down` intentionally preserves volumes. Remove a volume only after reviewing the data-retention impact.

When analysis is partial, inspect diagnostics and coverage first. MyBatis `${...}`, provider methods, runtime-generated SQL, and out-of-process calls may not be fully recoverable and are reported as unresolved or possible rather than hidden.

Projects, recent snapshots, run history, incremental caches, and runtime evidence persist locally. Structural snapshot diff and file-level dependency invalidation inside an analyzer are not yet available. The editor is read-only. TypeScript and JavaScript analysis links statically resolvable local variables, templates, and local `/api` calls but does not reconstruct every general-purpose function call. Unsupported languages such as Kotlin are reported diagnostically. Planned priorities include a general frontend symbol graph, Kotlin analysis, snapshot comparison, Flyway and Liquibase enrichment, and an OpenTelemetry collector adapter.
