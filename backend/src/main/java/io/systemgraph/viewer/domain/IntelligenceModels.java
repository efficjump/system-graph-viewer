package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.domain.GraphModels.Evidence;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Read-only projections that turn the analyzed graph into review-oriented views. */
public final class IntelligenceModels {
    private IntelligenceModels() {
    }

    public record RuntimeRelationInsight(
            String edgeId,
            String sourceNodeId,
            String sourceLabel,
            String targetNodeId,
            String targetLabel,
            String kind,
            String status,
            long observedCount,
            Instant firstSeen,
            Instant lastSeen,
            int producerCount,
            double confidence,
            List<Evidence> evidence
    ) {
        public RuntimeRelationInsight {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record RuntimeDivergenceReport(
            String projectId,
            String snapshotId,
            Instant generatedAt,
            Map<String, Integer> counts,
            int totalRelations,
            int returnedRelations,
            boolean truncated,
            String coverageNote,
            List<RuntimeRelationInsight> relations
    ) {
        public RuntimeDivergenceReport {
            counts = counts == null ? Map.of() : Map.copyOf(counts);
            relations = relations == null ? List.of() : List.copyOf(relations);
        }
    }

    public record LandscapeProject(
            String projectId,
            String name,
            String status,
            String snapshotId,
            Instant generatedAt,
            int nodeCount,
            int relationCount
    ) {
    }

    public record CrossProjectConnection(
            String id,
            String protocol,
            String contract,
            String sourceProjectId,
            String sourceProjectName,
            String sourceNodeId,
            String sourceLabel,
            String targetProjectId,
            String targetProjectName,
            String targetNodeId,
            String targetLabel,
            String status,
            double confidence,
            List<Evidence> evidence
    ) {
        public CrossProjectConnection {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record SystemLandscape(
            List<LandscapeProject> projects,
            List<CrossProjectConnection> connections,
            int exactConnections,
            int candidateConnections,
            String message
    ) {
        public SystemLandscape {
            projects = projects == null ? List.of() : List.copyOf(projects);
            connections = connections == null ? List.of() : List.copyOf(connections);
        }
    }

    public record ColumnLineage(
            String tableId,
            String tableName,
            String columnName,
            String dataType,
            boolean sensitive,
            String basis,
            List<String> endpointNodeIds,
            List<String> endpointLabels,
            List<String> flowIds,
            List<String> flowNames,
            List<String> operations,
            List<Evidence> evidence
    ) {
        public ColumnLineage {
            endpointNodeIds = endpointNodeIds == null ? List.of() : List.copyOf(endpointNodeIds);
            endpointLabels = endpointLabels == null ? List.of() : List.copyOf(endpointLabels);
            flowIds = flowIds == null ? List.of() : List.copyOf(flowIds);
            flowNames = flowNames == null ? List.of() : List.copyOf(flowNames);
            operations = operations == null ? List.of() : List.copyOf(operations);
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record FieldLineageReport(
            String projectId,
            String snapshotId,
            int tableCount,
            int columnCount,
            int sensitiveColumnCount,
            int exactColumnEvidenceCount,
            String limitation,
            List<ColumnLineage> columns
    ) {
        public FieldLineageReport {
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    public record ReviewRoutingRequest(
            @Size(max = 1_000) List<String> nodeIds
    ) {
        public ReviewRoutingRequest {
            nodeIds = nodeIds == null ? List.of() : nodeIds.stream()
                    .filter(java.util.Objects::nonNull)
                    .map(String::strip)
                    .filter(value -> !value.isBlank())
                    .distinct()
                    .toList();
        }
    }

    public record ReviewOwner(String owner, List<String> evidencePaths) {
        public ReviewOwner {
            evidencePaths = evidencePaths == null ? List.of() : List.copyOf(evidencePaths);
        }
    }

    public record ReviewTestCandidate(
            String path,
            int score,
            List<String> matchedSymbols,
            String reason
    ) {
        public ReviewTestCandidate {
            matchedSymbols = matchedSymbols == null ? List.of() : List.copyOf(matchedSymbols);
        }
    }

    public record ReviewRoutingReport(
            String projectId,
            List<String> requestedNodeIds,
            List<ReviewOwner> owners,
            List<ReviewTestCandidate> testCandidates,
            List<String> unmatchedEvidencePaths,
            List<String> unknownNodeIds,
            String message
    ) {
        public ReviewRoutingReport {
            requestedNodeIds = requestedNodeIds == null ? List.of() : List.copyOf(requestedNodeIds);
            owners = owners == null ? List.of() : List.copyOf(owners);
            testCandidates = testCandidates == null ? List.of() : List.copyOf(testCandidates);
            unmatchedEvidencePaths = unmatchedEvidencePaths == null ? List.of() : List.copyOf(unmatchedEvidencePaths);
            unknownNodeIds = unknownNodeIds == null ? List.of() : List.copyOf(unknownNodeIds);
        }
    }
}
