package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/** Keeps table identifiers stable between public catalog views and schema-backed services. */
public final class TableIdentity {
    private TableIdentity() {
    }

    public static Map<String, String> ids(List<GraphNode> nodes, List<TableInfo> tables) {
        Map<String, String> result = new LinkedHashMap<>();
        for (GraphNode node : nodes) {
            if (!TABLE.equals(node.type())) {
                continue;
            }
            String qualified = node.qualifiedName() == null ? node.label() : node.qualifiedName();
            result.put(normalize(qualified), node.id());
            result.put(normalize(node.label()), node.id());
        }
        for (TableInfo table : tables) {
            String key = key(table.schema(), table.name());
            result.putIfAbsent(
                    key,
                    result.getOrDefault(normalize(table.name()), "table:" + key)
            );
        }
        return Map.copyOf(result);
    }

    public static String id(TableInfo table, Map<String, String> tableIds) {
        String key = key(table.schema(), table.name());
        return tableIds.getOrDefault(key, "table:" + key);
    }

    public static String resolve(
            String owningSchema,
            String relationTable,
            Map<String, String> tableIds
    ) {
        String normalized = normalize(relationTable);
        if (normalized.contains(".")) {
            return tableIds.getOrDefault(normalized, "table:" + normalized);
        }
        String scoped = key(owningSchema, relationTable);
        return tableIds.getOrDefault(
                scoped,
                tableIds.getOrDefault(normalized, "table:" + scoped)
        );
    }

    public static String key(String schema, String table) {
        if (schema == null || schema.isBlank()) {
            return normalize(table);
        }
        return normalize(schema) + "." + normalize(table);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }
}
