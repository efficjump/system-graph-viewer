package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class RelationIdentity {
    private RelationIdentity() {
    }

    public static String tableRelationId(
            TableInfo table,
            RelationInfo relation,
            Map<String, String> tableIds
    ) {
        String source = TableIdentity.resolve(table.schema(), relation.sourceTable(), tableIds);
        String target = TableIdentity.resolve(table.schema(), relation.targetTable(), tableIds);
        String groupingKey = relation.constraintName() == null
                ? relation.sourceColumn() + ":" + relation.targetColumn()
                : "constraint:" + relation.constraintName();
        String identity = source + ":" + target + ":" + groupingKey + ":" + relation.type();
        return stableId("relation", identity);
    }

    public static boolean isInferred(String derivation) {
        if (derivation == null || derivation.isBlank()) {
            return false;
        }
        String normalized = derivation.strip().toLowerCase(Locale.ROOT);
        return normalized.contains("inference") || normalized.contains("heuristic");
    }

    static String stableId(String prefix, String value) {
        return prefix + ":" + UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
