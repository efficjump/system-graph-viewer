package io.systemgraph.viewer.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Creates local download artifacts without sending graph or source facts to another service. */
@Service
public class LocalExportService {
    private final ProjectStore store;
    private final ObjectMapper mapper;
    private final long maxBytes;

    public LocalExportService(ProjectStore store, ObjectMapper mapper, StateProperties properties) {
        this.store = store;
        this.mapper = mapper;
        this.maxBytes = properties.maxStateFileBytes();
    }

    public ExportArtifact export(String projectId, String requestedFormat) {
        Project project = store.findProject(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        AnalysisSnapshot snapshot = store.findSnapshot(projectId)
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."));
        Format format = Format.parse(requestedFormat);
        byte[] content = switch (format) {
            case JSON -> json(snapshot);
            case GRAPHML -> graphml(snapshot).getBytes(StandardCharsets.UTF_8);
            case MARKDOWN -> markdown(project, snapshot).getBytes(StandardCharsets.UTF_8);
        };
        if (content.length > maxBytes) {
            throw new IllegalStateException("The local export exceeds the configured state size limit.");
        }
        String filename = safeName(project.name()) + "-" + snapshot.id() + "." + format.extension;
        return new ExportArtifact(filename, format.mediaType, content);
    }

    private byte[] json(AnalysisSnapshot snapshot) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(snapshot);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("The analysis snapshot could not be exported as JSON.", exception);
        }
    }

    private String graphml(AnalysisSnapshot snapshot) {
        StringBuilder xml = new StringBuilder(Math.max(8_192, snapshot.nodes().size() * 160));
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<graphml xmlns=\"http://graphml.graphdrawing.org/xmlns\">\n")
                .append("  <key id=\"label\" for=\"all\" attr.name=\"label\" attr.type=\"string\"/>\n")
                .append("  <key id=\"kind\" for=\"all\" attr.name=\"kind\" attr.type=\"string\"/>\n")
                .append("  <key id=\"derivation\" for=\"edge\" attr.name=\"derivation\" attr.type=\"string\"/>\n")
                .append("  <key id=\"confidence\" for=\"edge\" attr.name=\"confidence\" attr.type=\"double\"/>\n")
                .append("  <key id=\"evidence\" for=\"all\" attr.name=\"evidence\" attr.type=\"string\"/>\n")
                .append("  <graph id=\"").append(escapeXml(snapshot.id())).append("\" edgedefault=\"directed\">\n");
        for (GraphNode node : snapshot.nodes()) {
            xml.append("    <node id=\"").append(escapeXml(node.id())).append("\">\n")
                    .append(data("label", node.label()))
                    .append(data("kind", node.type()))
                    .append(data("evidence", evidenceSummary(node.evidence())))
                    .append("    </node>\n");
        }
        for (GraphEdge edge : snapshot.edges()) {
            xml.append("    <edge id=\"").append(escapeXml(edge.id()))
                    .append("\" source=\"").append(escapeXml(edge.source()))
                    .append("\" target=\"").append(escapeXml(edge.target())).append("\">\n")
                    .append(data("label", edge.type()))
                    .append(data("kind", edge.type()))
                    .append(data("derivation", edge.derivation()))
                    .append(data("confidence", Double.toString(edge.confidence())))
                    .append(data("evidence", evidenceSummary(edge.evidence())))
                    .append("    </edge>\n");
        }
        return xml.append("  </graph>\n</graphml>\n").toString();
    }

    private String markdown(Project project, AnalysisSnapshot snapshot) {
        StringBuilder document = new StringBuilder();
        document.append("# ").append(project.name()).append(" 시스템 분석 보고서\n\n")
                .append("- 스냅샷: `").append(snapshot.id()).append("`\n")
                .append("- 생성 시각: ").append(snapshot.generatedAt()).append("\n")
                .append("- 상태: ").append(snapshot.status()).append("\n")
                .append("- 구성 요소: ").append(snapshot.nodes().size()).append("\n")
                .append("- 관계: ").append(snapshot.edges().size()).append("\n")
                .append("- 테이블: ").append(snapshot.tables().size()).append("\n")
                .append("- 요청 흐름: ").append(snapshot.flows().size()).append("\n\n")
                .append("## 요청 흐름\n\n");
        for (FlowInfo flow : snapshot.flows()) {
            document.append("### ").append(flow.name()).append("\n\n")
                    .append("- 진입점: `").append(flow.trigger()).append("`\n")
                    .append("- 신뢰도: ").append(Math.round(flow.confidence() * 100)).append("%\n")
                    .append("- 실행 관측: ").append(flow.executionObserved() ? "예" : "아니요 또는 미수집").append("\n")
                    .append("- 단계: ");
            for (int index = 0; index < flow.steps().size(); index++) {
                if (index > 0) document.append(" → ");
                document.append(flow.steps().get(index).label());
            }
            document.append("\n\n");
        }
        document.append("## 데이터 카탈로그\n\n");
        for (TableInfo table : snapshot.tables()) {
            document.append("### `").append(TableIdentity.key(table.schema(), table.name())).append("`\n\n")
                    .append(table.remarks() == null ? "설명이 없습니다." : table.remarks()).append("\n\n")
                    .append("| 컬럼 | 타입 | Null | PK |\n|---|---|---:|---:|\n");
            for (ColumnInfo column : table.columns()) {
                document.append("| `").append(column.name()).append("` | `")
                        .append(column.dataType()).append("` | ")
                        .append(column.nullable() ? "허용" : "필수").append(" | ")
                        .append(column.primaryKey() ? "예" : "아니요").append(" |\n");
            }
            document.append("\n");
        }
        document.append("## 발견사항\n\n");
        if (snapshot.findings().isEmpty()) {
            document.append("현재 스냅샷에 발견사항이 없습니다.\n");
        } else {
            for (Finding finding : snapshot.findings()) {
                document.append("### [").append(finding.severity().toUpperCase(Locale.ROOT)).append("] ")
                        .append(finding.title()).append("\n\n")
                        .append(finding.description()).append("\n\n");
                if (finding.recommendation() != null) {
                    document.append("권장 검토: ").append(finding.recommendation()).append("\n\n");
                }
                for (Evidence evidence : finding.evidence()) {
                    document.append("- `").append(evidence.relativePath());
                    if (evidence.startLine() != null) document.append(":").append(evidence.startLine());
                    document.append("`\n");
                }
                document.append("\n");
            }
        }
        document.append("\n---\n이 보고서는 로컬 분석 스냅샷에서 생성되었으며 정적 분석 한계를 함께 고려해야 합니다.\n");
        return document.toString();
    }

    private String data(String key, String value) {
        if (value == null || value.isBlank()) return "";
        return "      <data key=\"" + key + "\">" + escapeXml(value) + "</data>\n";
    }

    private String evidenceSummary(java.util.List<Evidence> evidence) {
        return evidence.stream().limit(8).map(item -> item.relativePath()
                + (item.startLine() == null ? "" : ":" + item.startLine()))
                .reduce((left, right) -> left + "; " + right).orElse("");
    }

    private String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private String safeName(String value) {
        String safe = value == null ? "system-graph" : value.strip()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9가-힣._-]+", "-")
                .replaceAll("(^-+|-+$)", "");
        return safe.isBlank() ? "system-graph" : safe;
    }

    private enum Format {
        JSON("json", "application/json"),
        GRAPHML("graphml", "application/graphml+xml"),
        MARKDOWN("md", "text/markdown; charset=UTF-8");

        private final String extension;
        private final String mediaType;

        Format(String extension, String mediaType) {
            this.extension = extension;
            this.mediaType = mediaType;
        }

        private static Format parse(String value) {
            String normalized = value == null ? "markdown" : value.strip().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "json" -> JSON;
                case "graphml" -> GRAPHML;
                case "markdown", "md" -> MARKDOWN;
                default -> throw new IllegalArgumentException("Supported export formats are markdown, json, and graphml.");
            };
        }
    }

    public record ExportArtifact(String filename, String mediaType, byte[] content) {
        public ExportArtifact {
            content = content == null ? new byte[0] : content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }
}
