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
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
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
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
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

import static io.systemgraph.viewer.domain.GraphModels.Derivations.DECLARED_SOURCE;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.STATIC_ANALYSIS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.DECLARES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CONTROLLER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SERVICE;

/**
 * Parses Spring Java syntax without compiling or loading the target project.
 *
 * <p>Each file is converted immediately from a JavaParser AST into compact declarations, routes,
 * dependency types, calls, and evidence. The AST is then released, so peak memory does not grow
 * with every source file in a large repository.</p>
 */
@Component
public final class SpringSourceAnalyzer implements SourceAnalyzer {
    static final String ID = "spring-java-source";
    private static final String SELF_RECEIVER = "<self>";
    private static final Set<String> JAVA_LANG_TYPES = Set.of(
            "Boolean", "Byte", "Character", "Class", "Double", "Enum", "Exception",
            "Float", "Integer", "Iterable", "Long", "Number", "Object", "Record",
            "RuntimeException", "Short", "String", "StringBuilder", "Throwable", "Void"
    );
    private static final Set<String> REPOSITORY_BASE_TYPES = Set.of(
            "Repository", "CrudRepository", "ListCrudRepository", "JpaRepository",
            "PagingAndSortingRepository", "ListPagingAndSortingRepository"
    );
    private static final Set<String> IGNORED_RECEIVERS = Set.of(
            "this", "super", "log", "logger", "System", "Objects", "Math",
            "Collections", "List", "Map", "Set", "Optional", "Stream"
    );

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "Spring Java AST",
                "3.3.0",
                AnalyzerCategory.SOURCE,
                Set.of("spring-components", "http-endpoints", "method-calls", "java-ast", "source-evidence"),
                false,
                0,
                Map.of("type", "object", "properties", Map.of(
                        "includeTests", Map.of("type", "boolean", "default", false)
                ))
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
            if (!isJava(file) || inspected++ >= 80) continue;
            try {
                ParseResult<CompilationUnit> result = parser.parse(readBounded(file, context.maxFileBytes()));
                if (result.getResult().map(SpringSourceAnalyzer::hasSpringSignal).orElse(false)) signals++;
            } catch (IOException | RuntimeException ignored) {
                // The full pass records a path-scoped diagnostic.
            }
        }
        boolean detected = signals > 0;
        return new Detection(
                detected,
                detected ? Math.min(0.99, 0.70 + Math.min(signals, 8) * 0.035) : 0,
                detected ? signals + " Spring AST signal(s)" : "No Spring AST signals"
        );
    }

    @Override
    public AnalysisContribution analyze(SourceAnalysisContext context) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<JavaUnit> units = new ArrayList<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        JavaParser parser = parser();
        int analyzed = 0;

        for (Path file : context.files()) {
            if (!isJava(file) || analyzed >= context.maxFiles()) continue;
            analyzed++;
            String relative = safeRelative(context, file);
            try {
                String source = readBounded(file, context.maxFileBytes());
                ParseResult<CompilationUnit> parsed = parser.parse(source);
                if (parsed.getResult().isEmpty()) {
                    diagnostics.add(parseDiagnostic(relative, parsed));
                    continue;
                }
                CompilationUnit compilationUnit = parsed.getResult().orElseThrow();
                units.addAll(compactUnits(context, file, source, compilationUnit));
                analyzedFiles.add(relative);
                if (!parsed.getProblems().isEmpty()) diagnostics.add(parseDiagnostic(relative, parsed));
            } catch (IOException | RuntimeException exception) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "SPRING_SOURCE_SKIPPED",
                        "Could not analyze Java source " + relative + ": " + safeMessage(exception),
                        ID,
                        new Evidence(relative, null, null, null, "java-ast")
                ));
            }
        }

        Map<String, List<JavaUnit>> byFqcn = new HashMap<>();
        for (JavaUnit unit : units) {
            byFqcn.computeIfAbsent(unit.fqcn(), ignored -> new ArrayList<>()).add(unit);
        }

        for (JavaUnit unit : units) {
            if (unit.componentType() == null) continue;
            String componentId = componentId(unit.scope(), unit.fqcn());
            nodes.put(componentId, new GraphNode(
                    componentId,
                    unit.componentType(),
                    unit.className(),
                    unit.fqcn(),
                    scopedAttributes(unit, Map.of(
                            "language", "java",
                            "stereotype", unit.stereotype(),
                            "declaration", true
                    )),
                    List.of(unit.evidence())
            ));
            for (JavaMethod method : unit.methods()) {
                String methodId = methodId(unit.scope(), unit.fqcn(), method.name(), method.parameterTypes());
                nodes.put(methodId, new GraphNode(
                        methodId,
                        METHOD,
                        method.name(),
                        qualifiedMethodName(unit.fqcn(), method.name(), method.parameterTypes()),
                        scopedAttributes(unit, Map.of(
                                "ownerType", unit.componentType(),
                                "ownerFqcn", unit.fqcn(),
                                "methodName", method.name(),
                                "signature", signature(method.name(), method.parameterTypes()),
                                "parameterCount", method.parameterTypes().size(),
                                "bindingKey", bindingKey(unit.scope(), unit.fqcn(), method.name()),
                                "declaration", true
                        )),
                        List.of(method.evidence())
                ));
                putEdge(edges, componentId, methodId, DECLARES, DECLARED_SOURCE, 1,
                        List.of(method.evidence()), Map.of());
                for (RequestMapping route : method.routes()) {
                    String endpointId = endpointId(route.httpMethod(), route.path(), methodId);
                    String label = route.httpMethod() + " " + route.path();
                    nodes.put(endpointId, new GraphNode(
                            endpointId,
                            ENDPOINT,
                            label,
                            label,
                            scopedAttributes(unit, Map.of(
                                    "httpMethod", route.httpMethod(),
                                    "path", route.path(),
                                    "ownerMethod", methodId
                            )),
                            List.of(route.evidence())
                    ));
                    putEdge(edges, endpointId, methodId, ROUTES_TO, DECLARED_SOURCE, 1,
                            List.of(route.evidence()), scopedAttributes(unit, Map.of("framework", "spring-mvc")));
                }
            }
        }

        for (JavaUnit unit : units) {
            if (unit.componentType() == null) continue;
            for (JavaMethod method : unit.methods()) {
                String sourceMethodId = methodId(unit.scope(), unit.fqcn(), method.name(), method.parameterTypes());
                for (CallSite call : method.calls()) {
                    boolean selfCall = SELF_RECEIVER.equals(call.receiver());
                    String targetType = selfCall
                            ? unit.fqcn()
                            : unit.dependencies().get(call.receiver());
                    if (targetType == null || (!selfCall && IGNORED_RECEIVERS.contains(call.receiver()))) continue;
                    MethodTarget target = resolveMethodTarget(
                            unit, targetType, call.methodName(), call.argumentCount(), byFqcn
                    );
                    if (selfCall && !target.declared()) {
                        continue;
                    }
                    if (!target.declared()) {
                        nodes.putIfAbsent(target.id(), new GraphNode(
                                target.id(),
                                METHOD,
                                call.methodName(),
                                targetType + "#" + call.methodName() + "(" + call.argumentCount() + " args)",
                                scopedAttributes(unit, Map.of(
                                        "ownerType", inferNodeType(targetType, byFqcn),
                                        "ownerFqcn", targetType,
                                        "methodName", call.methodName(),
                                        "parameterCount", call.argumentCount(),
                                        "bindingKey", bindingKey(unit.scope(), targetType, call.methodName()),
                                        "unresolvedDeclaration", true,
                                        "ambiguous", target.ambiguous(),
                                        "declaration", false
                                )),
                                List.of(call.evidence())
                        ));
                    }
                    putEdge(edges, sourceMethodId, target.id(), CALLS, STATIC_ANALYSIS,
                            call.referenceOnly()
                                    ? target.declared() ? 0.82 : 0.64
                                    : target.declared() ? 0.94 : target.ambiguous() ? 0.62 : 0.75,
                            List.of(call.evidence()),
                            Map.of(
                                    "receiver", call.receiver(),
                                    "receiverType", targetType,
                                    "argumentCount", call.argumentCount(),
                                    "resolvedDeclaration", target.declared(),
                                    "invocationKind", call.referenceOnly() ? "method-reference" : "method-call"
                            ));
                }
            }
        }

        if (analyzed >= context.maxFiles()) {
            diagnostics.add(new Diagnostic(
                    DiagnosticSeverity.WARNING,
                    "SOURCE_FILE_LIMIT_REACHED",
                    "Java analysis stopped at the configured file limit (" + context.maxFiles() + ")",
                    ID,
                    null
            ));
        }
        return new AnalysisContribution(
                List.copyOf(nodes.values()), List.copyOf(edges.values()), List.of(), diagnostics,
                analyzedFiles, 0
        );
    }

    private static List<JavaUnit> compactUnits(
            SourceAnalysisContext context,
            Path file,
            String source,
            CompilationUnit compilationUnit
    ) {
        String packageName = compilationUnit.getPackageDeclaration()
                .map(value -> value.getNameAsString()).orElse("");
        Map<String, String> imports = imports(compilationUnit);
        List<String> lines = source.lines().toList();
        SourceScope scope = context.scope(file);
        List<JavaUnit> result = new ArrayList<>();
        for (TypeDeclaration<?> type : compilationUnit.getTypes()) {
            String className = type.getNameAsString();
            String fqcn = packageName.isBlank() ? className : packageName + "." + className;
            TypeContext typeContext = new TypeContext(packageName, imports);
            List<String> classPaths = classMappingPaths(type);
            List<JavaMethod> methods = new ArrayList<>();
            for (var member : type.getMembers()) {
                if (!(member instanceof MethodDeclaration method)) continue;
                List<String> parameterTypes = method.getParameters().stream()
                        .map(parameter -> canonicalType(
                                parameter.getType(), parameter.isVarArgs(), typeContext
                        ))
                        .toList();
                List<RequestMapping> routes = mappings(method, classPaths).stream()
                        .map(route -> new RequestMapping(
                                route.httpMethod(), route.path(),
                                evidence(context, file, lines, route.annotation())
                        ))
                        .toList();
                List<CallSite> calls = new ArrayList<>(method.findAll(MethodCallExpr.class).stream()
                        .map(call -> callSite(context, file, lines, call))
                        .flatMap(Optional::stream)
                        .toList());
                method.findAll(MethodReferenceExpr.class).stream()
                        .map(reference -> methodReference(context, file, lines, reference))
                        .flatMap(Optional::stream)
                        .forEach(calls::add);
                methods.add(new JavaMethod(
                        method.getNameAsString(),
                        parameterTypes,
                        evidence(context, file, lines, method),
                        routes,
                        calls
                ));
            }
            result.add(new JavaUnit(
                    packageName,
                    className,
                    fqcn,
                    componentType(type),
                    stereotype(type),
                    scope,
                    evidence(context, file, lines, type),
                    dependencies(type, typeContext),
                    List.copyOf(methods)
            ));
        }
        return List.copyOf(result);
    }

    private static Optional<CallSite> callSite(
            SourceAnalysisContext context,
            Path file,
            List<String> lines,
            MethodCallExpr call
    ) {
        Optional<String> receiver = call.getScope().isEmpty()
                ? Optional.of(SELF_RECEIVER)
                : call.getScope().flatMap(SpringSourceAnalyzer::receiverName);
        if (receiver.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CallSite(
                receiver.orElseThrow(),
                call.getNameAsString(),
                call.getArguments().size(),
                false,
                evidence(context, file, lines, call)
        ));
    }

    private static Optional<CallSite> methodReference(
            SourceAnalysisContext context,
            Path file,
            List<String> lines,
            MethodReferenceExpr reference
    ) {
        return receiverName(reference.getScope()).map(receiver -> new CallSite(
                receiver,
                reference.getIdentifier(),
                -1,
                true,
                evidence(context, file, lines, reference)
        ));
    }

    private static Map<String, String> dependencies(TypeDeclaration<?> type, TypeContext context) {
        Map<String, String> result = new HashMap<>();
        for (var member : type.getMembers()) {
            if (member instanceof FieldDeclaration field) {
                field.getVariables().forEach(variable -> result.put(
                        variable.getNameAsString(), rawCanonicalType(variable.getType(), context)
                ));
            } else if (member instanceof ConstructorDeclaration constructor) {
                constructor.getParameters().forEach(parameter -> result.put(
                        parameter.getNameAsString(), rawCanonicalType(parameter.getType(), context)
                ));
            }
        }
        return Map.copyOf(result);
    }

    private static MethodTarget resolveMethodTarget(
            JavaUnit caller,
            String targetType,
            String methodName,
            int argumentCount,
            Map<String, List<JavaUnit>> byFqcn
    ) {
        List<JavaUnit> candidates = byFqcn.getOrDefault(targetType, List.of());
        List<JavaUnit> scoped = candidates.stream()
                .filter(candidate -> candidate.scope().key().equals(caller.scope().key()))
                .toList();
        if (scoped.isEmpty()) {
            scoped = candidates.stream()
                    .filter(candidate -> candidate.scope().modulePath().equals(caller.scope().modulePath()))
                    .toList();
        }
        List<JavaUnit> effective = scoped.isEmpty() ? candidates : scoped;
        List<ResolvedMethod> methods = new ArrayList<>();
        for (JavaUnit unit : effective) {
            unit.methods().stream()
                    .filter(method -> method.name().equals(methodName))
                    .filter(method -> argumentCount < 0 || method.parameterTypes().size() == argumentCount)
                    .map(method -> new ResolvedMethod(unit, method))
                    .forEach(methods::add);
        }
        if (methods.size() == 1) {
            ResolvedMethod resolved = methods.getFirst();
            return new MethodTarget(methodId(
                    resolved.unit().scope(), resolved.unit().fqcn(),
                    resolved.method().name(), resolved.method().parameterTypes()
            ), true, false);
        }
        return new MethodTarget(
                methodReferenceId(caller.scope(), targetType, methodName, argumentCount),
                false,
                methods.size() > 1 || effective.size() > 1
        );
    }

    private static boolean hasSpringSignal(CompilationUnit unit) {
        if (unit.getImports().stream()
                .anyMatch(value -> value.getNameAsString().startsWith("org.springframework"))) return true;
        return unit.findAll(AnnotationExpr.class).stream()
                .map(SpringSourceAnalyzer::annotationName)
                .anyMatch(Set.of(
                        "RestController", "Controller", "Service", "Repository", "Component",
                        "RequestMapping", "GetMapping", "PostMapping", "PutMapping",
                        "DeleteMapping", "PatchMapping"
                )::contains);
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

    private static Optional<String> receiverName(Expression expression) {
        Expression current = expression;
        while (current instanceof EnclosedExpr enclosed) current = enclosed.getInner();
        if (current instanceof ThisExpr) return Optional.of(SELF_RECEIVER);
        if (current instanceof NameExpr name) return Optional.of(name.getNameAsString());
        if (current instanceof FieldAccessExpr field && field.getScope() instanceof ThisExpr) {
            return Optional.of(field.getNameAsString());
        }
        return Optional.empty();
    }

    private static String componentType(TypeDeclaration<?> type) {
        if (hasAnnotation(type, "RestController") || hasAnnotation(type, "Controller")) return CONTROLLER;
        if (hasAnnotation(type, "Service")) return SERVICE;
        if (hasAnnotation(type, "Repository") || hasAnnotation(type, "Mapper")
                || repositoryInterface(type) || type.getNameAsString().endsWith("Mapper")) return MAPPER;
        return null;
    }

    private static boolean repositoryInterface(TypeDeclaration<?> type) {
        if (!(type instanceof ClassOrInterfaceDeclaration declaration) || !declaration.isInterface()) return false;
        if (type.getNameAsString().endsWith("Repository")) return true;
        return declaration.getExtendedTypes().stream()
                .map(value -> value.getName().asString())
                .anyMatch(REPOSITORY_BASE_TYPES::contains);
    }

    private static String stereotype(TypeDeclaration<?> type) {
        for (String name : List.of("RestController", "Controller", "Service", "Repository", "Mapper")) {
            if (hasAnnotation(type, name)) return name;
        }
        return repositoryInterface(type) ? "Repository" : componentType(type) == null ? "" : componentType(type);
    }

    private static boolean hasAnnotation(TypeDeclaration<?> type, String name) {
        return type.getAnnotations().stream().anyMatch(annotation -> annotationName(annotation).equals(name));
    }

    private static String annotationName(AnnotationExpr annotation) {
        String value = annotation.getNameAsString();
        int separator = value.lastIndexOf('.');
        return separator < 0 ? value : value.substring(separator + 1);
    }

    private static List<String> classMappingPaths(TypeDeclaration<?> type) {
        return type.getAnnotations().stream()
                .filter(annotation -> "RequestMapping".equals(annotationName(annotation)))
                .findFirst().map(SpringSourceAnalyzer::mappingPaths).orElse(List.of(""));
    }

    private static List<AstRequestMapping> mappings(MethodDeclaration method, List<String> classPaths) {
        List<AstRequestMapping> result = new ArrayList<>();
        for (AnnotationExpr annotation : method.getAnnotations()) {
            List<String> httpMethods = switch (annotationName(annotation)) {
                case "GetMapping" -> List.of("GET");
                case "PostMapping" -> List.of("POST");
                case "PutMapping" -> List.of("PUT");
                case "DeleteMapping" -> List.of("DELETE");
                case "PatchMapping" -> List.of("PATCH");
                case "RequestMapping" -> requestMethods(annotation);
                default -> List.of();
            };
            for (String classPath : classPaths) {
                for (String methodPath : httpMethods.isEmpty() ? List.<String>of() : mappingPaths(annotation)) {
                    for (String httpMethod : httpMethods) {
                        result.add(new AstRequestMapping(httpMethod, normalizePath(classPath, methodPath), annotation));
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    private static List<String> requestMethods(AnnotationExpr annotation) {
        if (!(annotation instanceof NormalAnnotationExpr normal)) return List.of("ANY");
        Optional<Expression> value = normal.getPairs().stream()
                .filter(pair -> "method".equals(pair.getNameAsString()))
                .map(pair -> pair.getValue()).findFirst();
        if (value.isEmpty()) return List.of("ANY");
        List<String> result = enumValues(value.orElseThrow());
        return result.isEmpty() ? List.of("ANY") : result;
    }

    private static List<String> mappingPaths(AnnotationExpr annotation) {
        List<String> paths = new ArrayList<>();
        if (annotation.isSingleMemberAnnotationExpr()) {
            paths.addAll(stringValues(annotation.asSingleMemberAnnotationExpr().getMemberValue()));
        } else if (annotation instanceof NormalAnnotationExpr normal) {
            normal.getPairs().stream()
                    .filter(pair -> "value".equals(pair.getNameAsString()) || "path".equals(pair.getNameAsString()))
                    .flatMap(pair -> stringValues(pair.getValue()).stream())
                    .forEach(paths::add);
        }
        return paths.isEmpty() ? List.of("") : paths.stream().distinct().toList();
    }

    private static List<String> stringValues(Expression expression) {
        if (expression instanceof StringLiteralExpr literal) return List.of(literalValue(literal));
        if (expression instanceof ArrayInitializerExpr array) {
            return array.getValues().stream().flatMap(value -> stringValues(value).stream()).toList();
        }
        if (expression instanceof EnclosedExpr enclosed) return stringValues(enclosed.getInner());
        if (expression instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
            List<String> left = stringValues(binary.getLeft());
            List<String> right = stringValues(binary.getRight());
            if (left.size() == 1 && right.size() == 1) return List.of(left.getFirst() + right.getFirst());
        }
        return List.of();
    }

    private static String literalValue(StringLiteralExpr literal) {
        String value = literal.getValue();
        return value.indexOf('\\') < 0 ? value : literal.asString();
    }

    private static List<String> enumValues(Expression expression) {
        if (expression instanceof ArrayInitializerExpr array) {
            return array.getValues().stream().flatMap(value -> enumValues(value).stream()).toList();
        }
        if (expression instanceof EnclosedExpr enclosed) return enumValues(enclosed.getInner());
        if (expression instanceof FieldAccessExpr field) return List.of(field.getNameAsString().toUpperCase(Locale.ROOT));
        if (expression instanceof NameExpr name) return List.of(name.getNameAsString().toUpperCase(Locale.ROOT));
        return List.of();
    }

    private static String rawCanonicalType(Type type, TypeContext context) {
        if (type instanceof ArrayType array) return rawCanonicalType(array.getComponentType(), context) + "[]";
        if (type instanceof ClassOrInterfaceType classType) return resolveTypeName(classType.getNameWithScope(), context);
        return type.asString();
    }

    private static String canonicalType(Type type, boolean varArgs, TypeContext context) {
        String result;
        if (type instanceof PrimitiveType || type instanceof VoidType) {
            result = type.asString();
        } else if (type instanceof ArrayType array) {
            result = canonicalType(array.getComponentType(), false, context) + "[]";
        } else if (type instanceof ClassOrInterfaceType classType) {
            String base = resolveTypeName(classType.getNameWithScope(), context);
            String arguments = classType.getTypeArguments().filter(values -> !values.isEmpty())
                    .map(values -> "<" + values.stream()
                            .map(value -> canonicalType(value, false, context))
                            .reduce((left, right) -> left + "," + right).orElse("") + ">")
                    .orElse("");
            result = base + arguments;
        } else {
            result = type.asString().replaceAll("\\s+", "");
        }
        return varArgs ? result + "[]" : result;
    }

    private static String resolveTypeName(String raw, TypeContext context) {
        if (raw.contains(".")) {
            String first = raw.substring(0, raw.indexOf('.'));
            String imported = context.imports().get(first);
            if (imported != null) return imported + raw.substring(raw.indexOf('.'));
            if (Character.isLowerCase(raw.charAt(0))) return raw;
        }
        String imported = context.imports().get(raw);
        if (imported != null) return imported;
        if (JAVA_LANG_TYPES.contains(raw)) return "java.lang." + raw;
        return context.packageName().isBlank() ? raw : context.packageName() + "." + raw;
    }

    private static String inferNodeType(String fqcn, Map<String, List<JavaUnit>> byFqcn) {
        for (JavaUnit unit : byFqcn.getOrDefault(fqcn, List.of())) {
            if (unit.componentType() != null) return unit.componentType();
        }
        String lower = simpleName(fqcn).toLowerCase(Locale.ROOT);
        if (lower.endsWith("mapper") || lower.endsWith("repository")) return MAPPER;
        if (lower.endsWith("service")) return SERVICE;
        if (lower.endsWith("controller")) return CONTROLLER;
        return "unknown";
    }

    private static Map<String, Object> scopedAttributes(JavaUnit unit, Map<String, Object> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("module", unit.scope().modulePath());
        result.put("sourceSet", unit.scope().sourceSet());
        result.put("scopeKey", unit.scope().key());
        result.putAll(values);
        return Map.copyOf(result);
    }

    private static Evidence evidence(
            SourceAnalysisContext context,
            Path file,
            List<String> lines,
            Node node
    ) {
        int line = node.getRange().map(range -> range.begin.line).orElse(1);
        String excerpt = line > 0 && line <= lines.size() ? lines.get(line - 1).strip() : null;
        if (excerpt != null) excerpt = excerpt.replaceAll(
                "(?i)(password|secret|token)\\s*=\\s*[^,;)]+", "$1=<redacted>"
        );
        return new Evidence(safeRelative(context, file), line, line, excerpt, "java-ast");
    }

    private static Diagnostic parseDiagnostic(String relative, ParseResult<CompilationUnit> result) {
        String message = result.getProblems().isEmpty()
                ? "JavaParser could not produce a compilation unit."
                : result.getProblems().getFirst().getMessage();
        return new Diagnostic(
                DiagnosticSeverity.WARNING,
                "JAVA_AST_PARSE_PARTIAL",
                "Java syntax was only partially parsed in " + relative + ": " + sanitize(message),
                ID,
                new Evidence(relative, null, null, null, "java-ast")
        );
    }

    private static void putEdge(
            Map<String, GraphEdge> edges, String source, String target, String type,
            String derivation, double confidence, List<Evidence> evidence, Map<String, Object> attributes
    ) {
        String id = "edge:" + type + ":" + source + "->" + target;
        edges.putIfAbsent(id, new GraphEdge(id, source, target, type, derivation, confidence, evidence, attributes));
    }

    private static JavaParser parser() {
        return new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE)
                .setStoreTokens(true)
                .setAttributeComments(false));
    }

    private static String normalizePath(String first, String second) {
        String joined = (first == null ? "" : first) + "/" + (second == null ? "" : second);
        joined = joined.replaceAll("/+", "/");
        if (!joined.startsWith("/")) joined = "/" + joined;
        if (joined.length() > 1 && joined.endsWith("/")) joined = joined.substring(0, joined.length() - 1);
        return joined;
    }

    static String componentId(SourceScope scope, String fqcn) {
        return "component:" + scope.key() + ":" + fqcn;
    }

    static String methodId(SourceScope scope, String fqcn, String method, List<String> parameterTypes) {
        return "method:" + scope.key() + ":" + qualifiedMethodName(fqcn, method, parameterTypes);
    }

    static String methodReferenceId(SourceScope scope, String fqcn, String method, int argumentCount) {
        return "method-reference:" + scope.key() + ":" + fqcn + "#" + method + "(" + argumentCount + ")";
    }

    static String qualifiedMethodName(String fqcn, String method, List<String> parameterTypes) {
        return fqcn + "#" + signature(method, parameterTypes);
    }

    static String signature(String method, List<String> parameterTypes) {
        return method + "(" + String.join(",", parameterTypes) + ")";
    }

    static String bindingKey(SourceScope scope, String fqcn, String method) {
        return scope.key() + ":" + fqcn + "#" + method;
    }

    private static String endpointId(String method, String path, String ownerMethod) {
        return "endpoint:" + method + ":" + path + ":" + Integer.toUnsignedString(ownerMethod.hashCode(), 36);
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
        return sanitize(exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage());
    }

    private static String sanitize(String message) {
        String value = message.replaceAll("(?i)(password|passwd|pwd|secret|token)=\\S+", "$1=<redacted>");
        return value.length() > 240 ? value.substring(0, 237) + "..." : value;
    }

    private record TypeContext(String packageName, Map<String, String> imports) {
    }

    private record JavaUnit(
            String packageName,
            String className,
            String fqcn,
            String componentType,
            String stereotype,
            SourceScope scope,
            Evidence evidence,
            Map<String, String> dependencies,
            List<JavaMethod> methods
    ) {
    }

    private record JavaMethod(
            String name,
            List<String> parameterTypes,
            Evidence evidence,
            List<RequestMapping> routes,
            List<CallSite> calls
    ) {
    }

    private record CallSite(
            String receiver,
            String methodName,
            int argumentCount,
            boolean referenceOnly,
            Evidence evidence
    ) {
    }

    private record ResolvedMethod(JavaUnit unit, JavaMethod method) {
    }

    private record MethodTarget(String id, boolean declared, boolean ambiguous) {
    }

    private record AstRequestMapping(String httpMethod, String path, AnnotationExpr annotation) {
    }

    private record RequestMapping(String httpMethod, String path, Evidence evidence) {
    }
}
