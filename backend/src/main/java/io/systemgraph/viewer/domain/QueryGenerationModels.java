package io.systemgraph.viewer.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class QueryGenerationModels {
    private QueryGenerationModels() {
    }

    public record QueryGenerationRequest(
            @NotBlank @Size(max = 8_000) String request,
            @Size(max = 40) List<@NotBlank @Size(max = 4_000) String> tableIds,
            @Size(max = 32) String mode,
            @Size(max = 32) String language
    ) {
        public QueryGenerationRequest {
            tableIds = tableIds == null ? List.of() : List.copyOf(tableIds);
        }
    }

    public record QueryParameter(
            String name,
            String dataType,
            String description
    ) {
    }

    public record QueryTableReference(
            String tableId,
            String schema,
            String name,
            String alias,
            List<String> columns
    ) {
        public QueryTableReference {
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    public record QueryGenerationResponse(
            String id,
            boolean configured,
            boolean generated,
            String model,
            String dialect,
            String statementType,
            boolean readOnly,
            String sql,
            String summary,
            List<QueryParameter> parameters,
            List<QueryTableReference> tables,
            List<String> assumptions,
            List<String> warnings,
            String message
    ) {
        public QueryGenerationResponse {
            parameters = parameters == null ? List.of() : List.copyOf(parameters);
            tables = tables == null ? List.of() : List.copyOf(tables);
            assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }
}
