package io.systemgraph.viewer.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class FlowSemanticModels {
    private FlowSemanticModels() {
    }

    public record FlowSearchRequest(
            @NotBlank @Size(max = 2_000) String query,
            @Size(max = 32) String language
    ) {
    }

    public record FlowExplanationRequest(
            @NotBlank @Size(max = 4_000) String flowId,
            @Size(max = 32) String language
    ) {
    }

    public record FlowSearchResult(
            String flowId,
            String title,
            String summary,
            String reason,
            double score
    ) {
    }

    public record FeatureMethodResult(
            String name,
            String role,
            String module,
            List<String> flowIds
    ) {
        public FeatureMethodResult {
            flowIds = flowIds == null ? List.of() : List.copyOf(flowIds);
        }
    }

    public record FeatureSearchResult(
            String featureId,
            String title,
            String summary,
            String reason,
            double score,
            String primaryFlowId,
            List<String> flowIds,
            List<FeatureMethodResult> methods
    ) {
        public FeatureSearchResult {
            flowIds = flowIds == null ? List.of() : List.copyOf(flowIds);
            methods = methods == null ? List.of() : List.copyOf(methods);
        }
    }

    public record FlowSearchResponse(
            String query,
            String interpretedIntent,
            String mode,
            String model,
            String message,
            List<FlowSearchResult> results,
            List<FeatureSearchResult> features
    ) {
        public FlowSearchResponse {
            results = results == null ? List.of() : List.copyOf(results);
            features = features == null ? List.of() : List.copyOf(features);
        }
    }

    public record FlowExplanation(
            String flowId,
            String title,
            String summary,
            List<String> capabilities,
            String source,
            String model,
            String message
    ) {
        public FlowExplanation {
            capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        }
    }
}
