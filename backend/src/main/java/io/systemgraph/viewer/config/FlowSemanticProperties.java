package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "system-graph.flow-semantics")
public record FlowSemanticProperties(
        boolean modelEnabled,
        int maxQueryChars,
        int maxVocabularyTerms,
        int maxCandidateFlows,
        int maxResults,
        int maxPromptChars,
        int cacheEntries
) {
    private static final int MAX_QUERY_CHARS = 2_000;
    private static final int MAX_VOCABULARY_TERMS = 2_000;
    private static final int MAX_CANDIDATE_FLOWS = 80;
    private static final int MAX_RESULTS = 40;
    private static final int MAX_PROMPT_CHARS = 96_000;
    private static final int MAX_CACHE_ENTRIES = 2_048;

    public FlowSemanticProperties {
        maxQueryChars = bounded(maxQueryChars, 500, MAX_QUERY_CHARS);
        maxVocabularyTerms = bounded(maxVocabularyTerms, 500, MAX_VOCABULARY_TERMS);
        maxCandidateFlows = bounded(maxCandidateFlows, 24, MAX_CANDIDATE_FLOWS);
        maxResults = bounded(maxResults, 12, MAX_RESULTS);
        maxPromptChars = bounded(maxPromptChars, 24_000, MAX_PROMPT_CHARS);
        cacheEntries = bounded(cacheEntries, 256, MAX_CACHE_ENTRIES);
    }

    private static int bounded(int value, int fallback, int maximum) {
        return Math.min(value <= 0 ? fallback : value, maximum);
    }
}
