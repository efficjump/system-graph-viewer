package io.systemgraph.viewer.analyzer.impl;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceScope;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.DECLARED_SOURCE;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.SQL_JOIN_INFERENCE;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.SQL_PARSE;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.DECLARES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.SQL_JOIN;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/**
 * Parses MyBatis XML mappers and SQL annotations without requiring the application classpath.
 *
 * <p>The XML reader is XXE-safe and preserves source locations for evidence. SQL parsing recognizes
 * read/write access independently from inferred joins, so an inferred ER relation is never
 * presented as a declared database foreign key.</p>
 */
@Component
public final class MyBatisSourceAnalyzer implements SourceAnalyzer {
    private static final String ID = "mybatis-source";
    private static final Set<String> STATEMENT_TAGS =
            Set.of("select", "insert", "update", "delete");
    private static final Pattern PACKAGE = Pattern.compile("\\bpackage\\s+([\\w.]+)\\s*;");
    private static final Pattern TYPE = Pattern.compile("\\b(?:interface|class)\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern SQL_ANNOTATION = Pattern.compile(
            "@(Select|Insert|Update|Delete)\\s*\\((.*?)\\)\\s*"
                    + "(?:@[\\w.$]+(?:\\([^)]*\\))?\\s*)*"
                    + "(?:(?:public|protected|private|default|abstract|static)\\s+)*"
                    + "[\\w.$<>?,\\[\\]\\s]+?\\s+([A-Za-z_$][\\w$]*)\\s*\\(",
            Pattern.DOTALL);
    private static final Pattern PROVIDER_ANNOTATION = Pattern.compile(
            "@(Select|Insert|Update|Delete)Provider\\b");
    private static final Pattern JAVA_STRING = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final String IDENTIFIER =
            "(?:`[^`]+`|[A-Za-z_][\\w$]*)(?:\\s*\\.\\s*(?:`[^`]+`|[A-Za-z_][\\w$]*))?";
    private static final Pattern READ_TABLE = Pattern.compile(
            "(?i)\\b(?:FROM|JOIN)\\s+(" + IDENTIFIER + ")");
    private static final Pattern INSERT_TABLE = Pattern.compile(
            "(?i)\\bINSERT\\s+(?:IGNORE\\s+)?INTO\\s+(" + IDENTIFIER + ")");
    private static final Pattern UPDATE_TABLE = Pattern.compile(
            "(?i)\\bUPDATE\\s+(" + IDENTIFIER + ")");
    private static final Pattern DELETE_TABLE = Pattern.compile(
            "(?i)\\bDELETE\\s+FROM\\s+(" + IDENTIFIER + ")");
    private static final Pattern MERGE_TABLE = Pattern.compile(
            "(?i)\\bMERGE\\s+INTO\\s+(" + IDENTIFIER + ")");
    private static final Pattern TABLE_ALIAS = Pattern.compile(
            "(?i)\\b(FROM|JOIN)\\s+(" + IDENTIFIER + ")"
                    + "(?:\\s+(?:AS\\s+)?([A-Za-z_][\\w$]*))?");
    private static final Pattern JOIN_COLUMNS = Pattern.compile(
            "(?i)([A-Za-z_][\\w$]*)\\s*\\.\\s*(`?[^\\s.=]+`?)\\s*=\\s*"
                    + "([A-Za-z_][\\w$]*)\\s*\\.\\s*(`?[^\\s.=]+`?)");
    private static final Pattern CTE_NAME = Pattern.compile(
            "(?i)(?:^WITH\\s+(?:RECURSIVE\\s+)?|\\)\\s*,\\s*)"
                    + "(" + IDENTIFIER + ")(?:\\s*\\([^)]*\\))?\\s+AS\\s*\\("
    );

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "MyBatis",
                "2.0.0",
                AnalyzerCategory.ORM,
                Set.of(
                        "mybatis-xml", "mybatis-annotations", "sql-table-access",
                        "sql-join-inference", "source-evidence"
                ),
                false,
                0,
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "resolveIncludes", Map.of("type", "boolean", "default", true),
                                "dialect", Map.of("type", "string", "default", "mariadb")
                        )
                )
        );
    }

    @Override
    public boolean accepts(Path file) {
        return isXml(file) || isJava(file);
    }

    @Override
    public Detection detect(SourceAnalysisContext context) {
        int signals = 0;
        int inspected = 0;
        for (Path file : context.files()) {
            if ((!isXml(file) && !isJava(file)) || inspected >= 100) {
                continue;
            }
            inspected++;
            try {
                String source = readBounded(file, context.maxFileBytes());
                if ((isXml(file) && source.contains("<mapper"))
                        || source.contains("@Mapper")
                        || source.matches("(?s).*@(Select|Insert|Update|Delete)\\s*\\(.*")) {
                    signals++;
                }
            } catch (IOException ignored) {
                // Full analysis reports the skipped path.
            }
        }
        boolean detected = signals > 0;
        return new Detection(
                detected,
                detected ? Math.min(0.99, 0.75 + Math.min(signals, 6) * 0.04) : 0,
                detected ? signals + " MyBatis source signal(s)" : "No MyBatis mapper signals"
        );
    }

    @Override
    public AnalysisContribution analyze(SourceAnalysisContext context) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        Map<String, MutableTable> tables = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        int analyzed = 0;
        int statements = 0;

        for (Path file : context.files()) {
            if (analyzed >= context.maxFiles()) break;
            try {
                if (isXml(file)) {
                    String xml = readBounded(file, context.maxFileBytes());
                    if (!xml.contains("<mapper")) continue;
                    analyzed++;
                    List<SqlStatement> parsed = parseXml(context, file, xml, diagnostics);
                    for (SqlStatement statement : parsed) {
                        addStatement(context, statement, nodes, edges, tables, diagnostics);
                        statements++;
                    }
                    analyzedFiles.add(context.relative(file));
                } else if (isJava(file)) {
                    String java = readBounded(file, context.maxFileBytes());
                    if (!containsMyBatisAnnotation(java)) continue;
                    analyzed++;
                    List<SqlStatement> parsed = parseAnnotations(context, file, java, diagnostics);
                    for (SqlStatement statement : parsed) {
                        addStatement(context, statement, nodes, edges, tables, diagnostics);
                        statements++;
                    }
                    analyzedFiles.add(context.relative(file));
                }
            } catch (IOException | RuntimeException ex) {
                String relative = safeRelative(context, file);
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "MYBATIS_SOURCE_SKIPPED",
                        "Could not analyze mapper " + relative + ": " + safeMessage(ex),
                        ID,
                        new Evidence(relative, null, null, null)
                ));
            }
        }

        if (analyzed >= context.maxFiles()) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.WARNING,
                    "SOURCE_FILE_LIMIT_REACHED",
                    "MyBatis analysis stopped at the configured file limit (" + context.maxFiles() + ")",
                    ID,
                    null
            ));
        }
        return new AnalysisContribution(
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                tables.values().stream().map(MutableTable::freeze).toList(),
                diagnostics,
                analyzedFiles,
                statements
        );
    }

    private static List<SqlStatement> parseXml(
            SourceAnalysisContext context,
            Path file,
            String xml,
            List<Diagnostic> diagnostics
    ) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            var builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            Document document = builder.parse(new InputSource(new StringReader(xml)));
            Element mapper = document.getDocumentElement();
            String namespace = mapper == null ? "" : defaultString(mapper.getAttribute("namespace"));
            if (namespace.isBlank()) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "MYBATIS_NAMESPACE_MISSING",
                        "Mapper namespace is missing; statement ownership cannot be linked precisely",
                        ID,
                        new Evidence(safeRelative(context, file), 1, 1, "<mapper>")
                ));
            }
            if (mapper == null) {
                return List.of();
            }

            Map<String, Element> fragments = new LinkedHashMap<>();
            List<Element> statements = new ArrayList<>();
            NodeList children = mapper.getChildNodes();
            for (int index = 0; index < children.getLength(); index++) {
                Node child = children.item(index);
                if (!(child instanceof Element element)) {
                    continue;
                }
                String tag = element.getTagName().toLowerCase(Locale.ROOT);
                if ("sql".equals(tag) && !element.getAttribute("id").isBlank()) {
                    fragments.put(element.getAttribute("id"), element);
                } else if (STATEMENT_TAGS.contains(tag)) {
                    statements.add(element);
                }
            }

            List<SqlStatement> parsed = new ArrayList<>();
            for (Element statement : statements) {
                String tag = statement.getTagName().toLowerCase(Locale.ROOT);
                int line = elementLine(xml, tag, statement.getAttribute("id"));
                String statementId = statement.getAttribute("id").isBlank()
                        ? tag + "-at-line-" + line
                        : statement.getAttribute("id");
                List<IncludeIssue> includeIssues = new ArrayList<>();
                String sql = renderSql(
                        statement,
                        fragments,
                        namespace,
                        Map.of(),
                        new LinkedHashSet<>(),
                        includeIssues
                );
                for (IncludeIssue issue : includeIssues) {
                    int issueLine = includeLine(xml, issue.refId());
                    diagnostics.add(new Diagnostic(
                            DiagnosticSeverity.INFO,
                            "MYBATIS_INCLUDE_UNRESOLVED",
                            "SQL fragment '" + issue.refId() + "' could not be resolved statically: "
                                    + issue.reason(),
                            ID,
                            new Evidence(
                                    safeRelative(context, file),
                                    issueLine,
                                    issueLine,
                                    "<include refid=\"" + issue.refId() + "\">"
                            )
                    ));
                }
                parsed.add(new SqlStatement(
                        namespace,
                        statementId,
                        tag,
                        sql,
                        lineEvidence(context, file, xml, line),
                        context.scope(file)
                ));
            }
            return List.copyOf(parsed);
        } catch (Exception ex) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.WARNING,
                    "MYBATIS_XML_INVALID",
                    "Mapper XML could not be parsed securely: " + safeMessage(ex),
                    ID,
                    new Evidence(safeRelative(context, file), null, null, null)
            ));
            return List.of();
        }
    }

    private static String renderSql(
            Node parent,
            Map<String, Element> fragments,
            String namespace,
            Map<String, String> variables,
            Set<String> includeStack,
            List<IncludeIssue> issues
    ) {
        StringBuilder result = new StringBuilder();
        NodeList children = parent.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node child = children.item(index);
            if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                result.append(substituteVariables(child.getNodeValue(), variables));
                continue;
            }
            if (!(child instanceof Element element)) {
                continue;
            }
            String tag = element.getTagName().toLowerCase(Locale.ROOT);
            if ("include".equals(tag)) {
                String rawRefId = substituteVariables(element.getAttribute("refid"), variables);
                if (rawRefId.contains("${")) {
                    issues.add(new IncludeIssue(rawRefId, "the refid is dynamic"));
                    result.append(" ${unresolvedInclude} ");
                    continue;
                }
                String localRefId = localFragmentId(namespace, rawRefId);
                Element fragment = localRefId == null ? null : fragments.get(localRefId);
                if (fragment == null) {
                    issues.add(new IncludeIssue(rawRefId, "the fragment is missing or belongs to another namespace"));
                    result.append(" ${unresolvedInclude} ");
                    continue;
                }
                if (!includeStack.add(localRefId)) {
                    issues.add(new IncludeIssue(rawRefId, "the include chain is cyclic"));
                    result.append(" ${unresolvedInclude} ");
                    continue;
                }
                Map<String, String> includeVariables = new LinkedHashMap<>(variables);
                NodeList properties = element.getChildNodes();
                for (int propertyIndex = 0; propertyIndex < properties.getLength(); propertyIndex++) {
                    Node propertyNode = properties.item(propertyIndex);
                    if (propertyNode instanceof Element property
                            && "property".equalsIgnoreCase(property.getTagName())) {
                        String name = property.getAttribute("name");
                        if (!name.isBlank()) {
                            includeVariables.put(
                                    name,
                                    substituteVariables(property.getAttribute("value"), variables)
                            );
                        }
                    }
                }
                result.append(renderSql(
                        fragment,
                        fragments,
                        namespace,
                        Map.copyOf(includeVariables),
                        includeStack,
                        issues
                ));
                includeStack.remove(localRefId);
                continue;
            }
            if (Set.of("if", "choose", "when", "otherwise", "foreach", "where", "set", "trim")
                    .contains(tag)) {
                result.append(" <").append(tag).append("> ");
            }
            result.append(renderSql(element, fragments, namespace, variables, includeStack, issues));
        }
        return result.toString();
    }

    private static String localFragmentId(String namespace, String refId) {
        int separator = refId.lastIndexOf('.');
        if (separator < 0) {
            return refId;
        }
        String owner = refId.substring(0, separator);
        return owner.equals(namespace) ? refId.substring(separator + 1) : null;
    }

    private static String substituteVariables(String value, Map<String, String> variables) {
        String result = value == null ? "" : value;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }

    private static int elementLine(String xml, String tag, String id) {
        Pattern pattern = Pattern.compile(
                "(?is)<\\s*" + Pattern.quote(tag) + "\\b[^>]*\\bid\\s*=\\s*([\"'])"
                        + Pattern.quote(id) + "\\1"
        );
        Matcher matcher = pattern.matcher(xml);
        return lineOf(xml, matcher.find() ? matcher.start() : 0);
    }

    private static int includeLine(String xml, String refId) {
        int offset = xml.indexOf(refId);
        return lineOf(xml, Math.max(0, offset));
    }

    private static String defaultString(String value) {
        return value == null ? "" : value;
    }

    private static List<SqlStatement> parseAnnotations(
            SourceAnalysisContext context,
            Path file,
            String source,
            List<Diagnostic> diagnostics
    ) {
        String packageName = firstGroup(PACKAGE, source, "");
        String typeName = firstGroup(TYPE, source, fileBaseName(file));
        String namespace = packageName.isBlank() ? typeName : packageName + "." + typeName;
        List<SqlStatement> statements = new ArrayList<>();
        Matcher matcher = SQL_ANNOTATION.matcher(stripComments(source));
        while (matcher.find()) {
            String command = matcher.group(1).toLowerCase(Locale.ROOT);
            String sql = concatenateJavaStrings(matcher.group(2));
            String method = matcher.group(3);
            int line = lineOf(source, matcher.start());
            Evidence evidence = lineEvidence(context, file, source, line);
            if (sql.isBlank()) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "MYBATIS_ANNOTATION_SQL_UNRESOLVED",
                        "The SQL annotation on " + namespace + "#" + method
                                + " does not contain a statically readable string",
                        ID,
                        evidence
                ));
                continue;
            }
            statements.add(new SqlStatement(
                    namespace,
                    method,
                    command,
                    sql,
                    evidence,
                    context.scope(file)
            ));
        }
        Matcher provider = PROVIDER_ANNOTATION.matcher(source);
        while (provider.find()) {
            int line = lineOf(source, provider.start());
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.INFO,
                    "MYBATIS_PROVIDER_DYNAMIC_SQL",
                    provider.group(1) + "Provider SQL requires runtime inspection; static coverage is partial",
                    ID,
                    lineEvidence(context, file, source, line)
            ));
        }
        return statements;
    }

    private static void addStatement(
            SourceAnalysisContext context,
            SqlStatement statement,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            Map<String, MutableTable> tables,
            List<Diagnostic> diagnostics
    ) {
        String namespace = statement.namespace().isBlank() ? "unknown-mapper" : statement.namespace();
        String scopeKey = statement.scope().key();
        String mapperId = "component:" + scopeKey + ":" + namespace;
        String methodId = "method-binding:" + scopeKey + ":" + namespace + "#" + statement.id();
        String sqlId = "sql:" + scopeKey + ":" + namespace + "#" + statement.id();
        String bindingKey = scopeKey + ":" + namespace + "#" + statement.id();
        SqlAccess access = analyzeSql(statement.sql(), statement.command());

        nodes.putIfAbsent(mapperId, new GraphNode(
                mapperId, MAPPER, simpleName(namespace), namespace,
                Map.of(
                        "framework", "mybatis",
                        "module", statement.scope().modulePath(),
                        "sourceSet", statement.scope().sourceSet(),
                        "scopeKey", scopeKey,
                        "declaration", true
                ), List.of(statement.evidence())
        ));
        nodes.putIfAbsent(methodId, new GraphNode(
                methodId, METHOD, statement.id(), namespace + "#" + statement.id(),
                Map.of(
                        "ownerType", MAPPER,
                        "ownerFqcn", namespace,
                        "methodName", statement.id(),
                        "bindingKey", bindingKey,
                        "module", statement.scope().modulePath(),
                        "sourceSet", statement.scope().sourceSet(),
                        "scopeKey", scopeKey,
                        "bindingOnly", true,
                        "declaration", false
                ), List.of(statement.evidence())
        ));
        nodes.putIfAbsent(sqlId, new GraphNode(
                sqlId, SQL_STATEMENT, statement.id(), namespace + "#" + statement.id(),
                Map.of(
                        "command", access.command().toUpperCase(Locale.ROOT),
                        "declaredCommand", statement.command().toUpperCase(Locale.ROOT),
                        "dynamic", hasDynamicSql(statement.sql()),
                        "module", statement.scope().modulePath(),
                        "sourceSet", statement.scope().sourceSet(),
                        "scopeKey", scopeKey
                ),
                List.of(statement.evidence())
        ));
        putEdge(edges, mapperId, methodId, DECLARES, DECLARED_SOURCE, 1,
                List.of(statement.evidence()), Map.of());
        putEdge(edges, methodId, sqlId, EXECUTES, DECLARED_SOURCE, 1,
                List.of(statement.evidence()), Map.of("framework", "mybatis"));

        for (String table : access.readTables()) {
            addTableAccess(table, READS, statement, access.command(), sqlId, nodes, edges, tables);
        }
        for (String table : access.writeTables()) {
            addTableAccess(table, WRITES, statement, access.command(), sqlId, nodes, edges, tables);
        }
        for (JoinRelation join : access.joins()) {
            MutableTable source = tables.computeIfAbsent(join.leftTable(), MutableTable::new);
            tables.computeIfAbsent(join.rightTable(), MutableTable::new);
            RelationInfo relation = new RelationInfo(
                    join.leftTable(),
                    join.leftColumn(),
                    join.rightTable(),
                    join.rightColumn(),
                    SQL_JOIN,
                    SQL_JOIN_INFERENCE,
                    join.columnsResolved() ? 0.84 : 0.7,
                    List.of(statement.evidence())
            );
            source.relations.add(relation);
            String leftId = tableId(join.leftTable());
            String rightId = tableId(join.rightTable());
            nodes.putIfAbsent(leftId, tableNode(join.leftTable(), statement.evidence()));
            nodes.putIfAbsent(rightId, tableNode(join.rightTable(), statement.evidence()));
            putEdge(edges, leftId, rightId, SQL_JOIN, SQL_JOIN_INFERENCE,
                    join.columnsResolved() ? 0.84 : 0.7,
                    List.of(statement.evidence()),
                    compactAttributes(join));
        }
        if (access.readTables().isEmpty() && access.writeTables().isEmpty()) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.INFO,
                    access.dynamicIdentifier() ? "SQL_TABLE_DYNAMIC" : "SQL_TABLE_UNRESOLVED",
                    access.dynamicIdentifier()
                            ? "The table identifier for " + namespace + "#" + statement.id()
                            + " is supplied dynamically and was not represented as a physical table"
                            : "No static table identifier was found for " + namespace + "#" + statement.id(),
                    ID,
                    statement.evidence()
            ));
        }
        if (hasDynamicSql(statement.sql())) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.INFO,
                    "MYBATIS_DYNAMIC_SQL",
                    "Dynamic MyBatis SQL may produce additional table access paths for "
                            + namespace + "#" + statement.id(),
                    ID,
                    statement.evidence()
            ));
        }
    }

    private static void addTableAccess(
            String table,
            String accessType,
            SqlStatement statement,
            String effectiveCommand,
            String sqlId,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            Map<String, MutableTable> tables
    ) {
        tables.computeIfAbsent(table, MutableTable::new);
        String id = tableId(table);
        nodes.putIfAbsent(id, tableNode(table, statement.evidence()));
        putEdge(edges, sqlId, id, accessType, SQL_PARSE,
                hasDynamicSql(statement.sql()) ? 0.83 : 0.96,
                List.of(statement.evidence()),
                Map.of(
                        "command", effectiveCommand.toUpperCase(Locale.ROOT),
                        "declaredCommand", statement.command().toUpperCase(Locale.ROOT)
                ));
    }

    private static SqlAccess analyzeSql(String rawSql, String command) {
        String sql = normalizeSql(rawSql);
        Set<String> reads = new LinkedHashSet<>();
        Set<String> writes = new LinkedHashSet<>();
        Set<String> cteNames = collectCteNames(sql);
        collectReadTables(sql, reads);
        reads.removeAll(cteNames);

        String declaredCommand = command == null ? "" : command.toLowerCase(Locale.ROOT);
        WriteTarget writeTarget = firstWriteTarget(sql);
        if (writeTarget != null && !isDynamicIdentifier(writeTarget.table())) {
            writes.add(writeTarget.table());
        }
        String effectiveCommand = writeTarget == null ? declaredCommand : writeTarget.command();
        if ("delete".equals(effectiveCommand)) {
            writes.forEach(reads::remove);
        }
        List<JoinRelation> joins = inferJoins(sql, cteNames);
        return new SqlAccess(
                Set.copyOf(reads),
                Set.copyOf(writes),
                joins,
                effectiveCommand,
                rawSql.contains("${")
        );
    }

    private static WriteTarget firstWriteTarget(String sql) {
        List<WriteTarget> candidates = new ArrayList<>();
        collectWriteTarget(candidates, "insert", INSERT_TABLE, sql);
        collectWriteTarget(candidates, "update", UPDATE_TABLE, sql);
        collectWriteTarget(candidates, "delete", DELETE_TABLE, sql);
        collectWriteTarget(candidates, "merge", MERGE_TABLE, sql);
        return candidates.stream()
                .min(java.util.Comparator.comparingInt(WriteTarget::offset))
                .orElse(null);
    }

    private static void collectWriteTarget(
            List<WriteTarget> candidates,
            String command,
            Pattern pattern,
            String sql
    ) {
        Matcher matcher = pattern.matcher(sql);
        if (matcher.find()) {
            candidates.add(new WriteTarget(
                    command,
                    normalizeIdentifier(matcher.group(1)),
                    matcher.start()
            ));
        }
    }

    private static List<JoinRelation> inferJoins(String sql, Set<String> cteNames) {
        List<TableOccurrence> occurrences = new ArrayList<>();
        Map<String, String> aliasToTable = new HashMap<>();
        Matcher matcher = TABLE_ALIAS.matcher(sql);
        while (matcher.find()) {
            String keyword = matcher.group(1).toUpperCase(Locale.ROOT);
            String table = normalizeIdentifier(matcher.group(2));
            if (isDynamicIdentifier(table)
                    || cteNames.contains(table)
                    || followedByOpeningParenthesis(sql, matcher.end(2))) {
                continue;
            }
            String alias = matcher.group(3);
            if (isSqlKeyword(alias)) alias = null;
            String effectiveAlias = alias == null ? simpleName(table) : alias;
            aliasToTable.put(effectiveAlias.toLowerCase(Locale.ROOT), table);
            occurrences.add(new TableOccurrence(keyword, table, matcher.start()));
        }
        List<JoinRelation> joins = new ArrayList<>();
        if (occurrences.size() < 2) return joins;

        String base = occurrences.getFirst().table();
        for (int i = 1; i < occurrences.size(); i++) {
            TableOccurrence occurrence = occurrences.get(i);
            if (!"JOIN".equals(occurrence.keyword())) continue;
            String leftTable = base;
            String rightTable = occurrence.table();
            String leftColumn = null;
            String rightColumn = null;

            int segmentStart = occurrence.offset();
            int segmentEnd = i + 1 < occurrences.size() ? occurrences.get(i + 1).offset() : sql.length();
            String segment = sql.substring(segmentStart, segmentEnd);
            Matcher columns = JOIN_COLUMNS.matcher(segment);
            if (columns.find()) {
                String firstTable = aliasToTable.get(columns.group(1).toLowerCase(Locale.ROOT));
                String secondTable = aliasToTable.get(columns.group(3).toLowerCase(Locale.ROOT));
                if (firstTable != null && secondTable != null) {
                    leftTable = firstTable;
                    rightTable = secondTable;
                    leftColumn = normalizeIdentifier(columns.group(2));
                    rightColumn = normalizeIdentifier(columns.group(4));
                }
            }
            if (!leftTable.equals(rightTable)) {
                joins.add(new JoinRelation(leftTable, leftColumn, rightTable, rightColumn));
            }
        }
        return joins;
    }

    private static void collectReadTables(String sql, Set<String> target) {
        Matcher matcher = READ_TABLE.matcher(sql);
        while (matcher.find()) {
            if (followedByOpeningParenthesis(sql, matcher.end(1))) {
                continue;
            }
            String table = normalizeIdentifier(matcher.group(1));
            if (!table.isBlank() && !isDynamicIdentifier(table)) {
                target.add(table);
            }
        }
    }

    private static Set<String> collectCteNames(String sql) {
        if (!sql.matches("(?is)^WITH\\b.*")) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = CTE_NAME.matcher(sql);
        while (matcher.find()) {
            names.add(normalizeIdentifier(matcher.group(1)));
        }
        return Set.copyOf(names);
    }

    private static boolean followedByOpeningParenthesis(String sql, int offset) {
        while (offset < sql.length() && Character.isWhitespace(sql.charAt(offset))) {
            offset++;
        }
        return offset < sql.length() && sql.charAt(offset) == '(';
    }

    private static String normalizeSql(String sql) {
        return sql
                .replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("(?m)--.*$", " ")
                .replaceAll("(?s)<[^>]+>", " ")
                .replaceAll("#\\{[^}]+}", "?")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static boolean isDynamicIdentifier(String identifier) {
        return identifier == null
                || identifier.contains("${")
                || identifier.contains("__dynamic_identifier__");
    }

    private static String normalizeIdentifier(String identifier) {
        return identifier.replace("`", "").replaceAll("\\s+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static boolean hasDynamicSql(String sql) {
        return sql.contains("${") || sql.matches("(?s).*<(if|choose|when|foreach|trim|where|set)\\b.*");
    }

    private static Map<String, Object> compactAttributes(JoinRelation join) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (join.leftColumn() != null) attributes.put("sourceColumn", join.leftColumn());
        if (join.rightColumn() != null) attributes.put("targetColumn", join.rightColumn());
        attributes.put("declaredForeignKey", false);
        return Map.copyOf(attributes);
    }

    private static GraphNode tableNode(String table, Evidence evidence) {
        return new GraphNode(
                tableId(table),
                TABLE,
                simpleName(table),
                table,
                Map.of("source", "sql", "schemaQualified", table.contains(".")),
                List.of(evidence)
        );
    }

    private static void putEdge(
            Map<String, GraphEdge> edges,
            String source,
            String target,
            String type,
            String derivation,
            double confidence,
            List<Evidence> evidence,
            Map<String, Object> attributes
    ) {
        String id = "edge:" + type + ":" + source + "->" + target;
        edges.putIfAbsent(id, new GraphEdge(
                id, source, target, type, derivation, confidence, evidence, attributes
        ));
    }

    private static String tableId(String table) {
        return "table:" + normalizeIdentifier(table);
    }

    private static boolean containsMyBatisAnnotation(String source) {
        return source.contains("@Select") || source.contains("@Insert")
                || source.contains("@Update") || source.contains("@Delete")
                || source.contains("@Mapper");
    }

    private static boolean isXml(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xml");
    }

    private static boolean isJava(Path path) {
        return path.getFileName().toString().endsWith(".java");
    }

    private static String readBounded(Path file, long maxBytes) throws IOException {
        if (Files.size(file) > maxBytes) {
            throw new IOException("file exceeds configured byte limit");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String concatenateJavaStrings(String expression) {
        StringBuilder sql = new StringBuilder();
        Matcher matcher = JAVA_STRING.matcher(expression);
        while (matcher.find()) {
            if (!sql.isEmpty()) sql.append(' ');
            sql.append(unescapeJava(matcher.group(1)));
        }
        return sql.toString();
    }

    private static String unescapeJava(String value) {
        return value
                .replace("\\n", " ")
                .replace("\\r", " ")
                .replace("\\t", " ")
                .replace("\\\"", "\"")
                .replace("\\'", "'")
                .replace("\\\\", "\\");
    }

    private static Evidence lineEvidence(
            SourceAnalysisContext context, Path file, String source, int line
    ) {
        String[] lines = source.split("\\R", -1);
        String excerpt = line > 0 && line <= lines.length ? lines[line - 1].strip() : null;
        return new Evidence(
                safeRelative(context, file),
                line,
                line,
                sanitizeExcerpt(excerpt)
        );
    }

    private static String sanitizeExcerpt(String excerpt) {
        if (excerpt == null) return null;
        return excerpt
                .replaceAll("(?i)(password|passwd|secret|token|api[-_]?key)\\s*[=:]\\s*[^,;\\s]+",
                        "$1=<redacted>");
    }

    private static int lineOf(String source, int offset) {
        if (offset < 0) return 1;
        int line = 1;
        for (int i = 0; i < Math.min(offset, source.length()); i++) {
            if (source.charAt(i) == '\n') line++;
        }
        return line;
    }

    private static String firstGroup(Pattern pattern, String source, String fallback) {
        Matcher matcher = pattern.matcher(source);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    private static String stripComments(String source) {
        return source
                .replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("(?m)//.*$", " ");
    }

    private static String safeRelative(SourceAnalysisContext context, Path file) {
        try {
            return context.relative(file);
        } catch (RuntimeException ex) {
            return file.getFileName().toString();
        }
    }

    private static String safeMessage(Exception ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) return ex.getClass().getSimpleName();
        message = message
                .replaceAll("(?i)(password|passwd|secret|token|api[-_]?key)=\\S+", "$1=<redacted>")
                .replaceAll("jdbc:[^\\s]+", "jdbc:<redacted>");
        return message.length() > 180 ? message.substring(0, 177) + "..." : message;
    }

    private static String simpleName(String value) {
        int dot = value.lastIndexOf('.');
        return dot < 0 ? value : value.substring(dot + 1);
    }

    private static String fileBaseName(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static boolean isSqlKeyword(String value) {
        if (value == null) return false;
        return Set.of("on", "where", "join", "left", "right", "inner", "outer", "cross",
                        "full", "group", "order", "limit", "set", "values", "using", "for",
                        "union", "having", "window", "connect", "start", "returning",
                        "offset", "fetch", "into")
                .contains(value.toLowerCase(Locale.ROOT));
    }

    private static final class MutableTable {
        private final String qualifiedName;
        private final List<RelationInfo> relations = new ArrayList<>();

        private MutableTable(String qualifiedName) {
            this.qualifiedName = qualifiedName;
        }

        private TableInfo freeze() {
            int dot = qualifiedName.lastIndexOf('.');
            String schema = dot < 0 ? null : qualifiedName.substring(0, dot);
            String name = dot < 0 ? qualifiedName : qualifiedName.substring(dot + 1);
            return new TableInfo(schema, name, "TABLE", null, List.of(), List.copyOf(relations));
        }
    }

    private record SqlStatement(
            String namespace,
            String id,
            String command,
            String sql,
            Evidence evidence,
            SourceScope scope
    ) {
    }

    private record SqlAccess(
            Set<String> readTables,
            Set<String> writeTables,
            List<JoinRelation> joins,
            String command,
            boolean dynamicIdentifier
    ) {
    }

    private record WriteTarget(String command, String table, int offset) {
    }

    private record IncludeIssue(String refId, String reason) {
    }

    private record TableOccurrence(String keyword, String table, int offset) {
    }

    private record JoinRelation(
            String leftTable,
            String leftColumn,
            String rightTable,
            String rightColumn
    ) {
        private boolean columnsResolved() {
            return leftColumn != null && rightColumn != null;
        }
    }
}
