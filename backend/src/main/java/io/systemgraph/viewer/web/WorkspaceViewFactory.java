package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalyzerRun;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReview;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewResponse;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReview;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.service.GraphQueryService;
import io.systemgraph.viewer.service.GraphQueryService.Projection;
import io.systemgraph.viewer.service.GraphQueryService.Query;
import io.systemgraph.viewer.service.FlowProfileFactory;
import io.systemgraph.viewer.service.FlowProfileFactory.FlowProfile;
import io.systemgraph.viewer.service.FlowProfileFactory.StepProfile;
import io.systemgraph.viewer.service.NodePresentationFactory;
import io.systemgraph.viewer.service.FindingReviewService;
import io.systemgraph.viewer.service.RelationIdentity;
import io.systemgraph.viewer.service.RelationReviewService;
import io.systemgraph.viewer.service.NodePresentationFactory.DataAccess;
import io.systemgraph.viewer.service.NodePresentationFactory.FeatureContext;
import io.systemgraph.viewer.service.NodePresentationFactory.NodePresentation;
import io.systemgraph.viewer.service.SensitiveColumnClassifier;
import io.systemgraph.viewer.service.TableIdentity;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CONTROLLER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.EXTERNAL_SYSTEM;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SERVICE;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

@Component
public class WorkspaceViewFactory {
    private final GraphQueryService graphQueryService;
    private final SensitiveColumnClassifier sensitiveColumnClassifier;
    private final FlowProfileFactory flowProfileFactory;
    private final NodePresentationFactory nodePresentationFactory;
    private final FindingReviewService findingReviewService;
    private final RelationReviewService relationReviewService;

    @Autowired
    public WorkspaceViewFactory(
            GraphQueryService graphQueryService,
            SensitiveColumnClassifier sensitiveColumnClassifier,
            FlowProfileFactory flowProfileFactory,
            NodePresentationFactory nodePresentationFactory,
            FindingReviewService findingReviewService,
            RelationReviewService relationReviewService
    ) {
        this.graphQueryService = graphQueryService;
        this.sensitiveColumnClassifier = sensitiveColumnClassifier;
        this.flowProfileFactory = flowProfileFactory;
        this.nodePresentationFactory = nodePresentationFactory;
        this.findingReviewService = findingReviewService;
        this.relationReviewService = relationReviewService;
    }

    public WorkspaceViewFactory(
            GraphQueryService graphQueryService,
            SensitiveColumnClassifier sensitiveColumnClassifier,
            FlowProfileFactory flowProfileFactory,
            NodePresentationFactory nodePresentationFactory
    ) {
        this(
                graphQueryService,
                sensitiveColumnClassifier,
                flowProfileFactory,
                nodePresentationFactory,
                null,
                null
        );
    }

    public WorkspaceViewFactory(
            GraphQueryService graphQueryService,
            SensitiveColumnClassifier sensitiveColumnClassifier,
            FlowProfileFactory flowProfileFactory
    ) {
        this(
                graphQueryService,
                sensitiveColumnClassifier,
                flowProfileFactory,
                new NodePresentationFactory(flowProfileFactory),
                null,
                null
        );
    }

    public WorkspaceViewFactory(
            GraphQueryService graphQueryService,
            SensitiveColumnClassifier sensitiveColumnClassifier
    ) {
        this(graphQueryService, sensitiveColumnClassifier, new FlowProfileFactory());
    }

    WorkspaceViewFactory() {
        this(
                new GraphQueryService(),
                new SensitiveColumnClassifier(new SensitiveDataProperties(List.of(), List.of()))
        );
    }

    public WorkspaceSnapshotView create(
            Project project,
            AnalysisSnapshot snapshot,
            List<AnalysisRun> runs
    ) {
        Map<String, RelationReview> relationReviews = relationReviews(snapshot.projectId());
        AnalysisSnapshot effectiveSnapshot = effectiveSnapshot(snapshot);
        Projection projection = graphQueryService.project(effectiveSnapshot, Query.defaults());
        Map<String, NodePresentation> nodePresentations = nodePresentationFactory.create(
                effectiveSnapshot.nodes(),
                effectiveSnapshot.edges(),
                effectiveSnapshot.flows(),
                projection.nodes(),
                Set.of()
        );
        List<NodeView> nodes = projection.nodes().stream()
                .map(node -> nodeView(node, nodePresentations.get(node.id())))
                .toList();
        List<EdgeView> edges = projection.edges().stream()
                .map(edge -> edgeView(edge, reviewForEdge(edge, relationReviews)))
                .toList();
        Map<String, String> tableIds = TableIdentity.ids(
                effectiveSnapshot.nodes(),
                effectiveSnapshot.tables()
        );
        Map<String, GraphNode> nodeIndex = snapshot.nodes().stream()
                .collect(java.util.stream.Collectors.toMap(
                        GraphNode::id,
                        java.util.function.Function.identity(),
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
        List<TableView> tables = effectiveSnapshot.tables().stream()
                .map(table -> tableView(table, tableIds, nodeIndex, effectiveSnapshot.edges()))
                .toList();
        List<TableRelationView> relations = tableRelations(
                effectiveSnapshot.tables(),
                tableIds,
                relationReviews
        );
        List<RequestFlowView> flows = snapshot.flows().stream()
                .map(flow -> flowView(flow, snapshot.nodes(), effectiveSnapshot.edges()))
                .toList();
        Map<String, FindingReview> findingReviews = findingReviewService == null
                ? Map.of()
                : findingReviewService.reviews(project.id());
        List<FindingView> findings = snapshot.findings().stream()
                .map(finding -> findingView(finding, findingReviews.get(finding.id())))
                .toList();
        List<CoverageMetricView> coverage = coverageViews(snapshot.coverage());
        List<DiagnosticView> diagnostics = snapshot.diagnostics().stream().map(this::diagnosticView).toList();
        List<AnalysisRunView> analysisRuns = runs.stream()
                .map(run -> analysisRunView(run, snapshot))
                .toList();
        return new WorkspaceSnapshotView(
                project,
                new GraphView(
                        nodes,
                        edges,
                        bounds(projection)
                ),
                tables,
                relations,
                flows,
                findings,
                analysisRuns,
                coverage,
                diagnostics,
                snapshot.generatedAt(),
                snapshot.status() != io.systemgraph.viewer.domain.GraphModels.AnalysisStatus.COMPLETED
        );
    }

    public GraphQueryView graph(AnalysisSnapshot snapshot, Query query) {
        Map<String, RelationReview> relationReviews = relationReviews(snapshot.projectId());
        AnalysisSnapshot effectiveSnapshot = effectiveSnapshot(snapshot);
        Projection projection = graphQueryService.project(effectiveSnapshot, query);
        LinkedHashMap<String, GraphNode> requestedNodes = new LinkedHashMap<>();
        projection.nodes().forEach(node -> requestedNodes.putIfAbsent(node.id(), node));
        projection.matches().forEach(node -> requestedNodes.putIfAbsent(node.id(), node));
        Set<String> featureNodeIds = projection.matches().stream()
                .map(GraphNode::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (!query.rootId().isBlank()) {
            featureNodeIds.add(query.rootId());
        }
        Map<String, NodePresentation> nodePresentations = nodePresentationFactory.create(
                effectiveSnapshot.nodes(),
                effectiveSnapshot.edges(),
                effectiveSnapshot.flows(),
                requestedNodes.values(),
                featureNodeIds
        );
        return new GraphQueryView(
                new GraphView(
                        projection.nodes().stream()
                                .map(node -> nodeView(node, nodePresentations.get(node.id())))
                                .toList(),
                        projection.edges().stream()
                                .map(edge -> edgeView(edge, reviewForEdge(edge, relationReviews)))
                                .toList(),
                        bounds(projection)
                ),
                projection.matches().stream()
                        .map(node -> nodeView(node, nodePresentations.get(node.id())))
                        .toList(),
                projection.totalMatches(),
                graphQueryService.layerCounts(effectiveSnapshot),
                graphQueryService.derivationCounts(effectiveSnapshot)
        );
    }

    private Map<String, RelationReview> relationReviews(String projectId) {
        return relationReviewService == null
                ? Map.of()
                : relationReviewService.reviews(projectId);
    }

    private RelationReview reviewForEdge(
            GraphEdge edge,
            Map<String, RelationReview> relationReviews
    ) {
        return RelationIdentity.isInferred(edge.derivation())
                ? relationReviews.get(edge.id())
                : null;
    }

    private AnalysisSnapshot effectiveSnapshot(AnalysisSnapshot snapshot) {
        return relationReviewService == null
                ? snapshot
                : relationReviewService.applyVisibility(snapshot);
    }

    private GraphBoundsView bounds(Projection projection) {
        return new GraphBoundsView(
                projection.nodes().size(),
                projection.totalNodes(),
                projection.edges().size(),
                projection.totalEdges(),
                projection.maxDepth(),
                projection.truncated(),
                projection.reason()
        );
    }

    private NodeView nodeView(GraphNode node, NodePresentation presentation) {
        Map<String, Object> metadata = new LinkedHashMap<>(node.attributes());
        String description = stringAttribute(metadata.remove("description"));
        double confidence = numberAttribute(metadata.remove("confidence"), 1);
        String risk = stringAttribute(metadata.remove("risk"));
        return new NodeView(
                node.id(),
                wireKind(node.type()),
                node.label(),
                node.qualifiedName(),
                layer(node),
                stringAttribute(metadata.remove("package")),
                description,
                risk,
                confidence,
                evidenceViews(node.id(), node.evidence(), "source-analysis"),
                Map.copyOf(metadata),
                presentation == null ? null : presentationView(presentation)
        );
    }

    private NodePresentationView presentationView(NodePresentation presentation) {
        return new NodePresentationView(
                presentation.displayName(),
                presentation.graphLabel(),
                presentation.role(),
                presentation.owner(),
                presentation.signature(),
                presentation.module(),
                presentation.summary(),
                presentation.entrypoints(),
                presentation.dataAccesses().stream().map(this::dataAccessView).toList(),
                presentation.incomingCount(),
                presentation.outgoingCount(),
                presentation.featureCount(),
                presentation.features().stream().map(this::featureContextView).toList()
        );
    }

    private DataAccessView dataAccessView(DataAccess access) {
        return new DataAccessView(
                access.nodeId(),
                access.label(),
                access.qualifiedName(),
                access.operations()
        );
    }

    private FeatureContextView featureContextView(FeatureContext context) {
        return new FeatureContextView(
                context.flowId(),
                context.title(),
                context.entrypoint(),
                context.summary()
        );
    }

    private EdgeView edgeView(GraphEdge edge, RelationReview review) {
        Map<String, Object> metadata = new LinkedHashMap<>(edge.attributes());
        metadata.putIfAbsent("originalDerivation", edge.derivation());
        RelationReviewMetadata reviewMetadata = relationReviewMetadata(
                review,
                RelationIdentity.isInferred(edge.derivation())
        );
        return new EdgeView(
                edge.id(),
                edge.source(),
                edge.target(),
                wireKind(edge.type()),
                stringAttribute(metadata.remove("label")),
                publicDerivation(edge),
                edge.confidence(),
                evidenceViews(edge.id(), edge.evidence(), edge.derivation().toLowerCase(Locale.ROOT)),
                Map.copyOf(metadata),
                reviewMetadata.decision(),
                reviewMetadata.storedDecision(),
                reviewMetadata.note(),
                reviewMetadata.reviewedAt(),
                reviewMetadata.expiresAt(),
                reviewMetadata.expired()
        );
    }

    private RelationReviewMetadata relationReviewMetadata(
            RelationReview review,
            boolean reviewable
    ) {
        if (!reviewable) {
            return RelationReviewMetadata.none();
        }
        if (review == null || relationReviewService == null) {
            return RelationReviewMetadata.defaults();
        }
        boolean expired = relationReviewService.isExpired(review);
        return new RelationReviewMetadata(
                relationReviewService.effectiveDecision(review).wireValue(),
                review.decision().wireValue(),
                review.note(),
                Instant.EPOCH.equals(review.updatedAt()) ? null : review.updatedAt(),
                review.expiresAt(),
                expired
        );
    }

    private String publicDerivation(GraphEdge edge) {
        if (Boolean.TRUE.equals(edge.attributes().get("runtimeObserved"))) {
            return "OBSERVED";
        }
        String value = edge.derivation().toLowerCase(Locale.ROOT);
        if (value.contains("jdbc") || value.contains("declared") || value.contains("ddl")) {
            return "DECLARED";
        }
        if (value.contains("inference") || value.contains("heuristic")) {
            return "INFERRED";
        }
        if (value.contains("runtime")) {
            return "OBSERVED";
        }
        return "STATIC";
    }

    private TableView tableView(
            TableInfo table,
            Map<String, String> tableIds,
            Map<String, GraphNode> nodeIndex,
            List<GraphEdge> edges
    ) {
        String id = TableIdentity.id(table, tableIds);
        int reads = 0;
        int writes = 0;
        for (GraphEdge edge : edges) {
            if (!edge.target().equals(id)) {
                continue;
            }
            if ("reads".equalsIgnoreCase(edge.type())) {
                reads++;
            } else if ("writes".equalsIgnoreCase(edge.type())) {
                writes++;
            }
        }
        GraphNode tableNode = nodeIndex.get(id);
        Set<String> foreignKeyColumns = table.relations().stream()
                .filter(relation -> "FOREIGN_KEY".equals(wireKind(relation.type())))
                .map(RelationInfo::sourceColumn)
                .filter(column -> column != null && !column.isBlank())
                .map(column -> column.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        return new TableView(
                id,
                table.schema() == null ? "" : table.schema(),
                table.name(),
                table.remarks(),
                table.columns().stream()
                        .map(column -> columnView(column, foreignKeyColumns))
                        .toList(),
                null,
                reads,
                writes,
                writes > 2 ? "high" : reads + writes > 0 ? "medium" : "low",
                tableNode == null
                        ? List.of()
                        : evidenceViews(id, tableNode.evidence(), "table-analysis"),
                List.of(table.type() == null ? "table" : table.type().toLowerCase(Locale.ROOT))
        );
    }

    private ColumnView columnView(ColumnInfo column, Set<String> foreignKeyColumns) {
        return new ColumnView(
                column.name(),
                column.dataType(),
                column.nullable(),
                column.primaryKey(),
                foreignKeyColumns.contains(column.name().toLowerCase(Locale.ROOT)),
                column.defaultValue(),
                column.remarks(),
                sensitiveColumnClassifier.isSensitive(column)
        );
    }

    List<TableRelationView> tableRelations(
            List<TableInfo> tables,
            Map<String, String> tableIds
    ) {
        return tableRelations(tables, tableIds, Map.of());
    }

    private List<TableRelationView> tableRelations(
            List<TableInfo> tables,
            Map<String, String> tableIds,
            Map<String, RelationReview> relationReviews
    ) {
        Map<String, TableRelationView> result = new LinkedHashMap<>();
        for (TableInfo table : tables) {
            for (RelationInfo relation : table.relations()) {
                String source = TableIdentity.resolve(table.schema(), relation.sourceTable(), tableIds);
                String target = TableIdentity.resolve(table.schema(), relation.targetTable(), tableIds);
                String relationId = RelationIdentity.tableRelationId(table, relation, tableIds);
                RelationReview review = RelationIdentity.isInferred(relation.derivation())
                        ? relationReviews.get(relationId)
                        : null;
                if (relationReviewService != null && relationReviewService.isHidden(review)) {
                    continue;
                }
                RelationReviewMetadata reviewMetadata = relationReviewMetadata(
                        review,
                        RelationIdentity.isInferred(relation.derivation())
                );
                TableRelationView candidate = new TableRelationView(
                        relationId,
                        source,
                        target,
                        relation.sourceColumn() == null ? List.of() : List.of(relation.sourceColumn()),
                        relation.targetColumn() == null ? List.of() : List.of(relation.targetColumn()),
                        wireKind(relation.type()),
                        RelationIdentity.isInferred(relation.derivation())
                                ? "INFERRED"
                                : "DECLARED",
                        relation.confidence(),
                        evidenceViews(
                                relationId,
                                relation.evidence(),
                                relation.derivation().toLowerCase(Locale.ROOT)
                        ),
                        reviewMetadata.decision(),
                        reviewMetadata.storedDecision(),
                        reviewMetadata.note(),
                        reviewMetadata.reviewedAt(),
                        reviewMetadata.expiresAt(),
                        reviewMetadata.expired()
                );
                result.merge(relationId, candidate, this::mergeTableRelation);
            }
        }
        return List.copyOf(result.values());
    }

    private TableRelationView mergeTableRelation(TableRelationView first, TableRelationView second) {
        Map<String, EvidenceView> evidence = new LinkedHashMap<>();
        first.evidence().forEach(item -> evidence.put(item.id(), item));
        second.evidence().forEach(item -> evidence.putIfAbsent(item.id(), item));
        return new TableRelationView(
                first.id(),
                first.sourceTable(),
                first.targetTable(),
                mergeColumnPairs(first.sourceColumns(), second.sourceColumns()),
                mergeColumnPairs(first.targetColumns(), second.targetColumns()),
                first.kind(),
                "DECLARED".equals(first.derivation()) || "DECLARED".equals(second.derivation())
                        ? "DECLARED"
                        : first.derivation(),
                Math.max(first.confidence(), second.confidence()),
                List.copyOf(evidence.values()),
                first.reviewDecision(),
                first.reviewStoredDecision(),
                first.reviewNote(),
                first.reviewedAt(),
                first.reviewExpiresAt(),
                first.reviewExpired()
        );
    }

    private List<String> mergeColumnPairs(List<String> first, List<String> second) {
        List<String> result = new ArrayList<>(first);
        for (String value : second) {
            if (!result.contains(value)) {
                result.add(value);
            }
        }
        return List.copyOf(result);
    }

    private RequestFlowView flowView(
            FlowInfo flow,
            List<GraphNode> nodes,
            List<GraphEdge> edges
    ) {
        Map<String, GraphNode> nodeIndex = new LinkedHashMap<>();
        nodes.forEach(node -> nodeIndex.put(node.id(), node));
        FlowProfile profile = flowProfileFactory.create(flow, nodes, edges);
        Map<String, StepProfile> stepProfiles = profile.steps().stream()
                .collect(Collectors.toMap(
                        StepProfile::nodeId,
                        java.util.function.Function.identity(),
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
        List<FlowStepView> steps = new ArrayList<>();
        int order = 1;
        for (FlowStep step : flow.steps()) {
            GraphNode node = nodeIndex.get(step.nodeId());
            StepProfile stepProfile = stepProfiles.get(step.nodeId());
            steps.add(new FlowStepView(
                    flow.id() + ":step:" + order,
                    order++,
                    step.nodeId(),
                    wireKind(step.type()),
                    step.label(),
                    stepProfile == null
                            ? node == null ? null : stringAttribute(node.attributes().get("description"))
                            : stepProfile.detail(),
                    stepProfile == null
                            ? node == null ? null : firstAttribute(
                                    node.attributes(),
                                    "operation",
                                    "command",
                                    "httpMethod"
                            )
                            : stepProfile.operation(),
                    stepProfile == null ? 0 : stepProfile.depth(),
                    stepProfile == null ? null : stepProfile.relation(),
                    null,
                    flow.confidence(),
                    node == null
                            ? List.of()
                            : evidenceViews(step.nodeId(), node.evidence(), "source-analysis")
            ));
        }
        return new RequestFlowView(
                flow.id(),
                profile.title(),
                profile.method(),
                profile.entrypoint(),
                profile.summary(),
                profile.handler(),
                profile.module(),
                profile.clients(),
                profile.methods(),
                profile.services(),
                profile.persistence(),
                profile.resources(),
                profile.operations(),
                "STRUCTURAL",
                List.copyOf(steps),
                flow.executionObserved() ? List.of("static", "runtime") : List.of("static"),
                flow.confidence(),
                flow.executionObserved()
        );
    }

    private FindingView findingView(Finding finding, FindingReview review) {
        FindingReviewResponse reviewResponse = review == null || findingReviewService == null
                ? null
                : findingReviewService.response(review);
        return new FindingView(
                finding.id(),
                normalizeSeverity(finding.severity()),
                finding.category(),
                finding.title(),
                finding.description(),
                reviewResponse == null
                        ? "open"
                        : reviewResponse.effectiveStatus().wireValue(),
                finding.affectedNodeIds(),
                evidenceViews(finding.id(), finding.evidence(), "analysis-diagnostic"),
                finding.recommendation(),
                reviewResponse == null ? "open" : reviewResponse.status().wireValue(),
                review == null ? null : review.note(),
                review == null || Instant.EPOCH.equals(review.updatedAt()) ? null : review.updatedAt(),
                reviewResponse == null ? null : reviewResponse.expiresAt(),
                reviewResponse != null && reviewResponse.expired()
        );
    }

    private DiagnosticView diagnosticView(Diagnostic diagnostic) {
        Evidence evidence = diagnostic.evidence();
        String evidenceIdentity = evidence == null
                ? ""
                : String.join(
                        ":",
                        evidence.relativePath(),
                        String.valueOf(evidence.startLine()),
                        String.valueOf(evidence.endLine())
                );
        return new DiagnosticView(
                stableId(
                        "diagnostic",
                        String.join(
                                ":",
                                diagnostic.analyzerId(),
                                diagnostic.code(),
                                diagnostic.message(),
                                evidenceIdentity
                        )
                ),
                diagnostic.severity().name().toLowerCase(Locale.ROOT),
                diagnostic.code(),
                diagnostic.message(),
                diagnostic.analyzerId(),
                evidence == null ? null : evidence.relativePath(),
                evidence == null ? null : evidence.startLine(),
                null
        );
    }

    private AnalysisRunView analysisRunView(AnalysisRun run, AnalysisSnapshot latestSnapshot) {
        boolean embeddedResult = run.coverage() != null;
        AnalysisSnapshot fallback = !embeddedResult
                && run.snapshotId() != null
                && run.snapshotId().equals(latestSnapshot.id())
                ? latestSnapshot
                : null;
        Coverage coverage = embeddedResult ? run.coverage() : fallback == null ? null : fallback.coverage();
        List<AnalyzerRun> analyzerRuns = embeddedResult
                ? run.analyzerRuns()
                : fallback == null ? List.of() : fallback.analyzerRuns();
        List<Diagnostic> diagnostics = embeddedResult
                ? run.diagnostics()
                : fallback == null ? List.of() : fallback.diagnostics();
        Map<String, Long> timings = embeddedResult
                ? run.timingsMillis()
                : fallback == null ? Map.of() : fallback.timingsMillis();
        long duration = run.completedAt() == null
                ? 0
                : Math.max(0, run.completedAt().toEpochMilli() - run.startedAt().toEpochMilli());
        return new AnalysisRunView(
                run.id(),
                run.startedAt(),
                run.completedAt(),
                run.status(),
                "manual",
                null,
                run.completedAt() == null ? null : duration / 1000.0,
                run.message(),
                coverage == null
                        ? List.of()
                        : coverageViews(coverage),
                analyzerRuns.stream()
                        .map(analyzer -> new AnalyzerExecutionView(
                                analyzer.analyzerId(),
                                analyzer.status(),
                                analyzer.detected(),
                                analyzer.confidence(),
                                analyzer.nodesProduced(),
                                analyzer.edgesProduced(),
                                analyzer.durationMillis()
                        )).toList(),
                diagnostics.stream().map(this::diagnosticView).toList(),
                timings
        );
    }

    private List<CoverageMetricView> coverageViews(Coverage coverage) {
        if (coverage == null) {
            return List.of();
        }
        return List.of(
                new CoverageMetricView(
                        "source-files", "소스 파일",
                        coverage.filesAnalyzed(), coverage.filesDiscovered(), "개",
                        "코드 파일 중 실제 처리한 파일",
                        true
                ),
                new CoverageMetricView(
                        "unsupported-files", "미지원 코드",
                        coverage.filesUnsupported(), 0, "개",
                        coverage.filesUnsupported() > 0
                                ? "감지된 분석기가 해석할 수 없는 코드 파일"
                                : null,
                        false
                ),
                new CoverageMetricView(
                        "analyzers", "분석기",
                        coverage.analyzersSucceeded(), coverage.analyzersDetected(), "개",
                        coverage.analyzersFailed() > 0 ? coverage.analyzersFailed() + "개 분석기 실패" : null,
                        true
                ),
                new CoverageMetricView(
                        "endpoints", "Endpoint",
                        coverage.endpointsDetected(), 0, "개", "감지된 항목 수", false
                ),
                new CoverageMetricView(
                        "sql", "SQL 문",
                        coverage.sqlStatementsDetected(), 0, "개", "감지된 항목 수", false
                ),
                new CoverageMetricView(
                        "tables", "테이블",
                        coverage.tablesDetected(), 0, "개", "감지된 항목 수", false
                )
        );
    }

    private List<EvidenceView> evidenceViews(String owner, List<Evidence> evidence, String detector) {
        List<EvidenceView> result = new ArrayList<>();
        for (int index = 0; index < evidence.size(); index++) {
            Evidence item = evidence.get(index);
            result.add(new EvidenceView(
                    stableId(
                            "evidence",
                            String.join(
                                    ":",
                                    owner,
                                    item.relativePath(),
                                    String.valueOf(item.startLine()),
                                    String.valueOf(item.endLine()),
                                    String.valueOf(item.excerpt())
                            )
                    ),
                    item.relativePath(),
                    item.startLine(),
                    item.endLine(),
                    item.excerpt(),
                    item.detector() == null ? detector : item.detector()
            ));
        }
        return List.copyOf(result);
    }

    private String stableId(String namespace, String identity) {
        return namespace + ":" + UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private String stringAttribute(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String firstAttribute(Map<String, Object> attributes, String... keys) {
        for (String key : keys) {
            String value = stringAttribute(attributes.get(key));
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private double numberAttribute(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private String normalizeSeverity(String severity) {
        if (severity == null) {
            return "info";
        }
        return switch (severity.toLowerCase(Locale.ROOT)) {
            case "critical", "high", "medium", "low", "info" -> severity.toLowerCase(Locale.ROOT);
            case "error" -> "high";
            case "warning" -> "medium";
            default -> "info";
        };
    }

    private String layer(String type) {
        if (CLIENT_REQUEST.equals(type)) {
            return "Client";
        }
        if (ENDPOINT.equals(type) || CONTROLLER.equals(type)) {
            return "API";
        }
        if (SERVICE.equals(type) || METHOD.equals(type)) {
            return "Application";
        }
        if (MAPPER.equals(type)) {
            return "Persistence";
        }
        if (SQL_STATEMENT.equals(type)) {
            return "SQL";
        }
        if (TABLE.equals(type) || COLUMN.equals(type)) {
            return "Database";
        }
        if (EXTERNAL_SYSTEM.equals(type)) {
            return "External";
        }
        return "Custom";
    }

    private String layer(GraphNode node) {
        if (METHOD.equals(node.type())
                && MAPPER.equals(String.valueOf(node.attributes().get("ownerType")))) {
            return "Persistence";
        }
        return layer(node.type());
    }

    private String wireKind(String value) {
        return value == null
                ? "UNKNOWN"
                : value.toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private record RelationReviewMetadata(
            String decision,
            String storedDecision,
            String note,
            Instant reviewedAt,
            Instant expiresAt,
            boolean expired
    ) {
        private static RelationReviewMetadata none() {
            return new RelationReviewMetadata(
                    null,
                    null,
                    null,
                    null,
                    null,
                    false
            );
        }

        private static RelationReviewMetadata defaults() {
            return new RelationReviewMetadata(
                    "default",
                    "default",
                    null,
                    null,
                    null,
                    false
            );
        }
    }

    public record WorkspaceSnapshotView(
            Project project,
            GraphView graph,
            List<TableView> tables,
            List<TableRelationView> tableRelations,
            List<RequestFlowView> flows,
            List<FindingView> findings,
            List<AnalysisRunView> analyses,
            List<CoverageMetricView> coverage,
            List<DiagnosticView> diagnostics,
            Instant generatedAt,
            boolean partial
    ) {
    }

    public record GraphView(
            List<NodeView> nodes,
            List<EdgeView> edges,
            GraphBoundsView bounds
    ) {
    }

    public record GraphQueryView(
            GraphView graph,
            List<NodeView> matches,
            int totalMatches,
            Map<String, Integer> layerCounts,
            Map<String, Integer> derivationCounts
    ) {
    }

    public record GraphBoundsView(
            int displayedNodes,
            int totalNodes,
            int displayedEdges,
            int totalEdges,
            int maxDepth,
            boolean truncated,
            String reason
    ) {
    }

    public record NodeView(
            String id,
            String kind,
            String label,
            String qualifiedName,
            String layer,
            String packageName,
            String description,
            String risk,
            double confidence,
            List<EvidenceView> evidence,
            Map<String, Object> metadata,
            NodePresentationView presentation
    ) {
    }

    public record NodePresentationView(
            String displayName,
            String graphLabel,
            String role,
            String owner,
            String signature,
            String module,
            String summary,
            List<String> entrypoints,
            List<DataAccessView> dataAccesses,
            int incomingCount,
            int outgoingCount,
            int featureCount,
            List<FeatureContextView> features
    ) {
    }

    public record DataAccessView(
            String nodeId,
            String label,
            String qualifiedName,
            List<String> operations
    ) {
    }

    public record FeatureContextView(
            String flowId,
            String title,
            String entrypoint,
            String summary
    ) {
    }

    public record EdgeView(
            String id,
            String source,
            String target,
            String kind,
            String label,
            String derivation,
            double confidence,
            List<EvidenceView> evidence,
            Map<String, Object> metadata,
            String reviewDecision,
            String reviewStoredDecision,
            String reviewNote,
            Instant reviewedAt,
            Instant reviewExpiresAt,
            boolean reviewExpired
    ) {
    }

    public record EvidenceView(
            String id,
            String path,
            Integer startLine,
            Integer endLine,
            String excerpt,
            String detector
    ) {
    }

    public record TableView(
            String id,
            String schema,
            String name,
            String comment,
            List<ColumnView> columns,
            Long rowEstimate,
            int readBy,
            int writtenBy,
            String changeRisk,
            List<EvidenceView> evidence,
            List<String> tags
    ) {
    }

    public record ColumnView(
            String name,
            String dataType,
            boolean nullable,
            boolean primaryKey,
            boolean foreignKey,
            String defaultValue,
            String comment,
            boolean sensitive
    ) {
    }

    public record TableRelationView(
            String id,
            String sourceTable,
            String targetTable,
            List<String> sourceColumns,
            List<String> targetColumns,
            String kind,
            String derivation,
            double confidence,
            List<EvidenceView> evidence,
            String reviewDecision,
            String reviewStoredDecision,
            String reviewNote,
            Instant reviewedAt,
            Instant reviewExpiresAt,
            boolean reviewExpired
    ) {
    }

    public record RequestFlowView(
            String id,
            String name,
            String method,
            String entrypoint,
            String description,
            String handler,
            String module,
            List<String> clients,
            List<String> methods,
            List<String> services,
            List<String> persistence,
            List<String> resources,
            List<String> operations,
            String semanticSource,
            List<FlowStepView> steps,
            List<String> tags,
            double confidence,
            boolean executionObserved
    ) {
    }

    public record FlowStepView(
            String id,
            int order,
            String nodeId,
            String kind,
            String label,
            String detail,
            String operation,
            int depth,
            String relation,
            Long latencyMs,
            double confidence,
            List<EvidenceView> evidence
    ) {
    }

    public record FindingView(
            String id,
            String severity,
            String category,
            String title,
            String summary,
            String status,
            List<String> affectedNodeIds,
            List<EvidenceView> evidence,
            String recommendation,
            String reviewStatus,
            String reviewNote,
            Instant reviewedAt,
            Instant reviewExpiresAt,
            boolean reviewExpired
    ) {
    }

    public record CoverageMetricView(
            String key,
            String label,
            int analyzed,
            int total,
            String unit,
            String note,
            boolean ratio
    ) {
    }

    public record DiagnosticView(
            String id,
            String level,
            String code,
            String message,
            String analyzerId,
            String path,
            Integer line,
            String suggestion
    ) {
    }

    public record AnalyzerExecutionView(
            String analyzerId,
            String status,
            boolean detected,
            double confidence,
            int nodesProduced,
            int edgesProduced,
            long durationMillis
    ) {
    }

    public record AnalysisRunView(
            String id,
            Instant startedAt,
            Instant completedAt,
            String status,
            String trigger,
            String sourceRevision,
            Double durationSeconds,
            String summary,
            List<CoverageMetricView> coverage,
            List<AnalyzerExecutionView> analyzers,
            List<DiagnosticView> diagnostics,
            Map<String, Long> timingsMillis
    ) {
    }
}
