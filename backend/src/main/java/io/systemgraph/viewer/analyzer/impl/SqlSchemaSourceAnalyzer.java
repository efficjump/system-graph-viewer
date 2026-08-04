package io.systemgraph.viewer.analyzer.impl;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.SCHEMA_DDL;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CONTAINS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.FOREIGN_KEY;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/**
 * Reads SQL schema and migration files without connecting to or executing against a database.
 *
 * <p>The parser follows balanced SQL delimiters instead of treating a whole DDL statement as a
 * regular expression. This keeps comma-containing types, composite keys, quoted identifiers,
 * comments, and PostgreSQL function bodies from being mistaken for table declarations.</p>
 */
@Component
public final class SqlSchemaSourceAnalyzer implements SourceAnalyzer {
    private static final String ID = "sql-schema-source";
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?i)\\bCREATE\\s+(?:(?:GLOBAL|LOCAL)\\s+TEMPORARY\\s+|TEMPORARY\\s+|UNLOGGED\\s+)?"
                    + "TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?"
    );
    private static final Pattern ALTER_TABLE = Pattern.compile(
            "(?i)\\bALTER\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?(?:ONLY\\s+)?"
    );
    private static final Pattern USE_SCHEMA = Pattern.compile(
            "(?im)(?:^|;)\\s*USE\\s+([A-Za-z_$][\\w$-]*|`[^`]+`|\"[^\"]+\")\\s*;"
    );
    private static final Pattern SEARCH_PATH = Pattern.compile(
            "(?im)(?:^|;)\\s*SET\\s+(?:LOCAL\\s+)?search_path\\s+(?:TO|=)\\s*"
                    + "([A-Za-z_$][\\w$-]*|\"[^\"]+\")"
    );
    private static final Pattern CONSTRAINT_PREFIX = Pattern.compile(
            "(?is)^\\s*CONSTRAINT\\s+([A-Za-z_$][\\w$-]*|`[^`]+`|\"[^\"]+\"|\\[[^]]+])\\s+"
    );
    private static final Pattern FOREIGN_KEY_PREFIX = Pattern.compile(
            "(?is)^\\s*FOREIGN\\s+KEY\\s*\\(([^)]+)\\)\\s+REFERENCES\\s+"
    );
    private static final Pattern COMMENT_LITERAL = Pattern.compile(
            "(?is)\\bCOMMENT\\s*(?:=\\s*)?'((?:''|[^'])*)'"
    );
    private static final Pattern COMMENT_ON_TABLE = Pattern.compile(
            "(?is)\\bCOMMENT\\s+ON\\s+TABLE\\s+"
    );
    private static final Pattern COMMENT_ON_COLUMN = Pattern.compile(
            "(?is)\\bCOMMENT\\s+ON\\s+COLUMN\\s+"
    );
    private static final Pattern CONSTRAINT_KEYWORD = Pattern.compile(
            "(?is)(?:NOT\\s+NULL\\b|NULL\\b|PRIMARY\\s+KEY\\b|UNIQUE\\b|"
                    + "REFERENCES\\b|DEFAULT\\b|CHECK\\b|GENERATED\\b|COLLATE\\b|"
                    + "CONSTRAINT\\b|AUTO_INCREMENT\\b|AUTOINCREMENT\\b|COMMENT\\b|"
                    + "IDENTITY\\b)"
    );
    private static final Set<String> NON_COLUMN_PREFIXES = Set.of(
            "constraint", "primary", "foreign", "unique", "check", "exclude",
            "key", "index", "fulltext", "spatial", "like", "period"
    );
    private static final Set<String> SENSITIVE_COLUMN_MARKERS = Set.of(
            "password", "passwd", "secret", "token", "api_key", "apikey", "credential"
    );

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "SQL schema",
                "2.1.0",
                AnalyzerCategory.DATABASE,
                Set.of(
                        "sql-ddl", "migration-files", "tables", "columns",
                        "primary-keys", "foreign-keys", "source-evidence"
                ),
                false,
                0,
                Map.of("type", "object", "properties", Map.of())
        );
    }

    @Override
    public boolean accepts(Path file) {
        return isSql(file);
    }

    @Override
    public Detection detect(SourceAnalysisContext context) {
        int signals = 0;
        int inspected = 0;
        for (Path file : sortedSqlFiles(context)) {
            if (inspected++ >= 120) {
                break;
            }
            try {
                String searchable = maskNonCode(readBounded(file, context.maxFileBytes()));
                if (CREATE_TABLE.matcher(searchable).find()
                        || ALTER_TABLE.matcher(searchable).find()) {
                    signals++;
                }
            } catch (IOException ignored) {
                // The analysis pass reports a file-scoped diagnostic.
            }
        }
        boolean detected = signals > 0;
        return new Detection(
                detected,
                detected ? Math.min(0.99, 0.78 + Math.min(signals, 7) * 0.03) : 0,
                detected ? signals + " SQL schema file signal(s)" : "No SQL DDL signals"
        );
    }

    @Override
    public AnalysisContribution analyze(SourceAnalysisContext context) {
        Map<String, MutableTable> tables = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        int analyzed = 0;

        for (Path file : sortedSqlFiles(context)) {
            if (analyzed >= context.maxFiles()) {
                break;
            }
            try {
                String source = readBounded(file, context.maxFileBytes());
                ParseResult result = parseFile(context, file, source, tables);
                if (result.recognizedStatements() > 0) {
                    analyzed++;
                    analyzedFiles.add(context.relative(file));
                }
                if (result.incompleteStatements() > 0) {
                    diagnostics.add(new Diagnostic(
                            DiagnosticSeverity.INFO,
                            "SQL_DDL_PARTIAL",
                            result.incompleteStatements()
                                    + " SQL DDL statement(s) could not be resolved completely",
                            ID,
                            new Evidence(context.relative(file), null, null, null)
                    ));
                }
            } catch (IOException | RuntimeException exception) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "SQL_SCHEMA_SOURCE_SKIPPED",
                        "Could not analyze SQL schema file " + safeRelative(context, file)
                                + ": " + safeMessage(exception),
                        ID,
                        new Evidence(safeRelative(context, file), null, null, null)
                ));
            }
        }

        MaterializedSchema schema = materialize(tables);
        return new AnalysisContribution(
                schema.nodes(),
                schema.edges(),
                schema.tables(),
                diagnostics,
                analyzedFiles,
                0
        );
    }

    private static ParseResult parseFile(
            SourceAnalysisContext context,
            Path file,
            String source,
            Map<String, MutableTable> tables
    ) {
        String searchable = maskNonCode(source);
        SchemaTimeline schemas = SchemaTimeline.from(searchable);
        int recognized = 0;
        int incomplete = 0;

        Matcher creates = CREATE_TABLE.matcher(searchable);
        while (creates.find()) {
            QualifiedIdentifier identifier = readQualifiedIdentifier(source, creates.end());
            if (identifier == null) {
                incomplete++;
                continue;
            }
            int open = skipWhitespace(source, identifier.end());
            if (open >= source.length() || source.charAt(open) != '(') {
                incomplete++;
                continue;
            }
            int close = findMatchingParenthesis(source, open);
            if (close < 0) {
                incomplete++;
                continue;
            }
            String schema = firstNonBlank(identifier.schema(), schemas.at(creates.start()));
            MutableTable table = table(tables, schema, identifier.name());
            Evidence tableEvidence = evidence(
                    context,
                    file,
                    source,
                    creates.start(),
                    "CREATE TABLE " + table.qualifiedName()
            );
            table.addEvidence(tableEvidence);
            int statementEnd = findStatementEnd(source, close + 1);
            String suffix = source.substring(close + 1, Math.min(statementEnd, source.length()));
            Matcher comment = COMMENT_LITERAL.matcher(suffix);
            if (comment.find()) {
                table.setRemarks(unescapeSqlString(comment.group(1)));
            }

            List<Range> definitions = splitSqlList(source, open + 1, close);
            List<String> primaryKeyColumns = new ArrayList<>();
            int ordinal = table.nextOrdinal();
            for (Range definition : definitions) {
                Range trimmed = trimRange(source, definition.start(), definition.end());
                if (trimmed.start() >= trimmed.end()) {
                    continue;
                }
                String text = source.substring(trimmed.start(), trimmed.end());
                ConstraintPrefix prefix = stripConstraintPrefix(text);
                String structural = prefix.rest().stripLeading();
                int structuralOffset = trimmed.start() + prefix.restOffset()
                        + (prefix.rest().length() - prefix.rest().stripLeading().length());
                if (startsWithKeyword(structural, "PRIMARY KEY")) {
                    primaryKeyColumns.addAll(parenthesizedIdentifiers(structural));
                    continue;
                }
                if (startsWithKeyword(structural, "FOREIGN KEY")) {
                    addForeignKeys(
                            context, file, source, structural, structuralOffset,
                            prefix.name(), table, schemas.at(creates.start()), tables
                    );
                    continue;
                }
                if (startsWithAnyKeyword(structural, "UNIQUE", "CHECK", "EXCLUDE", "KEY", "INDEX")) {
                    continue;
                }
                ParsedColumn column = parseColumn(
                        context, file, source, text, trimmed.start(), table, ordinal++
                );
                if (column == null) {
                    continue;
                }
                table.addColumn(column.column());
                if (column.column().primaryKey) {
                    primaryKeyColumns.add(column.column().name);
                }
                if (column.reference() != null) {
                    addInlineForeignKey(column.reference(), table, schemas.at(creates.start()), tables);
                }
            }
            table.markPrimaryKeys(primaryKeyColumns);
            recognized++;
        }

        Matcher alters = ALTER_TABLE.matcher(searchable);
        while (alters.find()) {
            QualifiedIdentifier identifier = readQualifiedIdentifier(source, alters.end());
            if (identifier == null) {
                incomplete++;
                continue;
            }
            int statementEnd = findStatementEnd(source, identifier.end());
            if (statementEnd <= identifier.end()) {
                incomplete++;
                continue;
            }
            String schema = firstNonBlank(identifier.schema(), schemas.at(alters.start()));
            MutableTable table = table(tables, schema, identifier.name());
            table.addEvidence(evidence(
                    context, file, source, alters.start(), "ALTER TABLE " + table.qualifiedName()
            ));
            int actionStart = skipWhitespace(source, identifier.end());
            int actionEnd = statementEnd;
            if (actionEnd > actionStart && source.charAt(actionEnd - 1) == ';') {
                actionEnd--;
            }
            for (Range actionRange : splitSqlList(source, actionStart, actionEnd)) {
                Range trimmed = trimRange(source, actionRange.start(), actionRange.end());
                if (trimmed.start() >= trimmed.end()) {
                    continue;
                }
                applyAlterAction(
                        context, file, source, trimmed, table,
                        schemas.at(alters.start()), tables
                );
            }
            recognized++;
        }

        applyComments(context, file, source, searchable, schemas, tables);
        return new ParseResult(recognized, incomplete);
    }

    private static void applyAlterAction(
            SourceAnalysisContext context,
            Path file,
            String source,
            Range range,
            MutableTable table,
            String defaultSchema,
            Map<String, MutableTable> tables
    ) {
        String action = source.substring(range.start(), range.end()).strip();
        int offset = range.start() + (source.substring(range.start(), range.end()).length()
                - source.substring(range.start(), range.end()).stripLeading().length());
        String withoutAdd = action.replaceFirst(
                "(?is)^ADD\\s+(?:COLUMN\\s+)?(?:IF\\s+NOT\\s+EXISTS\\s+)?",
                ""
        );
        boolean addAction = withoutAdd.length() != action.length();
        if (addAction) {
            int relative = action.indexOf(withoutAdd);
            int definitionOffset = offset + Math.max(0, relative);
            ConstraintPrefix prefix = stripConstraintPrefix(withoutAdd);
            String structural = prefix.rest().stripLeading();
            int structuralOffset = definitionOffset + prefix.restOffset()
                    + (prefix.rest().length() - prefix.rest().stripLeading().length());
            if (startsWithKeyword(structural, "FOREIGN KEY")) {
                addForeignKeys(
                        context, file, source, structural, structuralOffset,
                        prefix.name(), table, defaultSchema, tables
                );
                return;
            }
            if (startsWithKeyword(structural, "PRIMARY KEY")) {
                table.markPrimaryKeys(parenthesizedIdentifiers(structural));
                return;
            }
            if (startsWithAnyKeyword(structural, "UNIQUE", "CHECK", "KEY", "INDEX")) {
                return;
            }
            ParsedColumn parsed = parseColumn(
                    context, file, source, withoutAdd, definitionOffset,
                    table, table.nextOrdinal()
            );
            if (parsed != null) {
                table.addColumn(parsed.column());
                if (parsed.column().primaryKey) {
                    table.markPrimaryKeys(List.of(parsed.column().name));
                }
                if (parsed.reference() != null) {
                    addInlineForeignKey(parsed.reference(), table, defaultSchema, tables);
                }
            }
            return;
        }

        Matcher dropColumn = Pattern.compile(
                "(?is)^DROP\\s+COLUMN\\s+(?:IF\\s+EXISTS\\s+)?"
        ).matcher(action);
        if (dropColumn.find()) {
            IdentifierToken identifier = readIdentifierToken(action, dropColumn.end());
            if (identifier != null) {
                table.removeColumn(identifier.value());
            }
            return;
        }

        Matcher renameColumn = Pattern.compile("(?is)^RENAME\\s+COLUMN\\s+").matcher(action);
        if (renameColumn.find()) {
            IdentifierToken sourceColumn = readIdentifierToken(action, renameColumn.end());
            if (sourceColumn == null) {
                return;
            }
            Matcher to = Pattern.compile("(?is)\\s+TO\\s+").matcher(action);
            to.region(sourceColumn.end(), action.length());
            if (to.find()) {
                IdentifierToken targetColumn = readIdentifierToken(action, to.end());
                if (targetColumn != null) {
                    table.renameColumn(sourceColumn.value(), targetColumn.value());
                }
            }
        }
    }

    private static ParsedColumn parseColumn(
            SourceAnalysisContext context,
            Path file,
            String source,
            String definition,
            int absoluteOffset,
            MutableTable table,
            int ordinal
    ) {
        IdentifierToken identifier = readIdentifierToken(definition, 0);
        if (identifier == null
                || NON_COLUMN_PREFIXES.contains(identifier.value().toLowerCase(Locale.ROOT))) {
            return null;
        }
        int restStart = skipWhitespace(definition, identifier.end());
        if (restStart >= definition.length()) {
            return null;
        }
        String rest = definition.substring(restStart);
        int constraintIndex = firstConstraintIndex(rest);
        String dataType = normalizeWhitespace(
                rest.substring(0, constraintIndex < 0 ? rest.length() : constraintIndex)
        );
        if (dataType.isBlank()) {
            return null;
        }
        String constraints = constraintIndex < 0 ? "" : rest.substring(constraintIndex);
        boolean primaryKey = containsKeyword(constraints, "PRIMARY KEY");
        boolean nullable = !primaryKey && !containsKeyword(constraints, "NOT NULL");
        String remarks = null;
        Matcher comment = COMMENT_LITERAL.matcher(constraints);
        if (comment.find()) {
            remarks = unescapeSqlString(comment.group(1));
        }
        String defaultValue = defaultExpression(constraints);
        if (isSensitive(identifier.value()) && defaultValue != null) {
            defaultValue = "<redacted>";
        }
        int line = lineOf(source, absoluteOffset + identifier.start());
        Evidence columnEvidence = new Evidence(
                safeRelative(context, file),
                line,
                line,
                identifier.value() + " " + dataType
        );
        MutableColumn column = new MutableColumn(
                identifier.value(),
                dataType,
                nullable,
                primaryKey,
                ordinal,
                defaultValue,
                remarks,
                columnEvidence
        );

        InlineReference reference = null;
        Matcher referencePrefix = Pattern.compile("(?is)\\bREFERENCES\\s+").matcher(constraints);
        if (referencePrefix.find()) {
            QualifiedIdentifier target = readQualifiedIdentifier(constraints, referencePrefix.end());
            if (target != null) {
                int open = skipWhitespace(constraints, target.end());
                if (open < constraints.length() && constraints.charAt(open) == '(') {
                    int close = findMatchingParenthesis(constraints, open);
                    if (close > open) {
                        List<String> targetColumns = parseIdentifierList(
                                constraints.substring(open + 1, close)
                        );
                        if (!targetColumns.isEmpty()) {
                            reference = new InlineReference(
                                    identifier.value(),
                                    target,
                                    targetColumns.getFirst(),
                                    columnEvidence
                            );
                        }
                    }
                }
            }
        }
        return new ParsedColumn(column, reference);
    }

    private static void addInlineForeignKey(
            InlineReference reference,
            MutableTable source,
            String defaultSchema,
            Map<String, MutableTable> tables
    ) {
        String targetSchema = firstNonBlank(reference.target().schema(), defaultSchema, source.schema);
        MutableTable target = table(tables, targetSchema, reference.target().name());
        target.addEvidence(reference.evidence());
        source.addRelation(new MutableRelation(
                source.qualifiedName(),
                reference.sourceColumn(),
                target.qualifiedName(),
                reference.targetColumn(),
                null,
                reference.evidence()
        ));
    }

    private static void addForeignKeys(
            SourceAnalysisContext context,
            Path file,
            String source,
            String definition,
            int absoluteOffset,
            String constraintName,
            MutableTable sourceTable,
            String defaultSchema,
            Map<String, MutableTable> tables
    ) {
        Matcher foreignKey = FOREIGN_KEY_PREFIX.matcher(definition);
        if (!foreignKey.find()) {
            return;
        }
        List<String> sourceColumns = parseIdentifierList(foreignKey.group(1));
        QualifiedIdentifier targetIdentifier = readQualifiedIdentifier(definition, foreignKey.end());
        if (sourceColumns.isEmpty() || targetIdentifier == null) {
            return;
        }
        int open = skipWhitespace(definition, targetIdentifier.end());
        if (open >= definition.length() || definition.charAt(open) != '(') {
            return;
        }
        int close = findMatchingParenthesis(definition, open);
        if (close < 0) {
            return;
        }
        List<String> targetColumns = parseIdentifierList(definition.substring(open + 1, close));
        if (targetColumns.isEmpty()) {
            return;
        }
        String targetSchema = firstNonBlank(
                targetIdentifier.schema(), defaultSchema, sourceTable.schema
        );
        MutableTable targetTable = table(tables, targetSchema, targetIdentifier.name());
        Evidence relationEvidence = evidence(
                context,
                file,
                source,
                absoluteOffset,
                "FOREIGN KEY " + sourceTable.qualifiedName() + " -> "
                        + targetTable.qualifiedName()
        );
        targetTable.addEvidence(relationEvidence);
        int pairs = Math.min(sourceColumns.size(), targetColumns.size());
        for (int index = 0; index < pairs; index++) {
            sourceTable.addRelation(new MutableRelation(
                    sourceTable.qualifiedName(),
                    sourceColumns.get(index),
                    targetTable.qualifiedName(),
                    targetColumns.get(index),
                    constraintName,
                    relationEvidence
            ));
        }
    }

    private static void applyComments(
            SourceAnalysisContext context,
            Path file,
            String source,
            String searchable,
            SchemaTimeline schemas,
            Map<String, MutableTable> tables
    ) {
        Matcher tableComments = COMMENT_ON_TABLE.matcher(searchable);
        while (tableComments.find()) {
            QualifiedIdentifier identifier = readQualifiedIdentifier(source, tableComments.end());
            if (identifier == null) {
                continue;
            }
            String literal = readIsLiteral(source, identifier.end());
            if (literal == null) {
                continue;
            }
            MutableTable table = table(
                    tables,
                    firstNonBlank(identifier.schema(), schemas.at(tableComments.start())),
                    identifier.name()
            );
            table.setRemarks(literal);
            table.addEvidence(evidence(
                    context, file, source, tableComments.start(),
                    "COMMENT ON TABLE " + table.qualifiedName()
            ));
        }

        Matcher columnComments = COMMENT_ON_COLUMN.matcher(searchable);
        while (columnComments.find()) {
            List<IdentifierToken> parts = readIdentifierParts(source, columnComments.end(), 3);
            if (parts.size() < 2) {
                continue;
            }
            String literal = readIsLiteral(source, parts.getLast().end());
            if (literal == null) {
                continue;
            }
            String schema = parts.size() == 3
                    ? parts.get(0).value()
                    : schemas.at(columnComments.start());
            String tableName = parts.get(parts.size() - 2).value();
            String columnName = parts.getLast().value();
            MutableTable table = table(tables, schema, tableName);
            table.setColumnRemarks(columnName, literal);
        }
    }

    private static String readIsLiteral(String source, int offset) {
        Matcher is = Pattern.compile("(?is)\\s+IS\\s+").matcher(source);
        is.region(Math.min(offset, source.length()), source.length());
        if (!is.lookingAt()) {
            return null;
        }
        int quote = skipWhitespace(source, is.end());
        if (quote >= source.length() || source.charAt(quote) != '\'') {
            return null;
        }
        StringBuilder value = new StringBuilder();
        for (int cursor = quote + 1; cursor < source.length(); cursor++) {
            char character = source.charAt(cursor);
            if (character == '\'' && cursor + 1 < source.length()
                    && source.charAt(cursor + 1) == '\'') {
                value.append('\'');
                cursor++;
            } else if (character == '\'') {
                return value.toString();
            } else {
                value.append(character);
            }
        }
        return null;
    }

    private static MaterializedSchema materialize(Map<String, MutableTable> mutableTables) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        List<TableInfo> tables = new ArrayList<>();

        for (MutableTable table : mutableTables.values()) {
            if (table.evidence.isEmpty() && table.columns.isEmpty() && table.relations.isEmpty()) {
                continue;
            }
            String tableId = tableId(table.qualifiedName());
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("source", "sql-ddl");
            attributes.put("schemaQualified", table.schema != null && !table.schema.isBlank());
            attributes.put("columnCount", table.columns.size());
            if (table.schema != null && !table.schema.isBlank()) {
                attributes.put("schema", table.schema);
            }
            nodes.put(tableId, new GraphNode(
                    tableId,
                    TABLE,
                    table.name,
                    table.qualifiedName(),
                    Map.copyOf(attributes),
                    List.copyOf(table.evidence)
            ));

            List<ColumnInfo> columns = table.columns.values().stream()
                    .sorted(Comparator.comparingInt(column -> column.ordinal))
                    .map(MutableColumn::freeze)
                    .toList();
            for (MutableColumn column : table.columns.values()) {
                String columnId = tableId + ":column:" + normalizeIdentifier(column.name);
                Map<String, Object> columnAttributes = new LinkedHashMap<>();
                columnAttributes.put("dataType", column.dataType);
                columnAttributes.put("nullable", column.nullable);
                columnAttributes.put("primaryKey", column.primaryKey);
                columnAttributes.put("ordinalPosition", column.ordinal);
                nodes.put(columnId, new GraphNode(
                        columnId,
                        COLUMN,
                        column.name,
                        table.qualifiedName() + "." + column.name,
                        Map.copyOf(columnAttributes),
                        List.of(column.evidence)
                ));
                String edgeId = "edge:" + CONTAINS + ":" + tableId + "->" + columnId;
                edges.put(edgeId, new GraphEdge(
                        edgeId,
                        tableId,
                        columnId,
                        CONTAINS,
                        SCHEMA_DDL,
                        1,
                        List.of(column.evidence),
                        Map.of()
                ));
            }

            List<RelationInfo> relations = new ArrayList<>();
            for (MutableRelation relation : table.relations.values()) {
                relations.add(relation.freeze());
                String targetId = tableId(relation.targetTable);
                String edgeId = "edge:" + FOREIGN_KEY + ":" + tableId
                        + ":" + normalizeIdentifier(relation.sourceColumn)
                        + "->" + targetId + ":"
                        + normalizeIdentifier(relation.targetColumn);
                Map<String, Object> relationAttributes = new LinkedHashMap<>();
                relationAttributes.put("sourceColumn", relation.sourceColumn);
                relationAttributes.put("targetColumn", relation.targetColumn);
                relationAttributes.put("declaredForeignKey", true);
                if (relation.constraintName != null && !relation.constraintName.isBlank()) {
                    relationAttributes.put("constraintName", relation.constraintName);
                }
                edges.put(edgeId, new GraphEdge(
                        edgeId,
                        tableId,
                        targetId,
                        FOREIGN_KEY,
                        SCHEMA_DDL,
                        1,
                        List.copyOf(relation.evidence),
                        Map.copyOf(relationAttributes)
                ));
            }
            tables.add(new TableInfo(
                    table.schema,
                    table.name,
                    "TABLE",
                    table.remarks,
                    columns,
                    List.copyOf(relations)
            ));
        }
        return new MaterializedSchema(
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                List.copyOf(tables)
        );
    }

    private static MutableTable table(
            Map<String, MutableTable> tables,
            String schema,
            String name
    ) {
        String normalizedSchema = blankToNull(normalizeIdentifier(schema));
        String normalizedName = normalizeIdentifier(name);
        String key = qualifiedName(normalizedSchema, normalizedName).toLowerCase(Locale.ROOT);
        return tables.computeIfAbsent(key, ignored ->
                new MutableTable(normalizedSchema, normalizedName)
        );
    }

    private static List<Path> sortedSqlFiles(SourceAnalysisContext context) {
        return context.files().stream()
                .filter(SqlSchemaSourceAnalyzer::isSql)
                .sorted((left, right) -> naturalCompare(
                        context.relative(left), context.relative(right)
                ))
                .toList();
    }

    private static int naturalCompare(String left, String right) {
        int leftIndex = 0;
        int rightIndex = 0;
        while (leftIndex < left.length() && rightIndex < right.length()) {
            char leftCharacter = Character.toLowerCase(left.charAt(leftIndex));
            char rightCharacter = Character.toLowerCase(right.charAt(rightIndex));
            if (Character.isDigit(leftCharacter) && Character.isDigit(rightCharacter)) {
                int leftEnd = leftIndex;
                int rightEnd = rightIndex;
                while (leftEnd < left.length() && Character.isDigit(left.charAt(leftEnd))) {
                    leftEnd++;
                }
                while (rightEnd < right.length() && Character.isDigit(right.charAt(rightEnd))) {
                    rightEnd++;
                }
                String leftNumber = left.substring(leftIndex, leftEnd).replaceFirst("^0+(?!$)", "");
                String rightNumber = right.substring(rightIndex, rightEnd).replaceFirst("^0+(?!$)", "");
                int lengthComparison = Integer.compare(leftNumber.length(), rightNumber.length());
                if (lengthComparison != 0) {
                    return lengthComparison;
                }
                int numberComparison = leftNumber.compareTo(rightNumber);
                if (numberComparison != 0) {
                    return numberComparison;
                }
                leftIndex = leftEnd;
                rightIndex = rightEnd;
                continue;
            }
            if (leftCharacter != rightCharacter) {
                return Character.compare(leftCharacter, rightCharacter);
            }
            leftIndex++;
            rightIndex++;
        }
        return Integer.compare(left.length(), right.length());
    }

    private static int firstConstraintIndex(String input) {
        int depth = 0;
        char quote = 0;
        for (int index = 0; index < input.length(); index++) {
            char character = input.charAt(index);
            if (quote != 0) {
                if (character == quote) {
                    if (index + 1 < input.length() && input.charAt(index + 1) == quote) {
                        index++;
                    } else if (index == 0 || input.charAt(index - 1) != '\\') {
                        quote = 0;
                    }
                }
                continue;
            }
            if (character == '\'' || character == '"' || character == '`') {
                quote = character;
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (depth != 0) {
                continue;
            }
            Matcher keyword = CONSTRAINT_KEYWORD.matcher(input);
            keyword.region(index, input.length());
            if (keyword.lookingAt()) {
                return index;
            }
        }
        return -1;
    }

    private static String defaultExpression(String constraints) {
        Matcher defaultKeyword = Pattern.compile("(?is)\\bDEFAULT\\b").matcher(constraints);
        if (!defaultKeyword.find()) {
            return null;
        }
        int start = skipWhitespace(constraints, defaultKeyword.end());
        int end = constraints.length();
        int depth = 0;
        char quote = 0;
        for (int index = start; index < constraints.length(); index++) {
            char character = constraints.charAt(index);
            if (quote != 0) {
                if (character == quote) {
                    if (index + 1 < constraints.length()
                            && constraints.charAt(index + 1) == quote) {
                        index++;
                    } else if (index == 0 || constraints.charAt(index - 1) != '\\') {
                        quote = 0;
                    }
                }
                continue;
            }
            if (character == '\'' || character == '"' || character == '`') {
                quote = character;
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (depth == 0 && index > start) {
                Matcher keyword = CONSTRAINT_KEYWORD.matcher(constraints);
                keyword.region(index, constraints.length());
                if (keyword.lookingAt() && !keyword.group().equalsIgnoreCase("DEFAULT")) {
                    end = index;
                    break;
                }
            }
        }
        String value = normalizeWhitespace(constraints.substring(start, end));
        return value.isBlank() ? null : value;
    }

    private static String maskNonCode(String source) {
        char[] output = source.toCharArray();
        int index = 0;
        while (index < source.length()) {
            char character = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : 0;
            if (character == '-' && next == '-') {
                int end = source.indexOf('\n', index + 2);
                end = end < 0 ? source.length() : end;
                mask(output, index, end);
                index = end;
                continue;
            }
            if (character == '/' && next == '*') {
                int end = source.indexOf("*/", index + 2);
                end = end < 0 ? source.length() : end + 2;
                mask(output, index, end);
                index = end;
                continue;
            }
            if (character == '\'') {
                int end = skipQuoted(source, index, '\'');
                mask(output, index, end);
                index = end;
                continue;
            }
            if (character == '$') {
                String delimiter = dollarQuoteDelimiter(source, index);
                if (delimiter != null) {
                    int closing = source.indexOf(delimiter, index + delimiter.length());
                    int end = closing < 0
                            ? source.length()
                            : closing + delimiter.length();
                    mask(output, index, end);
                    index = end;
                    continue;
                }
            }
            index++;
        }
        return new String(output);
    }

    private static void mask(char[] output, int start, int end) {
        for (int index = start; index < Math.min(end, output.length); index++) {
            if (output[index] != '\n' && output[index] != '\r') {
                output[index] = ' ';
            }
        }
    }

    private static int skipQuoted(String source, int start, char quote) {
        for (int index = start + 1; index < source.length(); index++) {
            if (source.charAt(index) != quote) {
                continue;
            }
            if (index + 1 < source.length() && source.charAt(index + 1) == quote) {
                index++;
                continue;
            }
            if (source.charAt(index - 1) != '\\') {
                return index + 1;
            }
        }
        return source.length();
    }

    private static String dollarQuoteDelimiter(String source, int start) {
        int closing = source.indexOf('$', start + 1);
        if (closing < 0 || closing - start > 64) {
            return null;
        }
        String tag = source.substring(start + 1, closing);
        return tag.matches("[A-Za-z_][\\w$]*|") ? source.substring(start, closing + 1) : null;
    }

    private static int findMatchingParenthesis(String source, int open) {
        int depth = 0;
        for (int index = open; index < source.length(); index++) {
            char character = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : 0;
            if (character == '-' && next == '-') {
                int end = source.indexOf('\n', index + 2);
                index = end < 0 ? source.length() - 1 : end;
                continue;
            }
            if (character == '/' && next == '*') {
                int end = source.indexOf("*/", index + 2);
                index = end < 0 ? source.length() - 1 : end + 1;
                continue;
            }
            if (character == '\'' || character == '"' || character == '`') {
                index = skipQuoted(source, index, character) - 1;
                continue;
            }
            if (character == '[') {
                int end = source.indexOf(']', index + 1);
                index = end < 0 ? source.length() - 1 : end;
                continue;
            }
            if (character == '$') {
                String delimiter = dollarQuoteDelimiter(source, index);
                if (delimiter != null) {
                    int end = source.indexOf(delimiter, index + delimiter.length());
                    index = end < 0 ? source.length() - 1 : end + delimiter.length() - 1;
                    continue;
                }
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return -1;
    }

    private static List<Range> splitSqlList(String source, int start, int end) {
        List<Range> ranges = new ArrayList<>();
        int segmentStart = start;
        int depth = 0;
        for (int index = start; index < end; index++) {
            char character = source.charAt(index);
            char next = index + 1 < end ? source.charAt(index + 1) : 0;
            if (character == '-' && next == '-') {
                int lineEnd = source.indexOf('\n', index + 2);
                index = lineEnd < 0 || lineEnd >= end ? end - 1 : lineEnd;
                continue;
            }
            if (character == '/' && next == '*') {
                int commentEnd = source.indexOf("*/", index + 2);
                index = commentEnd < 0 || commentEnd >= end ? end - 1 : commentEnd + 1;
                continue;
            }
            if (character == '\'' || character == '"' || character == '`') {
                index = Math.min(end, skipQuoted(source, index, character)) - 1;
                continue;
            }
            if (character == '[') {
                int quotedEnd = source.indexOf(']', index + 1);
                index = quotedEnd < 0 || quotedEnd >= end ? end - 1 : quotedEnd;
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth = Math.max(0, depth - 1);
            } else if (character == ',' && depth == 0) {
                ranges.add(new Range(segmentStart, index));
                segmentStart = index + 1;
            }
        }
        ranges.add(new Range(segmentStart, end));
        return ranges;
    }

    private static int findStatementEnd(String source, int start) {
        int depth = 0;
        for (int index = start; index < source.length(); index++) {
            char character = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : 0;
            if (character == '-' && next == '-') {
                int lineEnd = source.indexOf('\n', index + 2);
                index = lineEnd < 0 ? source.length() - 1 : lineEnd;
                continue;
            }
            if (character == '/' && next == '*') {
                int commentEnd = source.indexOf("*/", index + 2);
                index = commentEnd < 0 ? source.length() - 1 : commentEnd + 1;
                continue;
            }
            if (character == '\'' || character == '"' || character == '`') {
                index = skipQuoted(source, index, character) - 1;
                continue;
            }
            if (character == '(') {
                depth++;
            } else if (character == ')') {
                depth = Math.max(0, depth - 1);
            } else if (character == ';' && depth == 0) {
                return index + 1;
            }
        }
        return source.length();
    }

    private static QualifiedIdentifier readQualifiedIdentifier(String source, int offset) {
        IdentifierToken first = readIdentifierToken(source, offset);
        if (first == null) {
            return null;
        }
        int cursor = skipWhitespace(source, first.end());
        if (cursor >= source.length() || source.charAt(cursor) != '.') {
            return new QualifiedIdentifier(null, first.value(), first.end());
        }
        IdentifierToken second = readIdentifierToken(source, cursor + 1);
        if (second == null) {
            return new QualifiedIdentifier(null, first.value(), first.end());
        }
        return new QualifiedIdentifier(first.value(), second.value(), second.end());
    }

    private static List<IdentifierToken> readIdentifierParts(
            String source,
            int offset,
            int maximum
    ) {
        List<IdentifierToken> result = new ArrayList<>();
        IdentifierToken current = readIdentifierToken(source, offset);
        while (current != null && result.size() < maximum) {
            result.add(current);
            int cursor = skipWhitespace(source, current.end());
            if (cursor >= source.length() || source.charAt(cursor) != '.') {
                break;
            }
            current = readIdentifierToken(source, cursor + 1);
        }
        return result;
    }

    private static IdentifierToken readIdentifierToken(String source, int offset) {
        int start = skipWhitespace(source, offset);
        if (start >= source.length()) {
            return null;
        }
        char opener = source.charAt(start);
        char closer = opener == '[' ? ']' : opener;
        if (opener == '"' || opener == '`' || opener == '[') {
            StringBuilder value = new StringBuilder();
            for (int index = start + 1; index < source.length(); index++) {
                char character = source.charAt(index);
                if (character == closer) {
                    if (index + 1 < source.length() && source.charAt(index + 1) == closer) {
                        value.append(closer);
                        index++;
                        continue;
                    }
                    return new IdentifierToken(value.toString(), start, index + 1);
                }
                value.append(character);
            }
            return null;
        }
        Matcher identifier = Pattern.compile("[A-Za-z_$][\\w$-]*").matcher(source);
        identifier.region(start, source.length());
        return identifier.lookingAt()
                ? new IdentifierToken(identifier.group(), start, identifier.end())
                : null;
    }

    private static List<String> parenthesizedIdentifiers(String source) {
        int open = source.indexOf('(');
        if (open < 0) {
            return List.of();
        }
        int close = findMatchingParenthesis(source, open);
        return close < 0
                ? List.of()
                : parseIdentifierList(source.substring(open + 1, close));
    }

    private static List<String> parseIdentifierList(String source) {
        List<String> result = new ArrayList<>();
        for (String item : source.split(",")) {
            IdentifierToken identifier = readIdentifierToken(item, 0);
            if (identifier != null && !identifier.value().isBlank()) {
                result.add(normalizeIdentifier(identifier.value()));
            }
        }
        return List.copyOf(result);
    }

    private static ConstraintPrefix stripConstraintPrefix(String definition) {
        Matcher matcher = CONSTRAINT_PREFIX.matcher(definition);
        if (!matcher.find()) {
            return new ConstraintPrefix(null, definition, 0);
        }
        return new ConstraintPrefix(
                normalizeIdentifier(matcher.group(1)),
                definition.substring(matcher.end()),
                matcher.end()
        );
    }

    private static Range trimRange(String source, int start, int end) {
        while (start < end && Character.isWhitespace(source.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(source.charAt(end - 1))) {
            end--;
        }
        return new Range(start, end);
    }

    private static int skipWhitespace(String source, int offset) {
        while (offset < source.length() && Character.isWhitespace(source.charAt(offset))) {
            offset++;
        }
        return offset;
    }

    private static Evidence evidence(
            SourceAnalysisContext context,
            Path file,
            String source,
            int offset,
            String excerpt
    ) {
        int line = lineOf(source, offset);
        return new Evidence(safeRelative(context, file), line, line, excerpt);
    }

    private static int lineOf(String source, int offset) {
        int line = 1;
        for (int index = 0; index < Math.min(offset, source.length()); index++) {
            if (source.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static boolean startsWithKeyword(String source, String keyword) {
        return source.matches("(?is)^" + keyword.replace(" ", "\\s+") + "\\b.*");
    }

    private static boolean startsWithAnyKeyword(String source, String... keywords) {
        for (String keyword : keywords) {
            if (startsWithKeyword(source, keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsKeyword(String source, String keyword) {
        return source.matches(
                "(?is).*\\b" + keyword.replace(" ", "\\s+") + "\\b.*"
        );
    }

    private static String normalizeWhitespace(String value) {
        return value.strip().replaceAll("\\s+", " ");
    }

    private static String normalizeIdentifier(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.strip();
        if (normalized.length() >= 2
                && ((normalized.startsWith("`") && normalized.endsWith("`"))
                || (normalized.startsWith("\"") && normalized.endsWith("\""))
                || (normalized.startsWith("[") && normalized.endsWith("]")))) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return normalized;
    }

    private static String qualifiedName(String schema, String table) {
        return schema == null || schema.isBlank() ? table : schema + "." + table;
    }

    private static String tableId(String table) {
        return "table:" + normalizeIdentifier(table).toLowerCase(Locale.ROOT);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return normalizeIdentifier(value);
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String unescapeSqlString(String value) {
        return value == null ? null : value.replace("''", "'");
    }

    private static boolean isSensitive(String column) {
        String normalized = column.toLowerCase(Locale.ROOT).replace('-', '_');
        return SENSITIVE_COLUMN_MARKERS.stream().anyMatch(normalized::contains);
    }

    private static boolean isSql(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql");
    }

    private static String readBounded(Path file, long maxBytes) throws IOException {
        if (Files.size(file) > maxBytes) {
            throw new IOException("file exceeds configured byte limit");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String safeRelative(SourceAnalysisContext context, Path file) {
        try {
            return context.relative(file);
        } catch (RuntimeException exception) {
            return file.getFileName().toString();
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        String sanitized = message
                .replaceAll("(?i)(password|passwd|secret|token|api[-_]?key)=\\S+", "$1=<redacted>")
                .replaceAll("jdbc:[^\\s]+", "jdbc:<redacted>");
        return sanitized.length() > 180 ? sanitized.substring(0, 177) + "..." : sanitized;
    }

    private static final class SchemaTimeline {
        private final List<SchemaEvent> events;

        private SchemaTimeline(List<SchemaEvent> events) {
            this.events = events;
        }

        private static SchemaTimeline from(String searchable) {
            List<SchemaEvent> events = new ArrayList<>();
            Matcher uses = USE_SCHEMA.matcher(searchable);
            while (uses.find()) {
                events.add(new SchemaEvent(uses.start(), normalizeIdentifier(uses.group(1))));
            }
            Matcher searchPaths = SEARCH_PATH.matcher(searchable);
            while (searchPaths.find()) {
                events.add(new SchemaEvent(
                        searchPaths.start(),
                        normalizeIdentifier(searchPaths.group(1))
                ));
            }
            events.sort(Comparator.comparingInt(SchemaEvent::offset));
            return new SchemaTimeline(List.copyOf(events));
        }

        private String at(int offset) {
            String value = null;
            for (SchemaEvent event : events) {
                if (event.offset() > offset) {
                    break;
                }
                value = event.schema();
            }
            return value;
        }
    }

    private static final class MutableTable {
        private final String schema;
        private final String name;
        private final Map<String, MutableColumn> columns = new LinkedHashMap<>();
        private final Map<String, MutableRelation> relations = new LinkedHashMap<>();
        private final List<Evidence> evidence = new ArrayList<>();
        private String remarks;

        private MutableTable(String schema, String name) {
            this.schema = schema;
            this.name = name;
        }

        private String qualifiedName() {
            return SqlSchemaSourceAnalyzer.qualifiedName(schema, name);
        }

        private int nextOrdinal() {
            return columns.values().stream()
                    .mapToInt(column -> column.ordinal)
                    .max()
                    .orElse(0) + 1;
        }

        private void addColumn(MutableColumn candidate) {
            String key = candidate.name.toLowerCase(Locale.ROOT);
            MutableColumn existing = columns.get(key);
            if (existing == null) {
                columns.put(key, candidate);
                return;
            }
            existing.merge(candidate);
        }

        private void removeColumn(String column) {
            columns.remove(column.toLowerCase(Locale.ROOT));
        }

        private void renameColumn(String source, String target) {
            MutableColumn column = columns.remove(source.toLowerCase(Locale.ROOT));
            if (column == null) {
                return;
            }
            column.name = target;
            columns.put(target.toLowerCase(Locale.ROOT), column);
        }

        private void markPrimaryKeys(List<String> primaryKeys) {
            for (String primaryKey : primaryKeys) {
                MutableColumn column = columns.get(primaryKey.toLowerCase(Locale.ROOT));
                if (column != null) {
                    column.primaryKey = true;
                    column.nullable = false;
                }
            }
        }

        private void setColumnRemarks(String columnName, String value) {
            MutableColumn column = columns.get(columnName.toLowerCase(Locale.ROOT));
            if (column != null && value != null && !value.isBlank()) {
                column.remarks = value;
            }
        }

        private void addRelation(MutableRelation candidate) {
            String identity = String.join(
                    "\u001f",
                    candidate.sourceTable.toLowerCase(Locale.ROOT),
                    candidate.sourceColumn.toLowerCase(Locale.ROOT),
                    candidate.targetTable.toLowerCase(Locale.ROOT),
                    candidate.targetColumn.toLowerCase(Locale.ROOT)
            );
            MutableRelation existing = relations.get(identity);
            if (existing == null) {
                relations.put(identity, candidate);
            } else {
                candidate.evidence.forEach(existing::addEvidence);
            }
        }

        private void addEvidence(Evidence value) {
            if (value != null && !evidence.contains(value)) {
                evidence.add(value);
            }
        }

        private void setRemarks(String value) {
            if (value != null && !value.isBlank()) {
                remarks = value;
            }
        }
    }

    private static final class MutableColumn {
        private String name;
        private String dataType;
        private boolean nullable;
        private boolean primaryKey;
        private int ordinal;
        private String defaultValue;
        private String remarks;
        private Evidence evidence;

        private MutableColumn(
                String name,
                String dataType,
                boolean nullable,
                boolean primaryKey,
                int ordinal,
                String defaultValue,
                String remarks,
                Evidence evidence
        ) {
            this.name = name;
            this.dataType = dataType;
            this.nullable = nullable;
            this.primaryKey = primaryKey;
            this.ordinal = ordinal;
            this.defaultValue = defaultValue;
            this.remarks = remarks;
            this.evidence = evidence;
        }

        private void merge(MutableColumn candidate) {
            if (candidate.dataType != null && !candidate.dataType.isBlank()) {
                dataType = candidate.dataType;
            }
            nullable = candidate.nullable;
            primaryKey = primaryKey || candidate.primaryKey;
            ordinal = Math.min(ordinal, candidate.ordinal);
            if (candidate.defaultValue != null) {
                defaultValue = candidate.defaultValue;
            }
            if (candidate.remarks != null && !candidate.remarks.isBlank()) {
                remarks = candidate.remarks;
            }
            evidence = candidate.evidence;
        }

        private ColumnInfo freeze() {
            return new ColumnInfo(
                    name,
                    dataType,
                    nullable,
                    primaryKey,
                    ordinal,
                    defaultValue,
                    remarks
            );
        }
    }

    private static final class MutableRelation {
        private final String sourceTable;
        private final String sourceColumn;
        private final String targetTable;
        private final String targetColumn;
        private final String constraintName;
        private final List<Evidence> evidence = new ArrayList<>();

        private MutableRelation(
                String sourceTable,
                String sourceColumn,
                String targetTable,
                String targetColumn,
                String constraintName,
                Evidence evidence
        ) {
            this.sourceTable = sourceTable;
            this.sourceColumn = sourceColumn;
            this.targetTable = targetTable;
            this.targetColumn = targetColumn;
            this.constraintName = constraintName;
            addEvidence(evidence);
        }

        private void addEvidence(Evidence value) {
            if (value != null && !evidence.contains(value)) {
                evidence.add(value);
            }
        }

        private RelationInfo freeze() {
            return new RelationInfo(
                    sourceTable,
                    sourceColumn,
                    targetTable,
                    targetColumn,
                    FOREIGN_KEY,
                    SCHEMA_DDL,
                    1,
                    List.copyOf(evidence),
                    constraintName
            );
        }
    }

    private record SchemaEvent(int offset, String schema) {
    }

    private record ParseResult(int recognizedStatements, int incompleteStatements) {
    }

    private record MaterializedSchema(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables
    ) {
    }

    private record Range(int start, int end) {
    }

    private record IdentifierToken(String value, int start, int end) {
    }

    private record QualifiedIdentifier(String schema, String name, int end) {
    }

    private record ConstraintPrefix(String name, String rest, int restOffset) {
    }

    private record ParsedColumn(MutableColumn column, InlineReference reference) {
    }

    private record InlineReference(
            String sourceColumn,
            QualifiedIdentifier target,
            String targetColumn,
            Evidence evidence
    ) {
    }
}
