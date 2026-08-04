package io.systemgraph.viewer.analyzer.impl;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.VoidType;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceScope;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.springframework.stereotype.Component;

import java.io.IOException;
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
import java.util.Optional;
import java.util.Set;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.STATIC_ANALYSIS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/** Connects Spring Data repository calls to their JPA entity tables. */
@Component
public final class JpaSourceAnalyzer implements SourceAnalyzer {
    private static final String ID = "spring-data-jpa-source";
    private static final Set<String> REPOSITORY_TYPES = Set.of(
            "Repository", "CrudRepository", "ListCrudRepository", "JpaRepository",
            "PagingAndSortingRepository", "ListPagingAndSortingRepository"
    );
    private static final Set<String> JAVA_LANG_TYPES = Set.of(
            "Boolean", "Byte", "Character", "Class", "Double", "Enum", "Exception",
            "Float", "Integer", "Iterable", "Long", "Number", "Object", "Record",
            "RuntimeException", "Short", "String", "StringBuilder", "Throwable", "Void"
    );

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "Spring Data JPA",
                "1.1.0",
                AnalyzerCategory.ORM,
                Set.of("jpa-entities", "spring-data-repositories", "table-lineage", "java-ast"),
                false,
                0,
                Map.of("type", "object", "properties", Map.of())
        );
    }

    @Override
    public boolean accepts(Path file) {
        return isJava(file);
    }

    @Override
    public Detection detect(SourceAnalysisContext context) {
        JavaParser parser = parser();
        int inspected = 0;
        int signals = 0;
        for (Path file : context.files()) {
            if (!isJava(file) || inspected++ >= 120) continue;
            try {
                ParseResult<CompilationUnit> result = parser.parse(readBounded(file, context.maxFileBytes()));
                if (result.getResult().map(JpaSourceAnalyzer::hasJpaSignal).orElse(false)) {
                    signals++;
                }
            } catch (IOException | RuntimeException ignored) {
                // The analysis pass records parse and read failures.
            }
        }
        boolean detected = signals > 0;
        return new Detection(
                detected,
                detected ? Math.min(0.99, 0.76 + Math.min(signals, 8) * 0.025) : 0,
                detected ? signals + " JPA AST signal(s)" : "No JPA AST signals"
        );
    }

    @Override
    public AnalysisContribution analyze(SourceAnalysisContext context) {
        JavaParser parser = parser();
        List<JavaUnit> units = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        int analyzed = 0;
        for (Path file : context.files()) {
            if (!isJava(file) || analyzed++ >= context.maxFiles()) continue;
            String relative = safeRelative(context, file);
            try {
                String source = readBounded(file, context.maxFileBytes());
                ParseResult<CompilationUnit> parsed = parser.parse(source);
                if (parsed.getResult().isEmpty()) {
                    diagnostics.add(new Diagnostic(
                            DiagnosticSeverity.WARNING,
                            "JPA_JAVA_PARSE_SKIPPED",
                            "Could not parse Java source for JPA lineage: " + relative,
                            ID,
                            new Evidence(relative, null, null, null, "java-ast")
                    ));
                    continue;
                }
                CompilationUnit compilationUnit = parsed.getResult().orElseThrow();
                String packageName = compilationUnit.getPackageDeclaration()
                        .map(value -> value.getNameAsString()).orElse("");
                Map<String, String> imports = imports(compilationUnit);
                List<String> lines = source.lines().toList();
                for (TypeDeclaration<?> type : compilationUnit.getTypes()) {
                    String name = type.getNameAsString();
                    units.add(new JavaUnit(
                            file,
                            lines,
                            type,
                            packageName,
                            name,
                            packageName.isBlank() ? name : packageName + "." + name,
                            imports,
                            context.scope(file)
                    ));
                }
                analyzedFiles.add(relative);
            } catch (IOException | RuntimeException exception) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "JPA_SOURCE_SKIPPED",
                        "Could not analyze JPA source " + relative + ": " + safeMessage(exception),
                        ID,
                        new Evidence(relative, null, null, null, "java-ast")
                ));
            }
        }

        Map<String, List<JavaUnit>> bySimpleName = new HashMap<>();
        units.forEach(unit -> bySimpleName
                .computeIfAbsent(unit.className(), ignored -> new ArrayList<>())
                .add(unit));

        Map<String, EntityModel> entities = new LinkedHashMap<>();
        for (JavaUnit unit : units) {
            if (!hasAnnotation(unit.type(), "Entity")) continue;
            TableName tableName = tableName(unit);
            Evidence evidence = evidence(context, unit, unit.type());
            List<ColumnInfo> columns = entityColumns(unit);
            EntityModel model = new EntityModel(unit, tableName, columns, evidence);
            entities.put(unit.fqcn(), model);
        }

        Map<String, RepositoryModel> repositories = new LinkedHashMap<>();
        for (JavaUnit unit : units) {
            repositoryEntityType(unit, bySimpleName).flatMap(entityType -> {
                EntityModel entity = entities.get(entityType);
                if (entity == null) {
                    List<EntityModel> simpleMatches = entities.values().stream()
                            .filter(candidate -> candidate.unit().className().equals(simpleName(entityType)))
                            .toList();
                    if (simpleMatches.size() == 1) entity = simpleMatches.getFirst();
                }
                return Optional.ofNullable(entity);
            }).ifPresent(entity -> repositories.put(
                    unit.fqcn(),
                    new RepositoryModel(unit, entity, repositoryMethods(unit, bySimpleName))
            ));
        }

        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        Map<String, TableInfo> tables = new LinkedHashMap<>();

        for (EntityModel entity : entities.values()) {
            String tableId = tableId(entity.tableName());
            nodes.put(tableId, new GraphNode(
                    tableId,
                    TABLE,
                    entity.tableName().name(),
                    entity.tableName().qualifiedName(),
                    Map.of(
                            "orm", "jpa",
                            "entityFqcn", entity.unit().fqcn(),
                            "explicitTableName", entity.tableName().explicit(),
                            "confidence", entity.tableName().explicit() ? 1.0 : 0.82
                    ),
                    List.of(entity.evidence())
            ));
            tables.put(entity.tableName().key(), new TableInfo(
                    entity.tableName().schema(),
                    entity.tableName().name(),
                    "TABLE",
                    "JPA entity " + entity.unit().fqcn(),
                    entity.columns(),
                    List.of()
            ));
        }

        for (RepositoryModel repository : repositories.values()) {
            JavaUnit unit = repository.unit();
            String componentId = SpringSourceAnalyzer.componentId(unit.scope(), unit.fqcn());
            Evidence repositoryEvidence = evidence(context, unit, unit.type());
            nodes.put(componentId, new GraphNode(
                    componentId,
                    MAPPER,
                    unit.className(),
                    unit.fqcn(),
                    scopedAttributes(unit, Map.of(
                            "language", "java",
                            "stereotype", "Repository",
                            "entityFqcn", repository.entity().unit().fqcn(),
                            "declaration", true
                    )),
                    List.of(repositoryEvidence)
            ));
            for (RepositoryMethod method : repository.methods()) {
                String id = SpringSourceAnalyzer.methodId(
                        unit.scope(), unit.fqcn(), method.name(), method.parameterTypes()
                );
                Evidence methodEvidence = evidence(context, unit, method.declaration());
                nodes.put(id, methodNode(unit, id, method.name(), method.parameterTypes().size(), methodEvidence, true));
                putLineageEdge(
                        edges,
                        id,
                        tableId(repository.entity().tableName()),
                        method.operation(),
                        methodEvidence,
                        method.name(),
                        0.96
                );
            }
        }

        for (JavaUnit caller : units) {
            Map<String, String> dependencies = dependencies(caller, bySimpleName);
            if (dependencies.values().stream().noneMatch(repositories::containsKey)) {
                continue;
            }
            for (MethodCallExpr call : caller.type().findAll(MethodCallExpr.class)) {
                String receiver = call.getScope().flatMap(JpaSourceAnalyzer::receiverName).orElse(null);
                if (receiver == null) continue;
                RepositoryModel repository = repositories.get(dependencies.get(receiver));
                if (repository == null) continue;
                String methodName = call.getNameAsString();
                int argumentCount = call.getArguments().size();
                List<RepositoryMethod> declared = repository.methods().stream()
                        .filter(method -> method.name().equals(methodName))
                        .filter(method -> method.parameterTypes().size() == argumentCount)
                        .toList();
                String methodId;
                String operation;
                boolean declaration;
                if (declared.size() == 1) {
                    RepositoryMethod method = declared.getFirst();
                    methodId = SpringSourceAnalyzer.methodId(
                            repository.unit().scope(),
                            repository.unit().fqcn(),
                            method.name(),
                            method.parameterTypes()
                    );
                    operation = method.operation();
                    declaration = true;
                } else {
                    methodId = SpringSourceAnalyzer.methodReferenceId(
                            caller.scope(), repository.unit().fqcn(), methodName, argumentCount
                    );
                    operation = operation(methodName, null);
                    declaration = false;
                }
                Evidence callEvidence = evidence(context, caller, call);
                nodes.putIfAbsent(methodId, methodNode(
                        repository.unit(), methodId, methodName, argumentCount, callEvidence, declaration
                ));
                putLineageEdge(
                        edges,
                        methodId,
                        tableId(repository.entity().tableName()),
                        operation,
                        callEvidence,
                        methodName,
                        declaration ? 0.96 : 0.9
                );
            }
        }

        return new AnalysisContribution(
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                List.copyOf(tables.values()),
                List.copyOf(diagnostics),
                analyzedFiles,
                0
        );
    }

    private static boolean hasJpaSignal(CompilationUnit unit) {
        if (unit.findAll(AnnotationExpr.class).stream()
                .map(JpaSourceAnalyzer::annotationName)
                .anyMatch(Set.of("Entity", "Table", "MappedSuperclass")::contains)) {
            return true;
        }
        return unit.findAll(ClassOrInterfaceType.class).stream()
                .map(value -> value.getName().asString())
                .anyMatch(REPOSITORY_TYPES::contains);
    }

    private static Optional<String> repositoryEntityType(
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        if (!(unit.type() instanceof ClassOrInterfaceDeclaration declaration) || !declaration.isInterface()) {
            return Optional.empty();
        }
        return declaration.getExtendedTypes().stream()
                .filter(type -> REPOSITORY_TYPES.contains(type.getName().asString()))
                .flatMap(type -> type.getTypeArguments().stream().flatMap(List::stream).limit(1))
                .map(type -> rawCanonicalType(type, unit, bySimpleName))
                .findFirst();
    }

    private static List<RepositoryMethod> repositoryMethods(
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        List<RepositoryMethod> result = new ArrayList<>();
        for (var member : unit.type().getMembers()) {
            if (!(member instanceof MethodDeclaration method)) continue;
            List<String> parameters = method.getParameters().stream()
                    .map(parameter -> canonicalType(
                            parameter.getType(), parameter.isVarArgs(), unit, bySimpleName
                    ))
                    .toList();
            result.add(new RepositoryMethod(
                    method.getNameAsString(),
                    parameters,
                    operation(method.getNameAsString(), method),
                    method
            ));
        }
        return List.copyOf(result);
    }

    private static String operation(String methodName, MethodDeclaration declaration) {
        if (declaration != null && hasAnnotation(declaration, "Modifying")) {
            return WRITES;
        }
        if (declaration != null) {
            Optional<String> query = annotationString(declaration, "Query", "value");
            if (query.isPresent()) {
                String verb = query.orElseThrow().stripLeading().toLowerCase(Locale.ROOT);
                if (verb.startsWith("update ") || verb.startsWith("delete ")
                        || verb.startsWith("insert ")) {
                    return WRITES;
                }
            }
        }
        String normalized = methodName.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("save") || normalized.startsWith("delete")
                || normalized.startsWith("remove") || normalized.startsWith("update")
                || normalized.startsWith("insert") || normalized.startsWith("upsert")
                || normalized.equals("flush")) {
            return WRITES;
        }
        return READS;
    }

    private static TableName tableName(JavaUnit unit) {
        Optional<AnnotationExpr> table = annotation(unit.type(), "Table");
        String name = table.flatMap(value -> annotationString(value, "name"))
                .orElseGet(() -> snakeCase(unit.className()));
        String schema = table.flatMap(value -> annotationString(value, "schema")).orElse("");
        return new TableName(schema, name, table.isPresent() && table
                .flatMap(value -> annotationString(value, "name")).isPresent());
    }

    private static List<ColumnInfo> entityColumns(JavaUnit unit) {
        List<ColumnInfo> result = new ArrayList<>();
        int ordinal = 1;
        for (var member : unit.type().getMembers()) {
            if (!(member instanceof FieldDeclaration field) || hasAnnotation(field, "Transient")) continue;
            for (var variable : field.getVariables()) {
                String name = annotationString(field, "Column", "name")
                        .or(() -> annotationString(field, "JoinColumn", "name"))
                        .orElseGet(() -> snakeCase(variable.getNameAsString()));
                boolean primaryKey = hasAnnotation(field, "Id") || hasAnnotation(field, "EmbeddedId");
                boolean nullable = !variable.getType().isPrimitiveType()
                        && !primaryKey
                        && annotationBoolean(field, "Column", "nullable").orElse(true)
                        && annotationBoolean(field, "JoinColumn", "nullable").orElse(true);
                result.add(new ColumnInfo(
                        name,
                        variable.getType().asString(),
                        nullable,
                        primaryKey,
                        ordinal++,
                        null,
                        null
                ));
            }
        }
        return List.copyOf(result);
    }

    private static Map<String, String> dependencies(
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        Map<String, String> result = new HashMap<>();
        for (var member : unit.type().getMembers()) {
            if (member instanceof FieldDeclaration field) {
                field.getVariables().forEach(variable -> result.put(
                        variable.getNameAsString(),
                        rawCanonicalType(variable.getType(), unit, bySimpleName)
                ));
            } else if (member instanceof ConstructorDeclaration constructor) {
                constructor.getParameters().forEach(parameter -> result.put(
                        parameter.getNameAsString(),
                        rawCanonicalType(parameter.getType(), unit, bySimpleName)
                ));
            }
        }
        return result;
    }

    private static GraphNode methodNode(
            JavaUnit repository,
            String id,
            String name,
            int argumentCount,
            Evidence evidence,
            boolean declaration
    ) {
        return new GraphNode(
                id,
                METHOD,
                name,
                repository.fqcn() + "#" + name + "(" + argumentCount + " args)",
                scopedAttributes(repository, Map.of(
                        "ownerType", MAPPER,
                        "ownerFqcn", repository.fqcn(),
                        "methodName", name,
                        "parameterCount", argumentCount,
                        "bindingKey", SpringSourceAnalyzer.bindingKey(repository.scope(), repository.fqcn(), name),
                        "declaration", declaration,
                        "unresolvedDeclaration", !declaration,
                        "orm", "jpa"
                )),
                List.of(evidence)
        );
    }

    private static void putLineageEdge(
            Map<String, GraphEdge> edges,
            String source,
            String target,
            String operation,
            Evidence evidence,
            String repositoryMethod,
            double confidence
    ) {
        String id = "edge:" + operation + ":" + source + "->" + target;
        edges.putIfAbsent(id, new GraphEdge(
                id,
                source,
                target,
                operation,
                STATIC_ANALYSIS,
                confidence,
                List.of(evidence),
                Map.of("orm", "jpa", "repositoryMethod", repositoryMethod)
        ));
    }

    private static Optional<String> receiverName(Expression expression) {
        Expression current = expression;
        while (current instanceof EnclosedExpr enclosed) current = enclosed.getInner();
        if (current instanceof NameExpr name) return Optional.of(name.getNameAsString());
        if (current instanceof FieldAccessExpr field && field.getScope() instanceof ThisExpr) {
            return Optional.of(field.getNameAsString());
        }
        return Optional.empty();
    }

    private static Optional<AnnotationExpr> annotation(Node node, String name) {
        if (!(node instanceof com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> annotated)) {
            return Optional.empty();
        }
        return annotated.getAnnotations().stream()
                .filter(value -> annotationName(value).equals(name))
                .findFirst();
    }

    private static boolean hasAnnotation(Node node, String name) {
        return annotation(node, name).isPresent();
    }

    private static String annotationName(AnnotationExpr annotation) {
        String value = annotation.getNameAsString();
        int separator = value.lastIndexOf('.');
        return separator < 0 ? value : value.substring(separator + 1);
    }

    private static Optional<String> annotationString(Node node, String annotation, String property) {
        return annotation(node, annotation).flatMap(value -> annotationString(value, property));
    }

    private static Optional<String> annotationString(MethodDeclaration node, String annotation, String property) {
        return annotation((Node) node, annotation).flatMap(value -> annotationString(value, property));
    }

    private static Optional<String> annotationString(AnnotationExpr annotation, String property) {
        if (annotation.isSingleMemberAnnotationExpr() && "value".equals(property)) {
            return firstString(annotation.asSingleMemberAnnotationExpr().getMemberValue());
        }
        if (annotation instanceof NormalAnnotationExpr normal) {
            return normal.getPairs().stream()
                    .filter(pair -> property.equals(pair.getNameAsString()))
                    .map(pair -> firstString(pair.getValue()))
                    .flatMap(Optional::stream)
                    .findFirst();
        }
        return Optional.empty();
    }

    private static Optional<Boolean> annotationBoolean(Node node, String annotation, String property) {
        return annotation(node, annotation).flatMap(value -> {
            if (!(value instanceof NormalAnnotationExpr normal)) return Optional.empty();
            return normal.getPairs().stream()
                    .filter(pair -> property.equals(pair.getNameAsString()))
                    .map(pair -> pair.getValue())
                    .filter(Expression::isBooleanLiteralExpr)
                    .map(expression -> expression.asBooleanLiteralExpr().getValue())
                    .findFirst();
        });
    }

    private static Optional<String> firstString(Expression expression) {
        if (expression instanceof StringLiteralExpr literal) return Optional.of(literalValue(literal));
        if (expression instanceof EnclosedExpr enclosed) return firstString(enclosed.getInner());
        if (expression instanceof ArrayInitializerExpr array && !array.getValues().isEmpty()) {
            return firstString(array.getValues().get(0));
        }
        return Optional.empty();
    }

    private static String literalValue(StringLiteralExpr literal) {
        String value = literal.getValue();
        return value.indexOf('\\') < 0 ? value : literal.asString();
    }

    private static Map<String, String> imports(CompilationUnit unit) {
        Map<String, String> result = new HashMap<>();
        unit.getImports().stream()
                .filter(value -> !value.isStatic() && !value.isAsterisk())
                .forEach(value -> {
                    String qualified = value.getNameAsString();
                    result.put(simpleName(qualified), qualified);
                });
        return Map.copyOf(result);
    }

    private static String rawCanonicalType(
            Type type,
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        if (type instanceof ArrayType array) {
            return rawCanonicalType(array.getComponentType(), unit, bySimpleName) + "[]";
        }
        if (type instanceof ClassOrInterfaceType classType) {
            return resolveTypeName(classType.getNameWithScope(), unit, bySimpleName);
        }
        return type.asString();
    }

    private static String canonicalType(
            Type type,
            boolean varArgs,
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        String result;
        if (type instanceof PrimitiveType || type instanceof VoidType) {
            result = type.asString();
        } else if (type instanceof ArrayType array) {
            result = canonicalType(array.getComponentType(), false, unit, bySimpleName) + "[]";
        } else if (type instanceof ClassOrInterfaceType classType) {
            String base = resolveTypeName(classType.getNameWithScope(), unit, bySimpleName);
            String arguments = classType.getTypeArguments()
                    .filter(values -> !values.isEmpty())
                    .map(values -> "<" + values.stream()
                            .map(value -> canonicalType(value, false, unit, bySimpleName))
                            .reduce((left, right) -> left + "," + right).orElse("") + ">")
                    .orElse("");
            result = base + arguments;
        } else {
            result = type.asString().replaceAll("\\s+", "");
        }
        return varArgs ? result + "[]" : result;
    }

    private static String resolveTypeName(
            String raw,
            JavaUnit unit,
            Map<String, List<JavaUnit>> bySimpleName
    ) {
        if (raw.contains(".")) {
            String first = raw.substring(0, raw.indexOf('.'));
            String imported = unit.imports().get(first);
            if (imported != null) return imported + raw.substring(raw.indexOf('.'));
            if (Character.isLowerCase(raw.charAt(0))) return raw;
        }
        String imported = unit.imports().get(raw);
        if (imported != null) return imported;
        if (JAVA_LANG_TYPES.contains(raw)) return "java.lang." + raw;
        List<JavaUnit> candidates = bySimpleName.getOrDefault(raw, List.of());
        List<JavaUnit> scoped = candidates.stream()
                .filter(candidate -> candidate.scope().key().equals(unit.scope().key()))
                .toList();
        if (scoped.size() == 1) return scoped.getFirst().fqcn();
        if (candidates.size() == 1) return candidates.getFirst().fqcn();
        return unit.packageName().isBlank() ? raw : unit.packageName() + "." + raw;
    }

    private static Map<String, Object> scopedAttributes(JavaUnit unit, Map<String, Object> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("module", unit.scope().modulePath());
        result.put("sourceSet", unit.scope().sourceSet());
        result.put("scopeKey", unit.scope().key());
        result.putAll(values);
        return Map.copyOf(result);
    }

    private static Evidence evidence(SourceAnalysisContext context, JavaUnit unit, Node node) {
        int line = node.getRange().map(range -> range.begin.line).orElse(1);
        String excerpt = line > 0 && line <= unit.lines().size() ? unit.lines().get(line - 1).strip() : null;
        return new Evidence(safeRelative(context, unit.path()), line, line, excerpt, "java-ast");
    }

    private static JavaParser parser() {
        return new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE)
                .setStoreTokens(true)
                .setAttributeComments(false));
    }

    private static String tableId(TableName table) {
        return "table:" + table.key();
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("([A-Z]+)([A-Z][a-z])", "$1_$2")
                .toLowerCase(Locale.ROOT);
    }

    private static String simpleName(String value) {
        int separator = value.lastIndexOf('.');
        return separator < 0 ? value : value.substring(separator + 1);
    }

    private static boolean isJava(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".java") && !name.equals("module-info.java");
    }

    private static String readBounded(Path file, long maxBytes) throws IOException {
        if (Files.size(file) > maxBytes) throw new IOException("file exceeds configured byte limit");
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String safeRelative(SourceAnalysisContext context, Path path) {
        try {
            return context.relative(path);
        } catch (RuntimeException exception) {
            return path.getFileName().toString();
        }
    }

    private static String safeMessage(Throwable exception) {
        String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
        String sanitized = message.replaceAll(
                "(?i)(password|passwd|pwd|secret|token)=\\S+", "$1=<redacted>"
        );
        return sanitized.length() > 240 ? sanitized.substring(0, 237) + "..." : sanitized;
    }

    private record JavaUnit(
            Path path,
            List<String> lines,
            TypeDeclaration<?> type,
            String packageName,
            String className,
            String fqcn,
            Map<String, String> imports,
            SourceScope scope
    ) {
    }

    private record TableName(String schema, String name, boolean explicit) {
        private TableName {
            schema = schema == null ? "" : schema;
            name = name == null ? "" : name;
        }

        String qualifiedName() {
            return schema.isBlank() ? name : schema + "." + name;
        }

        String key() {
            return qualifiedName().toLowerCase(Locale.ROOT);
        }
    }

    private record EntityModel(
            JavaUnit unit,
            TableName tableName,
            List<ColumnInfo> columns,
            Evidence evidence
    ) {
    }

    private record RepositoryModel(
            JavaUnit unit,
            EntityModel entity,
            List<RepositoryMethod> methods
    ) {
    }

    private record RepositoryMethod(
            String name,
            List<String> parameterTypes,
            String operation,
            MethodDeclaration declaration
    ) {
    }
}
