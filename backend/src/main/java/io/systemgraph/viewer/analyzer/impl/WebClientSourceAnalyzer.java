package io.systemgraph.viewer.analyzer.impl;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceScope;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;

/**
 * Extracts browser-side HTTP requests without executing or bundling the target application.
 *
 * <p>The analyzer resolves local string constants, template literals, API client base paths,
 * fetch-style calls, and conventional HTTP client methods. It deliberately emits only requests
 * whose path can be reduced to a local {@code /api/...} route. The analysis orchestrator later
 * connects those request nodes to matching server endpoints.</p>
 */
@Component
public final class WebClientSourceAnalyzer implements SourceAnalyzer {
    static final String ID = "web-client-source";
    private static final Set<String> EXTENSIONS = Set.of(
            "ts", "tsx", "js", "jsx", "mjs", "cjs"
    );
    private static final Pattern ASSIGNMENT_START = Pattern.compile(
            "\\b(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*="
    );
    private static final Pattern CLIENT_FACTORY = Pattern.compile(
            "(?s)\\b(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*"
                    + "(?:[A-Za-z_$][\\w$.-]*\\.)?create[A-Za-z_$]*Client"
                    + "\\s*\\(\\s*([^,\\r\\n)]+)"
    );
    private static final Pattern CLIENT_METHOD = Pattern.compile(
            "(?s)\\b([A-Za-z_$][\\w$]*)\\s*\\.\\s*(get|post|put|patch|delete)"
                    + "\\s*(?:<[^;()]{0,600}>)?\\s*\\(\\s*([^,\\r\\n]{1,1200})",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern FETCH_CALL = Pattern.compile(
            "\\b((?=[\\w$]*fetch)[A-Za-z_$][\\w$]*)\\s*\\(",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern FUNCTION_DECLARATION = Pattern.compile(
            "(?m)(?:^|[;{}]\\s*)(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?"
                    + "function\\s+([A-Za-z_$][\\w$]*)\\s*\\("
    );
    private static final Pattern ARROW_FUNCTION = Pattern.compile(
            "(?m)(?:^|[;{}]\\s*)(?:export\\s+)?(?:const|let|var)\\s+"
                    + "([A-Za-z_$][\\w$]*)\\s*=\\s*(?:async\\s+)?(?:\\([^)]*\\)|[A-Za-z_$][\\w$]*)"
                    + "\\s*(?::[^=\\r\\n]+)?=>\\s*\\{"
    );
    private static final Pattern METHOD_OPTION = Pattern.compile(
            "(?i)\\bmethod\\s*:\\s*(['\"])(GET|POST|PUT|PATCH|DELETE)\\1"
    );
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][\\w$]*");

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "Web client requests",
                "1.1.0",
                AnalyzerCategory.SOURCE,
                Set.of("frontend-http", "api-client", "fetch", "template-routes", "source-evidence"),
                false,
                0,
                Map.of("type", "object", "properties", Map.of())
        );
    }

    @Override
    public boolean accepts(Path file) {
        return EXTENSIONS.contains(extension(file));
    }

    @Override
    public Detection detect(SourceAnalysisContext context) {
        int inspected = 0;
        int signals = 0;
        for (Path file : context.files()) {
            if (!accepts(file) || inspected++ >= 120) {
                continue;
            }
            try {
                String source = readBounded(file, context.maxFileBytes());
                if (source.contains("/api/") && hasClientSignal(source)) {
                    signals++;
                }
            } catch (IOException ignored) {
                // The complete pass skips unreadable files without exposing their contents.
            }
        }
        return new Detection(
                signals > 0,
                signals > 0 ? Math.min(0.98, 0.72 + Math.min(signals, 10) * 0.025) : 0,
                signals > 0 ? signals + " browser HTTP source signal(s)" : "No browser HTTP source signals"
        );
    }

    @Override
    public AnalysisContribution analyze(SourceAnalysisContext context) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        int analyzed = 0;
        for (Path file : context.files()) {
            if (!accepts(file) || analyzed++ >= context.maxFiles()) {
                continue;
            }
            String relative = safeRelative(context, file);
            analyzedFiles.add(relative);
            try {
                String source = readBounded(file, context.maxFileBytes());
                if (!hasClientSignal(source)) {
                    continue;
                }
                for (ClientRequest request : extractRequests(source)) {
                    SourceScope scope = context.scope(file);
                    Evidence evidence = evidence(relative, source, request.offset());
                    String identity = String.join(
                            "|",
                            scope.key(),
                            relative,
                            request.functionName(),
                            request.method(),
                            request.path(),
                            String.valueOf(evidence.startLine())
                    );
                    String id = "client-request:" + scope.key() + ":"
                            + Integer.toUnsignedString(identity.hashCode(), 36);
                    Map<String, Object> attributes = new LinkedHashMap<>();
                    attributes.put("module", scope.modulePath());
                    attributes.put("sourceSet", scope.sourceSet());
                    attributes.put("scopeKey", scope.key());
                    attributes.put("language", extension(file));
                    attributes.put("ownerType", "client");
                    attributes.put("functionName", request.functionName());
                    attributes.put("sourceFile", relative);
                    attributes.put("httpMethod", request.method());
                    attributes.put("path", request.path());
                    attributes.put("declaration", true);
                    nodes.putIfAbsent(id, new GraphNode(
                            id,
                            CLIENT_REQUEST,
                            request.functionName(),
                            relative + "#" + request.functionName(),
                            Map.copyOf(attributes),
                            List.of(evidence)
                    ));
                }
            } catch (IOException ignored) {
                // Other analyzers report project-level file access failures; keep this pass bounded.
            }
        }
        return new AnalysisContribution(
                List.copyOf(nodes.values()),
                List.of(),
                List.of(),
                List.of(),
                Set.copyOf(analyzedFiles),
                0
        );
    }

    private List<ClientRequest> extractRequests(String source) {
        List<FunctionSpan> functions = functionSpans(source);
        Map<String, List<Assignment>> expressions = assignments(source, functions);
        Map<String, List<ClientBase>> clientBases = clientBases(source, expressions, functions);
        Map<String, ClientRequest> requests = new LinkedHashMap<>();

        Matcher clientCall = CLIENT_METHOD.matcher(source);
        while (clientCall.find()) {
            String client = clientCall.group(1);
            String method = clientCall.group(2).toUpperCase(Locale.ROOT);
            int scopeStart = scopeStart(functions, clientCall.start());
            Optional<String> local = resolveRoute(
                    clientCall.group(3), expressions, clientCall.start(), scopeStart, new LinkedHashSet<>()
            );
            if (local.isEmpty()) {
                continue;
            }
            String route = combineRoute(
                    clientBaseAt(clientBases.get(client), clientCall.start(), scopeStart)
                            .map(ClientBase::path)
                            .orElse(null),
                    local.orElseThrow()
            );
            addRequest(requests, source, functions, clientCall.start(), method, route);
        }

        Matcher fetchCall = FETCH_CALL.matcher(source);
        while (fetchCall.find()) {
            Optional<CallArguments> arguments = callArguments(source, fetchCall.end() - 1);
            if (arguments.isEmpty() || arguments.orElseThrow().values().isEmpty()) {
                continue;
            }
            CallArguments call = arguments.orElseThrow();
            int scopeStart = scopeStart(functions, fetchCall.start());
            Optional<String> route = resolveRoute(
                    call.values().getFirst(), expressions, fetchCall.start(), scopeStart, new LinkedHashSet<>()
            );
            if (route.isEmpty()) {
                continue;
            }
            String method = "GET";
            if (call.values().size() > 1) {
                Matcher option = METHOD_OPTION.matcher(call.values().get(1));
                if (option.find()) {
                    method = option.group(2).toUpperCase(Locale.ROOT);
                }
            }
            addRequest(requests, source, functions, fetchCall.start(), method, route.orElseThrow());
        }
        return List.copyOf(requests.values());
    }

    private void addRequest(
            Map<String, ClientRequest> requests,
            String source,
            List<FunctionSpan> functions,
            int offset,
            String method,
            String rawRoute
    ) {
        String route = normalizeRoute(rawRoute);
        if (!route.startsWith("/api/")) {
            return;
        }
        String function = enclosingFunction(functions, offset)
                .map(FunctionSpan::name)
                .orElse("module request");
        ClientRequest request = new ClientRequest(function, method, route, offset);
        requests.putIfAbsent(method + " " + route + " " + function, request);
    }

    private Map<String, List<Assignment>> assignments(String source, List<FunctionSpan> functions) {
        Map<String, List<Assignment>> result = new LinkedHashMap<>();
        Matcher matcher = ASSIGNMENT_START.matcher(source);
        while (matcher.find()) {
            int start = matcher.end();
            while (start < source.length() && Character.isWhitespace(source.charAt(start))) {
                start++;
            }
            int end = resolvableExpressionEnd(source, start);
            if (end > start) {
                result.computeIfAbsent(matcher.group(1), ignored -> new ArrayList<>())
                        .add(new Assignment(
                                source.substring(start, end),
                                matcher.start(),
                                scopeStart(functions, matcher.start())
                        ));
            }
        }
        Map<String, List<Assignment>> immutable = new LinkedHashMap<>();
        result.forEach((name, values) -> immutable.put(name, List.copyOf(values)));
        return Map.copyOf(immutable);
    }

    private int resolvableExpressionEnd(String source, int start) {
        if (start >= source.length()) {
            return -1;
        }
        char first = source.charAt(start);
        if (first == '\'' || first == '"' || first == '`') {
            boolean escaped = false;
            for (int index = start + 1; index < source.length(); index++) {
                char current = source.charAt(index);
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == first) {
                    return index + 1;
                } else if (first != '`' && (current == '\r' || current == '\n')) {
                    return -1;
                }
            }
            return -1;
        }
        Matcher identifier = IDENTIFIER.matcher(source);
        identifier.region(start, source.length());
        return identifier.lookingAt() ? identifier.end() : -1;
    }

    private Map<String, List<ClientBase>> clientBases(
            String source,
            Map<String, List<Assignment>> expressions,
            List<FunctionSpan> functions
    ) {
        Map<String, List<ClientBase>> result = new HashMap<>();
        Matcher matcher = CLIENT_FACTORY.matcher(source);
        while (matcher.find()) {
            int scopeStart = scopeStart(functions, matcher.start());
            resolveRoute(matcher.group(2), expressions, matcher.start(), scopeStart, new LinkedHashSet<>())
                    .ifPresent(path -> result.computeIfAbsent(matcher.group(1), ignored -> new ArrayList<>())
                            .add(new ClientBase(path, matcher.start(), scopeStart)));
        }
        Map<String, List<ClientBase>> immutable = new LinkedHashMap<>();
        result.forEach((name, values) -> immutable.put(name, List.copyOf(values)));
        return Map.copyOf(immutable);
    }

    private Optional<String> resolveRoute(
            String rawExpression,
            Map<String, List<Assignment>> expressions,
            int beforeOffset,
            int scopeStart,
            Set<String> visiting
    ) {
        String expression = trimExpression(rawExpression);
        if (expression.isBlank()) {
            return Optional.empty();
        }
        if (IDENTIFIER.matcher(expression).matches()) {
            if (!visiting.add(expression)) {
                return Optional.empty();
            }
            Optional<Assignment> assigned = assignmentAt(
                    expressions.get(expression), beforeOffset, scopeStart
            );
            Optional<String> resolved = assigned.isEmpty()
                    ? Optional.empty()
                    : resolveRoute(
                            assigned.orElseThrow().expression(),
                            expressions,
                            assigned.orElseThrow().offset(),
                            scopeStart,
                            visiting
                    );
            visiting.remove(expression);
            return resolved;
        }
        List<String> concatenated = splitTopLevel(expression, '+');
        if (concatenated.size() > 1) {
            StringBuilder joined = new StringBuilder();
            for (String part : concatenated) {
                Optional<String> value = resolveRoute(
                        part, expressions, beforeOffset, scopeStart, visiting
                );
                if (value.isEmpty()) {
                    return Optional.empty();
                }
                joined.append(value.orElseThrow());
            }
            return localApiRoute(joined.toString());
        }
        if (isQuoted(expression)) {
            return localApiRoute(unquote(expression));
        }
        if (expression.startsWith("`") && expression.endsWith("`")) {
            return localApiRoute(resolveTemplate(
                    expression.substring(1, expression.length() - 1),
                    expressions,
                    beforeOffset,
                    scopeStart,
                    visiting
            ));
        }
        return Optional.empty();
    }

    private Optional<Assignment> assignmentAt(
            List<Assignment> assignments,
            int beforeOffset,
            int scopeStart
    ) {
        if (assignments == null) {
            return Optional.empty();
        }
        Optional<Assignment> scoped = assignments.stream()
                .filter(assignment -> assignment.scopeStart() == scopeStart)
                .filter(assignment -> assignment.offset() < beforeOffset)
                .max(Comparator.comparingInt(Assignment::offset));
        if (scoped.isPresent() || scopeStart < 0) {
            return scoped;
        }
        return assignments.stream()
                .filter(assignment -> assignment.scopeStart() < 0)
                .filter(assignment -> assignment.offset() < beforeOffset)
                .max(Comparator.comparingInt(Assignment::offset));
    }

    private Optional<ClientBase> clientBaseAt(
            List<ClientBase> bases,
            int beforeOffset,
            int scopeStart
    ) {
        if (bases == null) {
            return Optional.empty();
        }
        Optional<ClientBase> scoped = bases.stream()
                .filter(base -> base.scopeStart() == scopeStart)
                .filter(base -> base.offset() < beforeOffset)
                .max(Comparator.comparingInt(ClientBase::offset));
        if (scoped.isPresent() || scopeStart < 0) {
            return scoped;
        }
        return bases.stream()
                .filter(base -> base.scopeStart() < 0)
                .filter(base -> base.offset() < beforeOffset)
                .max(Comparator.comparingInt(ClientBase::offset));
    }

    private String resolveTemplate(
            String template,
            Map<String, List<Assignment>> expressions,
            int beforeOffset,
            int scopeStart,
            Set<String> visiting
    ) {
        StringBuilder result = new StringBuilder();
        int index = 0;
        while (index < template.length()) {
            int placeholder = template.indexOf("${", index);
            if (placeholder < 0) {
                result.append(template.substring(index));
                break;
            }
            result.append(template, index, placeholder);
            int end = matchingExpressionEnd(template, placeholder + 2);
            if (end < 0) {
                return result.toString();
            }
            String expression = template.substring(placeholder + 2, end).strip();
            result.append(resolveTemplateExpression(
                    expression, expressions, beforeOffset, scopeStart, visiting
            ));
            index = end + 1;
        }
        return result.toString();
    }

    private String resolveTemplateExpression(
            String expression,
            Map<String, List<Assignment>> expressions,
            int beforeOffset,
            int scopeStart,
            Set<String> visiting
    ) {
        String normalized = expression.toLowerCase(Locale.ROOT);
        if (normalized.contains("baseurl") || normalized.contains("base_url")
                || normalized.equals("origin") || normalized.equals("host")) {
            return "";
        }
        if (IDENTIFIER.matcher(expression).matches()) {
            return resolveRoute(expression, expressions, beforeOffset, scopeStart, visiting)
                    .orElse("{" + expression + "}");
        }
        Matcher encoded = Pattern.compile("(?:encodeURIComponent\\s*\\()?([A-Za-z_$][\\w$]*)").matcher(expression);
        if (encoded.find()) {
            return "{" + encoded.group(1) + "}";
        }
        Matcher property = Pattern.compile("([A-Za-z_$][\\w$]*)$").matcher(expression);
        return property.find() ? "{" + property.group(1) + "}" : "{param}";
    }

    private Optional<String> localApiRoute(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String normalized = value.replace("\\/", "/");
        int api = normalized.indexOf("/api/");
        if (api < 0) {
            return normalized.startsWith("/") ? Optional.of(normalized) : Optional.empty();
        }
        return Optional.of(normalized.substring(api));
    }

    private String combineRoute(String base, String route) {
        if (route.startsWith("/api/")) {
            return route;
        }
        return (base == null ? "" : base) + (route.startsWith("/") ? route : "/" + route);
    }

    private String normalizeRoute(String value) {
        String route = value.strip().replaceAll("[?#].*$", "").replaceAll("/+", "/");
        if (!route.startsWith("/")) {
            route = "/" + route;
        }
        if (route.length() > 1 && route.endsWith("/")) {
            route = route.substring(0, route.length() - 1);
        }
        return route;
    }

    private List<FunctionSpan> functionSpans(String source) {
        List<FunctionSpan> result = new ArrayList<>();
        collectFunctionSpans(source, FUNCTION_DECLARATION, result);
        collectFunctionSpans(source, ARROW_FUNCTION, result);
        return result.stream()
                .sorted(Comparator.comparingInt(FunctionSpan::start))
                .toList();
    }

    private void collectFunctionSpans(String source, Pattern pattern, List<FunctionSpan> result) {
        Matcher matcher = pattern.matcher(source);
        while (matcher.find()) {
            int open = source.indexOf('{', matcher.start());
            if (open < 0) {
                continue;
            }
            int close = matchingBrace(source, open);
            if (close > open) {
                result.add(new FunctionSpan(matcher.group(1), matcher.start(), close));
            }
        }
    }

    private Optional<FunctionSpan> enclosingFunction(List<FunctionSpan> functions, int offset) {
        return functions.stream()
                .filter(function -> function.start() <= offset && offset <= function.end())
                .max(Comparator.comparingInt(FunctionSpan::start));
    }

    private int scopeStart(List<FunctionSpan> functions, int offset) {
        return enclosingFunction(functions, offset)
                .map(FunctionSpan::start)
                .orElse(-1);
    }

    private Optional<CallArguments> callArguments(String source, int openParenthesis) {
        int close = matchingDelimiter(source, openParenthesis, '(', ')');
        if (close < 0) {
            return Optional.empty();
        }
        return Optional.of(new CallArguments(
                splitTopLevel(source.substring(openParenthesis + 1, close), ',')
        ));
    }

    private List<String> splitTopLevel(String value, char delimiter) {
        List<String> result = new ArrayList<>();
        int start = 0;
        int round = 0;
        int square = 0;
        int curly = 0;
        char quote = 0;
        boolean escaped = false;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (quote != 0) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    quote = 0;
                }
                continue;
            }
            if (current == '\'' || current == '"' || current == '`') {
                quote = current;
                continue;
            }
            if (current == '(') round++;
            else if (current == ')') round--;
            else if (current == '[') square++;
            else if (current == ']') square--;
            else if (current == '{') curly++;
            else if (current == '}') curly--;
            else if (current == delimiter && round == 0 && square == 0 && curly == 0) {
                result.add(value.substring(start, index).strip());
                start = index + 1;
            }
        }
        result.add(value.substring(start).strip());
        return result;
    }

    private int matchingBrace(String source, int open) {
        return matchingDelimiter(source, open, '{', '}');
    }

    private int matchingDelimiter(String source, int open, char opening, char closing) {
        int depth = 0;
        char quote = 0;
        boolean escaped = false;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int index = open; index < source.length(); index++) {
            char current = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : 0;
            if (lineComment) {
                if (current == '\n') lineComment = false;
                continue;
            }
            if (blockComment) {
                if (current == '*' && next == '/') {
                    blockComment = false;
                    index++;
                }
                continue;
            }
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (current == '\\') escaped = true;
                else if (current == quote) quote = 0;
                continue;
            }
            if (current == '/' && next == '/') {
                lineComment = true;
                index++;
                continue;
            }
            if (current == '/' && next == '*') {
                blockComment = true;
                index++;
                continue;
            }
            if (current == '\'' || current == '"' || current == '`') {
                quote = current;
                continue;
            }
            if (current == opening) depth++;
            else if (current == closing && --depth == 0) return index;
        }
        return -1;
    }

    private int matchingExpressionEnd(String value, int start) {
        int depth = 0;
        for (int index = start; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '{' || current == '(' || current == '[') depth++;
            else if (current == '}' && depth == 0) return index;
            else if (current == '}' || current == ')' || current == ']') depth--;
        }
        return -1;
    }

    private String trimExpression(String value) {
        String result = value == null ? "" : value.strip();
        while (result.startsWith("(") && result.endsWith(")")
                && matchingDelimiter(result, 0, '(', ')') == result.length() - 1) {
            result = result.substring(1, result.length() - 1).strip();
        }
        if (!result.isEmpty() && (result.charAt(0) == '\'' || result.charAt(0) == '"' || result.charAt(0) == '`')) {
            char quote = result.charAt(0);
            boolean escaped = false;
            for (int index = 1; index < result.length(); index++) {
                char current = result.charAt(index);
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    String remainder = result.substring(index + 1).strip();
                    if (remainder.isBlank() || !remainder.startsWith("+")) {
                        return result.substring(0, index + 1);
                    }
                    break;
                }
            }
        }
        Matcher identifier = IDENTIFIER.matcher(result);
        if (identifier.lookingAt()) {
            String remainder = result.substring(identifier.end()).strip();
            if (remainder.isBlank() || (!remainder.startsWith("+") && !remainder.startsWith("."))) {
                return identifier.group();
            }
        }
        return result;
    }

    private boolean isQuoted(String value) {
        return value.length() >= 2
                && ((value.startsWith("'") && value.endsWith("'"))
                || (value.startsWith("\"") && value.endsWith("\"")));
    }

    private String unquote(String value) {
        return value.substring(1, value.length() - 1)
                .replace("\\'", "'")
                .replace("\\\"", "\"");
    }

    private Evidence evidence(String relative, String source, int offset) {
        int lineNumber = 1;
        int lineStart = 0;
        for (int index = 0; index < Math.min(offset, source.length()); index++) {
            if (source.charAt(index) == '\n') {
                lineNumber++;
                lineStart = index + 1;
            }
        }
        int lineEnd = source.indexOf('\n', lineStart);
        if (lineEnd < 0) lineEnd = source.length();
        String excerpt = source.substring(lineStart, lineEnd).strip()
                .replaceAll("(?i)(password|secret|token)\\s*[:=]\\s*[^,;}]+", "$1=<redacted>");
        return new Evidence(relative, lineNumber, lineNumber, excerpt, "web-client-source");
    }

    private boolean hasClientSignal(String source) {
        return FETCH_CALL.matcher(source).find()
                || CLIENT_FACTORY.matcher(source).find()
                || CLIENT_METHOD.matcher(source).find();
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int separator = name.lastIndexOf('.');
        return separator < 0 ? "" : name.substring(separator + 1).toLowerCase(Locale.ROOT);
    }

    private static String readBounded(Path file, long maxBytes) throws IOException {
        if (Files.size(file) > maxBytes) {
            throw new IOException("file exceeds configured byte limit");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String safeRelative(SourceAnalysisContext context, Path path) {
        try {
            return context.relative(path);
        } catch (RuntimeException exception) {
            return path.getFileName().toString();
        }
    }

    private record ClientRequest(String functionName, String method, String path, int offset) {
    }

    private record Assignment(String expression, int offset, int scopeStart) {
    }

    private record ClientBase(String path, int offset, int scopeStart) {
    }

    private record FunctionSpan(String name, int start, int end) {
    }

    private record CallArguments(List<String> values) {
    }
}
