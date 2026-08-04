package io.systemgraph.viewer.analyzer.impl;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseConnection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseIntrospector;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.JDBC_METADATA;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CONTAINS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.FOREIGN_KEY;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/**
 * MariaDB schema introspector backed exclusively by JDBC metadata.
 *
 * <p>Connection secrets and the JDBC URL are never copied into graph attributes or diagnostic
 * messages. Foreign-key edges use a distinct derivation from SQL join inference.</p>
 */
@Component
public final class MariaDbIntrospector implements DatabaseIntrospector {
    private static final String ID = "mariadb-jdbc";
    private static final String METADATA_EVIDENCE = "database-metadata";

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "MariaDB",
                "1.0.0",
                AnalyzerCategory.DATABASE,
                Set.of(
                        "tables", "views", "columns", "primary-keys",
                        "foreign-keys", "jdbc-metadata"
                ),
                false,
                0,
                Map.of(
                        "type", "object",
                        "required", List.of("jdbcUrl"),
                        "properties", Map.of(
                                "jdbcUrl", Map.of(
                                        "type", "string",
                                        "format", "jdbc-url",
                                        "writeOnly", true,
                                        "pattern", "^jdbc:mariadb://"
                                ),
                                "username", Map.of("type", "string", "writeOnly", true),
                                "password", Map.of("type", "string", "writeOnly", true),
                                "schema", Map.of("type", "string")
                        )
                )
        );
    }

    @Override
    public boolean supports(DatabaseConnection connection) {
        if (connection == null || connection.jdbcUrl() == null) return false;
        return connection.jdbcUrl().strip().toLowerCase(Locale.ROOT).startsWith("jdbc:mariadb:");
    }

    @Override
    public AnalysisContribution introspect(DatabaseConnection configuration) {
        if (!supports(configuration)) {
            return failure(
                    "DATABASE_UNSUPPORTED",
                    "The configured database is not a MariaDB JDBC connection"
            );
        }

        Properties properties = new Properties();
        if (configuration.username() != null && !configuration.username().isBlank()) {
            properties.setProperty("user", configuration.username());
        }
        if (configuration.password() != null) {
            properties.setProperty("password", configuration.password());
        }
        // MariaDB Connector/J accepts these without requiring credentials in the JDBC URL.
        properties.setProperty("connectTimeout", "5000");
        properties.setProperty("socketTimeout", "15000");

        try (Connection connection = DriverManager.getConnection(configuration.jdbcUrl(), properties)) {
            connection.setReadOnly(true);
            return inspectConnected(connection, normalizeSchema(configuration.schema()));
        } catch (SQLException ex) {
            String state = ex.getSQLState() == null ? "unknown" : ex.getSQLState();
            return failure(
                    "DATABASE_CONNECTION_FAILED",
                    "MariaDB metadata connection failed (SQL state " + safeSqlState(state) + ")"
            );
        } finally {
            properties.remove("password");
        }
    }

    private AnalysisContribution inspectConnected(Connection connection, String requestedSchema)
            throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        String catalog = requestedSchema;
        if (catalog == null || catalog.isBlank()) {
            catalog = normalizeSchema(connection.getCatalog());
        }

        Map<String, MutableTable> tables = loadTables(metadata, catalog);
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();

        for (MutableTable table : tables.values()) {
            loadColumns(metadata, table);
            loadPrimaryKeys(metadata, table);
            // Re-read columns after PK discovery so ColumnInfo has the correct primary-key flag.
            table.materializeColumns();

            Evidence evidence = metadataEvidence(
                    "table " + table.qualifiedName() + " declared by JDBC metadata"
            );
            Map<String, Object> tableAttributes = new LinkedHashMap<>();
            tableAttributes.put("database", "mariadb");
            tableAttributes.put("tableType", table.type);
            if (table.schema != null) tableAttributes.put("schema", table.schema);
            nodes.put(table.id(), new GraphNode(
                    table.id(),
                    TABLE,
                    table.name,
                    table.qualifiedName(),
                    Map.copyOf(tableAttributes),
                    List.of(evidence)
            ));

            for (ColumnInfo column : table.columns) {
                String columnId = table.id() + ":column:" + normalize(column.name());
                Evidence columnEvidence = metadataEvidence(
                        "column " + table.qualifiedName() + "." + column.name()
                );
                Map<String, Object> columnAttributes = new LinkedHashMap<>();
                columnAttributes.put("dataType", column.dataType());
                columnAttributes.put("nullable", column.nullable());
                columnAttributes.put("primaryKey", column.primaryKey());
                if (column.ordinalPosition() != null) {
                    columnAttributes.put("ordinalPosition", column.ordinalPosition());
                }
                nodes.put(columnId, new GraphNode(
                        columnId,
                        COLUMN,
                        column.name(),
                        table.qualifiedName() + "." + column.name(),
                        Map.copyOf(columnAttributes),
                        List.of(columnEvidence)
                ));
                putEdge(
                        edges,
                        table.id(),
                        columnId,
                        CONTAINS,
                        1.0,
                        List.of(columnEvidence),
                        Map.of()
                );
            }
        }

        for (MutableTable table : tables.values()) {
            loadForeignKeys(metadata, table, tables, nodes, edges, diagnostics);
        }

        if (tables.isEmpty()) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.WARNING,
                    "DATABASE_SCHEMA_EMPTY",
                    requestedSchema == null
                            ? "No visible tables were returned by MariaDB metadata"
                            : "No visible tables were returned for the requested schema",
                    ID,
                    metadataEvidence("empty schema result")
            ));
        }

        return new AnalysisContribution(
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                tables.values().stream().map(MutableTable::freeze).toList(),
                diagnostics,
                Set.of(),
                0
        );
    }

    private static Map<String, MutableTable> loadTables(DatabaseMetaData metadata, String catalog)
            throws SQLException {
        Map<String, MutableTable> tables = new LinkedHashMap<>();
        try (ResultSet result = metadata.getTables(catalog, null, "%", new String[]{"TABLE", "VIEW"})) {
            while (result.next()) {
                String name = result.getString("TABLE_NAME");
                if (name == null || name.isBlank()) continue;
                String tableCatalog = firstNonBlank(
                        normalizeSchema(result.getString("TABLE_CAT")),
                        catalog
                );
                String schema = firstNonBlank(
                        normalizeSchema(result.getString("TABLE_SCHEM")),
                        tableCatalog
                );
                String type = firstNonBlank(result.getString("TABLE_TYPE"), "TABLE");
                String remarks = sanitizeRemarks(result.getString("REMARKS"));
                MutableTable table = new MutableTable(schema, name, type, remarks);
                tables.put(table.lookupKey(), table);
            }
        }
        return tables;
    }

    private static void loadColumns(DatabaseMetaData metadata, MutableTable table) throws SQLException {
        table.rawColumns.clear();
        try (ResultSet result = metadata.getColumns(table.schema, null, table.name, "%")) {
            while (result.next()) {
                String name = result.getString("COLUMN_NAME");
                if (name == null || name.isBlank()) continue;
                String databaseType = result.getString("TYPE_NAME");
                int size = result.getInt("COLUMN_SIZE");
                int scale = result.getInt("DECIMAL_DIGITS");
                String type = displayType(databaseType, size, scale);
                boolean nullable = result.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                int ordinal = result.getInt("ORDINAL_POSITION");
                String defaultValue = redactSensitiveDefault(name, result.getString("COLUMN_DEF"));
                String remarks = sanitizeRemarks(result.getString("REMARKS"));
                table.rawColumns.put(
                        normalize(name),
                        new RawColumn(name, type, nullable, ordinal, defaultValue, remarks)
                );
            }
        }
    }

    private static void loadPrimaryKeys(DatabaseMetaData metadata, MutableTable table)
            throws SQLException {
        table.primaryKeys.clear();
        try (ResultSet result = metadata.getPrimaryKeys(table.schema, null, table.name)) {
            while (result.next()) {
                String column = result.getString("COLUMN_NAME");
                if (column != null) table.primaryKeys.add(normalize(column));
            }
        }
    }

    private static void loadForeignKeys(
            DatabaseMetaData metadata,
            MutableTable sourceTable,
            Map<String, MutableTable> tables,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            List<Diagnostic> diagnostics
    ) {
        try (ResultSet result = metadata.getImportedKeys(
                sourceTable.schema, null, sourceTable.name
        )) {
            while (result.next()) {
                String sourceColumn = result.getString("FKCOLUMN_NAME");
                String targetSchema = firstNonBlank(
                        normalizeSchema(result.getString("PKTABLE_CAT")),
                        normalizeSchema(result.getString("PKTABLE_SCHEM")),
                        sourceTable.schema
                );
                String targetName = result.getString("PKTABLE_NAME");
                String targetColumn = result.getString("PKCOLUMN_NAME");
                String fkName = firstNonBlank(result.getString("FK_NAME"), "unnamed-foreign-key");
                if (targetName == null || sourceColumn == null || targetColumn == null) continue;

                MutableTable target = tables.get(lookupKey(targetSchema, targetName));
                String targetQualified = qualifiedName(targetSchema, targetName);
                String targetId = tableId(targetQualified);
                if (target == null) {
                    Map<String, Object> attributes = new LinkedHashMap<>();
                    attributes.put("database", "mariadb");
                    attributes.put("metadataOnly", true);
                    if (targetSchema != null) attributes.put("schema", targetSchema);
                    nodes.putIfAbsent(targetId, new GraphNode(
                            targetId,
                            TABLE,
                            targetName,
                            targetQualified,
                            Map.copyOf(attributes),
                            List.of(metadataEvidence("referenced table " + targetQualified))
                    ));
                }

                Evidence evidence = metadataEvidence(
                        "foreign key " + fkName + ": "
                                + sourceTable.qualifiedName() + "." + sourceColumn + " -> "
                                + targetQualified + "." + targetColumn
                );
                RelationInfo relation = new RelationInfo(
                        sourceTable.qualifiedName(),
                        sourceColumn,
                        targetQualified,
                        targetColumn,
                        FOREIGN_KEY,
                        JDBC_METADATA,
                        1.0,
                        List.of(evidence),
                        fkName
                );
                sourceTable.relations.add(relation);
                Map<String, Object> attributes = new LinkedHashMap<>();
                attributes.put("constraintName", fkName);
                attributes.put("sourceColumn", sourceColumn);
                attributes.put("targetColumn", targetColumn);
                attributes.put("declaredForeignKey", true);
                String edgeId = "edge:" + FOREIGN_KEY + ":" + sourceTable.id()
                        + ":" + normalize(fkName) + ":" + normalize(sourceColumn)
                        + "->" + targetId + ":" + normalize(targetColumn);
                edges.put(edgeId, new GraphEdge(
                        edgeId,
                        sourceTable.id(),
                        targetId,
                        FOREIGN_KEY,
                        JDBC_METADATA,
                        1.0,
                        List.of(evidence),
                        Map.copyOf(attributes)
                ));
            }
        } catch (SQLException ex) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.WARNING,
                    "FOREIGN_KEY_METADATA_FAILED",
                    "Foreign-key metadata could not be read for table " + sourceTable.name
                            + " (SQL state " + safeSqlState(ex.getSQLState()) + ")",
                    ID,
                    metadataEvidence("table " + sourceTable.qualifiedName())
            ));
        }
    }

    private static void putEdge(
            Map<String, GraphEdge> edges,
            String source,
            String target,
            String type,
            double confidence,
            List<Evidence> evidence,
            Map<String, Object> attributes
    ) {
        String id = "edge:" + type + ":" + source + "->" + target;
        edges.putIfAbsent(id, new GraphEdge(
                id,
                source,
                target,
                type,
                JDBC_METADATA,
                confidence,
                evidence,
                attributes
        ));
    }

    private static AnalysisContribution failure(String code, String message) {
        return new AnalysisContribution(
                List.of(),
                List.of(),
                List.of(),
                List.of(new Diagnostic(
                        DiagnosticSeverity.ERROR,
                        code,
                        message,
                        ID,
                        null
                )),
                Set.of(),
                0
        );
    }

    private static Evidence metadataEvidence(String excerpt) {
        return new Evidence(METADATA_EVIDENCE, null, null, excerpt);
    }

    private static String displayType(String rawType, int size, int scale) {
        String type = rawType == null ? "UNKNOWN" : rawType.toUpperCase(Locale.ROOT);
        if (size <= 0 || Set.of(
                "DATE", "TIME", "DATETIME", "TIMESTAMP", "TEXT", "TINYTEXT",
                "MEDIUMTEXT", "LONGTEXT", "BLOB", "TINYBLOB", "MEDIUMBLOB", "LONGBLOB",
                "JSON", "BOOLEAN", "BOOL"
        ).contains(type)) {
            return type;
        }
        if (Set.of("DECIMAL", "NUMERIC").contains(type) && scale > 0) {
            return type + "(" + size + "," + scale + ")";
        }
        return type + "(" + size + ")";
    }

    private static String redactSensitiveDefault(String columnName, String defaultValue) {
        if (defaultValue == null) return null;
        if (normalize(columnName).matches(".*(?:password|passwd|secret|token|api_?key|credential).*")) {
            return "<redacted>";
        }
        return defaultValue.length() > 240 ? defaultValue.substring(0, 237) + "..." : defaultValue;
    }

    private static String sanitizeRemarks(String remarks) {
        if (remarks == null) return null;
        String sanitized = remarks.replaceAll(
                "(?i)(password|passwd|secret|token|api[-_]?key)\\s*[=:]\\s*\\S+",
                "$1=<redacted>"
        );
        return sanitized.length() > 500 ? sanitized.substring(0, 497) + "..." : sanitized;
    }

    private static String normalizeSchema(String schema) {
        if (schema == null || schema.isBlank()) return null;
        String normalized = schema.strip().replace("`", "");
        if (!normalized.matches("[A-Za-z0-9_$-]+")) {
            return null;
        }
        return normalized;
    }

    private static String qualifiedName(String schema, String table) {
        return schema == null || schema.isBlank() ? table : schema + "." + table;
    }

    private static String lookupKey(String schema, String table) {
        return normalize(qualifiedName(schema, table));
    }

    private static String tableId(String qualifiedName) {
        return "table:" + normalize(qualifiedName);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replace("`", "")
                .strip().toLowerCase(Locale.ROOT);
    }

    private static String safeSqlState(String sqlState) {
        if (sqlState == null || !sqlState.matches("[A-Za-z0-9]{1,10}")) return "unknown";
        return sqlState;
    }

    @SafeVarargs
    private static <T> T firstNonBlank(T... candidates) {
        for (T candidate : candidates) {
            if (candidate == null) continue;
            if (candidate instanceof String value && value.isBlank()) continue;
            return candidate;
        }
        return null;
    }

    private static final class MutableTable {
        private final String schema;
        private final String name;
        private final String type;
        private final String remarks;
        private final Map<String, RawColumn> rawColumns = new LinkedHashMap<>();
        private final Set<String> primaryKeys = new HashSet<>();
        private final List<ColumnInfo> columns = new ArrayList<>();
        private final List<RelationInfo> relations = new ArrayList<>();

        private MutableTable(String schema, String name, String type, String remarks) {
            this.schema = schema;
            this.name = name;
            this.type = type;
            this.remarks = remarks;
        }

        private String qualifiedName() {
            return MariaDbIntrospector.qualifiedName(schema, name);
        }

        private String lookupKey() {
            return MariaDbIntrospector.lookupKey(schema, name);
        }

        private String id() {
            return tableId(qualifiedName());
        }

        private void materializeColumns() {
            columns.clear();
            rawColumns.values().stream()
                    .sorted(java.util.Comparator.comparingInt(RawColumn::ordinal))
                    .map(raw -> new ColumnInfo(
                            raw.name(),
                            raw.type(),
                            raw.nullable(),
                            primaryKeys.contains(normalize(raw.name())),
                            raw.ordinal(),
                            raw.defaultValue(),
                            raw.remarks()
                    ))
                    .forEach(columns::add);
        }

        private TableInfo freeze() {
            return new TableInfo(
                    schema,
                    name,
                    type,
                    remarks,
                    List.copyOf(columns),
                    List.copyOf(relations)
            );
        }
    }

    private record RawColumn(
            String name,
            String type,
            boolean nullable,
            int ordinal,
            String defaultValue,
            String remarks
    ) {
    }
}
