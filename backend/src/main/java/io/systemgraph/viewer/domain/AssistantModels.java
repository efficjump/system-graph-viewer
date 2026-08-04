package io.systemgraph.viewer.domain;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class AssistantModels {
    private AssistantModels() {
    }

    public record AssistantStatus(
            boolean configured,
            boolean available,
            String provider,
            String model,
            String endpoint,
            String message
    ) {
    }

    public record ConversationMessage(
            @NotBlank String role,
            @NotBlank @Size(max = 8_000) String content
    ) {
    }

    public record AssistantQuestionRequest(
            @NotBlank @Size(max = 8_000) String question,
            @Size(max = 2_000) String currentFile,
            @Size(max = 24_000) String selectedText,
            @Valid @Size(max = 32) List<ConversationMessage> history
    ) {
        public AssistantQuestionRequest {
            history = history == null ? List.of() : List.copyOf(history);
        }
    }

    public record AssistantSource(
            String path,
            Integer startLine,
            Integer endLine,
            String label,
            String excerpt
    ) {
    }

    public record AssistantQuestionResponse(
            String id,
            String answer,
            String model,
            boolean configured,
            boolean grounded,
            List<AssistantSource> sources
    ) {
        public AssistantQuestionResponse {
            sources = sources == null ? List.of() : List.copyOf(sources);
        }
    }

    /** Result of a bounded internal task executed by the configured local model. */
    public record AssistantTaskResult(
            boolean configured,
            boolean completed,
            String model,
            String content,
            String message
    ) {
    }
}
