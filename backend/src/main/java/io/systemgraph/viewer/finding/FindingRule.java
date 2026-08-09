package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;

import java.util.List;
import java.util.Map;

/** A dynamically registered policy that derives reviewable findings from analysis facts. */
public interface FindingRule {
    String id();

    List<Finding> evaluate(Context context);

    record Context(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables,
            List<Diagnostic> diagnostics,
            Map<String, GraphNode> nodeIndex,
            FindingProperties properties
    ) {
        public Context {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            edges = edges == null ? List.of() : List.copyOf(edges);
            tables = tables == null ? List.of() : List.copyOf(tables);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            nodeIndex = nodeIndex == null ? Map.of() : Map.copyOf(nodeIndex);
        }
    }
}
