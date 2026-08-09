package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "system-graph.query-generation")
public record QueryGenerationProperties(
        boolean enabled,
        int maxRequestChars,
        int maxSelectedTables,
        int maxContextTables,
        int maxColumnsPerTable,
        int maxPromptChars,
        int maxSqlChars,
        int maxParameters
) {
    private static final int MAX_REQUEST_CHARS = 8_000;
    private static final int MAX_SELECTED_TABLES = 40;
    private static final int MAX_CONTEXT_TABLES = 80;
    private static final int MAX_COLUMNS_PER_TABLE = 400;
    private static final int MAX_PROMPT_CHARS = 96_000;
    private static final int MAX_SQL_CHARS = 64_000;
    private static final int MAX_PARAMETERS = 128;

    public QueryGenerationProperties {
        maxRequestChars = bounded(maxRequestChars, 2_000, MAX_REQUEST_CHARS);
        maxSelectedTables = bounded(maxSelectedTables, 12, MAX_SELECTED_TABLES);
        maxContextTables = bounded(maxContextTables, 24, MAX_CONTEXT_TABLES);
        maxColumnsPerTable = bounded(maxColumnsPerTable, 80, MAX_COLUMNS_PER_TABLE);
        maxPromptChars = bounded(maxPromptChars, 24_000, MAX_PROMPT_CHARS);
        maxSqlChars = bounded(maxSqlChars, 20_000, MAX_SQL_CHARS);
        maxParameters = bounded(maxParameters, 32, MAX_PARAMETERS);
    }

    private static int bounded(int value, int fallback, int maximum) {
        return Math.min(value <= 0 ? fallback : value, maximum);
    }
}
