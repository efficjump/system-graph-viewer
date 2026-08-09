package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.service.TableIdentity;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.FOREIGN_KEY;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.SQL_JOIN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

@Component
public class MissingForeignKeyFindingRule implements FindingRule {
    private static final String ID = "inferred-join-without-foreign-key";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public List<Finding> evaluate(Context context) {
        Set<FindingRuleSupport.NodePair> declaredPairs = new LinkedHashSet<>();
        context.edges().stream()
                .filter(edge -> FOREIGN_KEY.equals(edge.type()))
                .forEach(edge -> declaredPairs.add(
                        FindingRuleSupport.NodePair.of(edge.source(), edge.target())
                ));
        addTableForeignKeys(context, declaredPairs);

        Map<FindingRuleSupport.NodePair, List<GraphEdge>> joinsByPair = new LinkedHashMap<>();
        context.edges().stream()
                .filter(edge -> SQL_JOIN.equals(edge.type()))
                .filter(edge -> edge.confidence()
                        >= context.properties().missingForeignKeyMinimumConfidence())
                .filter(edge -> context.nodeIndex().containsKey(edge.source()))
                .filter(edge -> context.nodeIndex().containsKey(edge.target()))
                .filter(edge -> TABLE.equals(context.nodeIndex().get(edge.source()).type()))
                .filter(edge -> TABLE.equals(context.nodeIndex().get(edge.target()).type()))
                .sorted(Comparator.comparing(GraphEdge::id))
                .forEach(edge -> joinsByPair.computeIfAbsent(
                        FindingRuleSupport.NodePair.of(edge.source(), edge.target()),
                        ignored -> new ArrayList<>()
                ).add(edge));

        List<Finding> findings = new ArrayList<>();
        joinsByPair.entrySet().stream()
                .filter(entry -> !declaredPairs.contains(entry.getKey()))
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    FindingRuleSupport.NodePair pair = entry.getKey();
                    List<Evidence> evidence = entry.getValue().stream()
                            .flatMap(edge -> edge.evidence().stream())
                            .toList();
                    String left = FindingRuleSupport.nodeLabel(context, pair.first());
                    String right = FindingRuleSupport.nodeLabel(context, pair.second());
                    findings.add(new Finding(
                            FindingRuleSupport.stableId(ID, pair.first(), pair.second()),
                            "medium",
                            "data-integrity",
                            "Inferred join has no declared foreign key",
                            "SQL joins connect " + left + " and " + right
                                    + ", but the analyzed schema contains no foreign key between them.",
                            List.of(pair.first(), pair.second()),
                            FindingRuleSupport.limitedEvidence(
                                    evidence,
                                    context.properties().maxEvidencePerFinding()
                            ),
                            "Confirm whether the relationship should be enforced with a foreign key; "
                                    + "if it is intentionally logical, document and acknowledge the exception."
                    ));
                });
        return List.copyOf(findings);
    }

    private void addTableForeignKeys(
            Context context,
            Set<FindingRuleSupport.NodePair> declaredPairs
    ) {
        Map<String, String> tableIds = TableIdentity.ids(context.nodes(), context.tables());
        for (TableInfo table : context.tables()) {
            String sourceId = TableIdentity.id(table, tableIds);
            for (RelationInfo relation : table.relations()) {
                if (!FOREIGN_KEY.equals(relation.type())) continue;
                String targetId = TableIdentity.resolve(
                        table.schema(),
                        relation.targetTable(),
                        tableIds
                );
                declaredPairs.add(FindingRuleSupport.NodePair.of(sourceId, targetId));
            }
        }
    }
}
