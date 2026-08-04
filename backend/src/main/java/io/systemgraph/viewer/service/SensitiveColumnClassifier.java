package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.SensitiveDataProperties;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Classifies sensitive columns from configurable name and description rules. */
@Service
public final class SensitiveColumnClassifier {
    private final List<Pattern> namePatterns;
    private final List<Pattern> descriptionPatterns;

    public SensitiveColumnClassifier(SensitiveDataProperties properties) {
        this.namePatterns = compile(properties.namePatterns());
        this.descriptionPatterns = compile(properties.descriptionPatterns());
    }

    public boolean isSensitive(ColumnInfo column) {
        String name = column.name() == null ? "" : column.name();
        String description = String.join(
                " ",
                column.remarks() == null ? "" : column.remarks(),
                column.dataType() == null ? "" : column.dataType()
        );
        return namePatterns.stream().anyMatch(pattern -> pattern.matcher(name).find())
                || descriptionPatterns.stream().anyMatch(pattern -> pattern.matcher(description).find());
    }

    private static List<Pattern> compile(List<String> values) {
        List<Pattern> result = new ArrayList<>();
        for (String value : values) {
            try {
                result.add(Pattern.compile(value));
            } catch (PatternSyntaxException ignored) {
                // Invalid optional classifiers are ignored; source analysis must remain available.
            }
        }
        return List.copyOf(result);
    }
}
