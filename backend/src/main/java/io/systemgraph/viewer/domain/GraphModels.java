package io.systemgraph.viewer.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class GraphModels {
    private GraphModels() {
    }

    public static final class NodeTypes {
        public static final String ENDPOINT = "endpoint";
        public static final String CONTROLLER = "controller";
        public static final String SERVICE = "service";
        public static final String MAPPER = "mapper";
        public static final String METHOD = "method";
        public static final String CLIENT_REQUEST = "client-request";
        public static final String SQL_STATEMENT = "sql-statement";
        public static final String TABLE = "table";
        public static final String COLUMN = "column";
        public static final String EXTERNAL_SYSTEM = "external-system";

        private NodeTypes() {
        }
    }

    public static final class EdgeTypes {
        public static final String ROUTES_TO = "routes-to";
        public static final String DECLARES = "declares";
        public static final String CALLS = "calls";
        public static final String CALLS_API = "calls-api";
        public static final String EXECUTES = "executes";
        public static final String READS = "reads";
        public static final String WRITES = "writes";
        public static final String FOREIGN_KEY = "foreign-key";
        public static final String SQL_JOIN = "sql-join";
        public static final String CONTAINS = "contains";
        public static final String DEPENDS_ON = "depends-on";

        private EdgeTypes() {
        }
    }

    public static final class Derivations {
        public static final String DECLARED_SOURCE = "declared-source";
        public static final String STATIC_ANALYSIS = "static-analysis";
        public static final String SQL_PARSE = "sql-parse";
        public static final String SQL_JOIN_INFERENCE = "sql-join-inference";
        public static final String SCHEMA_DDL = "schema-ddl";
        public static final String JDBC_METADATA = "jdbc-metadata";
        public static final String RUNTIME_TRACE = "runtime-trace";
        public static final String HEURISTIC = "heuristic";
        public static final String DEMO = "demo";

        private Derivations() {
        }
    }

    public enum DiagnosticSeverity {
        INFO, WARNING, ERROR
    }

    public enum AnalysisStatus {
        QUEUED, RUNNING, COMPLETED, PARTIAL, UNSUPPORTED, FAILED
    }

    public record Evidence(
            String relativePath,
            Integer startLine,
            Integer endLine,
            String excerpt,
            String detector
    ) {
        public Evidence(String relativePath, Integer startLine, Integer endLine, String excerpt) {
            this(relativePath, startLine, endLine, excerpt, null);
        }

        public Evidence {
            relativePath = relativePath == null ? "" : relativePath.replace('\\', '/');
            excerpt = excerpt == null ? null : excerpt.strip();
            detector = detector == null || detector.isBlank() ? null : detector.strip();
            if (excerpt != null && excerpt.length() > 240) {
                excerpt = excerpt.substring(0, 237) + "...";
            }
        }
    }

    public record GraphNode(
            String id,
            String type,
            String label,
            String qualifiedName,
            Map<String, Object> attributes,
            List<Evidence> evidence
    ) {
        public GraphNode {
            attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record GraphEdge(
            String id,
            String source,
            String target,
            String type,
            String derivation,
            double confidence,
            List<Evidence> evidence,
            Map<String, Object> attributes
    ) {
        public GraphEdge {
            confidence = Math.max(0, Math.min(1, confidence));
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
            attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        }
    }

    public record ColumnInfo(
            String name,
            String dataType,
            boolean nullable,
            boolean primaryKey,
            Integer ordinalPosition,
            String defaultValue,
            String remarks
    ) {
    }

    public record RelationInfo(
            String sourceTable,
            String sourceColumn,
            String targetTable,
            String targetColumn,
            String type,
            String derivation,
            double confidence,
            List<Evidence> evidence,
            String constraintName
    ) {
        public RelationInfo(
                String sourceTable,
                String sourceColumn,
                String targetTable,
                String targetColumn,
                String type,
                String derivation,
                double confidence,
                List<Evidence> evidence
        ) {
            this(sourceTable, sourceColumn, targetTable, targetColumn, type, derivation,
                    confidence, evidence, null);
        }

        public RelationInfo {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
            constraintName = constraintName == null || constraintName.isBlank()
                    ? null
                    : constraintName.strip();
        }
    }

    public record TableInfo(
            String schema,
            String name,
            String type,
            String remarks,
            List<ColumnInfo> columns,
            List<RelationInfo> relations
    ) {
        public TableInfo {
            schema = schema == null || schema.isBlank() ? null : schema.strip();
            name = Objects.requireNonNull(name, "name").strip();
            columns = columns == null ? List.of() : List.copyOf(columns);
            relations = relations == null ? List.of() : List.copyOf(relations);
        }
    }

    public record FlowStep(String nodeId, String label, String type) {
    }

    public record FlowInfo(
            String id,
            String name,
            String trigger,
            List<FlowStep> steps,
            double confidence,
            List<Evidence> evidence,
            boolean executionObserved
    ) {
        public FlowInfo {
            steps = steps == null ? List.of() : List.copyOf(steps);
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record FeatureInfo(
            String id,
            String name,
            String description,
            List<String> endpointIds,
            List<String> tableIds,
            double confidence
    ) {
        public FeatureInfo {
            endpointIds = endpointIds == null ? List.of() : List.copyOf(endpointIds);
            tableIds = tableIds == null ? List.of() : List.copyOf(tableIds);
        }
    }

    public record Finding(
            String id,
            String severity,
            String category,
            String title,
            String description,
            List<String> affectedNodeIds,
            List<Evidence> evidence,
            String recommendation
    ) {
        public Finding(
                String id,
                String severity,
                String category,
                String title,
                String description,
                List<Evidence> evidence
        ) {
            this(id, severity, category, title, description, List.of(), evidence, null);
        }

        public Finding {
            affectedNodeIds = affectedNodeIds == null
                    ? List.of()
                    : affectedNodeIds.stream().filter(Objects::nonNull).distinct().toList();
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
            recommendation = recommendation == null || recommendation.isBlank()
                    ? null
                    : recommendation.strip();
        }
    }

    public record Diagnostic(
            DiagnosticSeverity severity,
            String code,
            String message,
            String analyzerId,
            Evidence evidence
    ) {
    }

    public record Coverage(
            int filesDiscovered,
            int filesAnalyzed,
            int endpointsDetected,
            int sqlStatementsDetected,
            int tablesDetected,
            int analyzersDetected,
            int analyzersSucceeded,
            int analyzersFailed,
            double percentage,
            int filesUnsupported,
            int analyzersAvailable,
            Map<String, Integer> sourceKinds
    ) {
        public Coverage(
                int filesDiscovered,
                int filesAnalyzed,
                int endpointsDetected,
                int sqlStatementsDetected,
                int tablesDetected,
                int analyzersDetected,
                int analyzersSucceeded,
                int analyzersFailed,
                double percentage
        ) {
            this(filesDiscovered, filesAnalyzed, endpointsDetected, sqlStatementsDetected,
                    tablesDetected, analyzersDetected, analyzersSucceeded, analyzersFailed,
                    percentage, 0, analyzersDetected, Map.of());
        }

        public Coverage {
            percentage = Math.max(0, Math.min(100, percentage));
            filesUnsupported = Math.max(0, filesUnsupported);
            analyzersAvailable = Math.max(0, analyzersAvailable);
            sourceKinds = sourceKinds == null ? Map.of() : Map.copyOf(sourceKinds);
        }
    }

    public record AnalyzerRun(
            String analyzerId,
            String status,
            boolean detected,
            double confidence,
            int nodesProduced,
            int edgesProduced,
            long durationMillis
    ) {
    }

    public record AnalysisSnapshot(
            String id,
            String projectId,
            AnalysisStatus status,
            Instant generatedAt,
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables,
            List<FlowInfo> flows,
            List<FeatureInfo> features,
            List<Finding> findings,
            Coverage coverage,
            List<Diagnostic> diagnostics,
            List<AnalyzerRun> analyzerRuns,
            Map<String, Long> timingsMillis
    ) {
        public AnalysisSnapshot(
                String id,
                String projectId,
                AnalysisStatus status,
                Instant generatedAt,
                List<GraphNode> nodes,
                List<GraphEdge> edges,
                List<TableInfo> tables,
                List<FlowInfo> flows,
                List<FeatureInfo> features,
                List<Finding> findings,
                Coverage coverage,
                List<Diagnostic> diagnostics,
                List<AnalyzerRun> analyzerRuns
        ) {
            this(id, projectId, status, generatedAt, nodes, edges, tables, flows, features,
                    findings, coverage, diagnostics, analyzerRuns, Map.of());
        }

        public AnalysisSnapshot {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            edges = edges == null ? List.of() : List.copyOf(edges);
            tables = tables == null ? List.of() : List.copyOf(tables);
            flows = flows == null ? List.of() : List.copyOf(flows);
            features = features == null ? List.of() : List.copyOf(features);
            findings = findings == null ? List.of() : List.copyOf(findings);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            analyzerRuns = analyzerRuns == null ? List.of() : List.copyOf(analyzerRuns);
            timingsMillis = timingsMillis == null ? Map.of() : Map.copyOf(timingsMillis);
        }
    }
}
