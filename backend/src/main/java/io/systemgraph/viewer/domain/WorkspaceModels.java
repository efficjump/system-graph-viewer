package io.systemgraph.viewer.domain;

import java.util.Locale;

public final class WorkspaceModels {
    private WorkspaceModels() {
    }

    public enum WorkspaceEntryType {
        DIRECTORY,
        FILE
    }

    public record WorkspaceEntry(
            String path,
            String name,
            WorkspaceEntryType type,
            String extension,
            long size
    ) {
    }

    public record WorkspaceContent(
            String path,
            String name,
            String language,
            String content,
            int lineCount,
            long size,
            boolean truncated
    ) {
    }

    public static String extensionOf(String filename) {
        int separator = filename.lastIndexOf('.');
        if (separator <= 0 || separator == filename.length() - 1) {
            return "";
        }
        return filename.substring(separator + 1).toLowerCase(Locale.ROOT);
    }
}
