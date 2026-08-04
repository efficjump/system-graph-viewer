import {
  ArrowRight,
  Boxes,
  CheckCircle2,
  Database,
  GitFork,
  Network,
  Play,
  ShieldAlert,
  Sparkles,
  Workflow,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { GraphCanvas } from '../components/GraphCanvas'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  PageHeader,
  Pagination,
  SeverityBadge,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { formatDateTime, formatNumber } from '../lib/format'
import { usePagination } from '../hooks/usePagination'

export function OverviewPage() {
  return <WorkspaceGate><OverviewContent /></WorkspaceGate>
}

function OverviewContent() {
  const workspace = useWorkspace()
  const snapshot = workspace.snapshot!
  const { startAnalysis, isAnalyzing } = workspace
  const flowPagination = usePagination(snapshot.flows, { density: 'preview' })
  const openFindings = snapshot.findings.filter((finding) => finding.status !== 'resolved')
  const sourceCoverage = snapshot.coverage.find((item) => item.key === 'source-files')
  const coverage = sourceCoverage
    ? Math.round(sourceCoverage.analyzed / Math.max(sourceCoverage.total, 1) * 100)
    : 0
  const primaryFlow = snapshot.flows[0]
  const primaryFlowNodeIds = primaryFlow?.steps
    .map((step) => step.nodeId)
    .filter((nodeId): nodeId is string => Boolean(nodeId))
    .slice(0, 9) ?? []
  const previewNodeIds = new Set(
    (primaryFlowNodeIds.length ? primaryFlowNodeIds : snapshot.graph.nodes.slice(0, 9).map((node) => node.id)),
  )
  const previewNodes = snapshot.graph.nodes.filter((node) => previewNodeIds.has(node.id))
  const previewEdges = snapshot.graph.edges.filter((edge) => previewNodeIds.has(edge.source) && previewNodeIds.has(edge.target))
  const previewLayers = [...new Set(previewNodes.map((node) => node.layer ?? 'Custom'))]
  const derivationCount = new Set(snapshot.graph.edges.map((edge) => edge.derivation)).size
  const evidenceCount = snapshot.graph.nodes.reduce((sum, node) => sum + (node.evidence?.length ?? 0), 0) +
    snapshot.graph.edges.reduce((sum, edge) => sum + edge.evidence.length, 0)
  const primaryFinding = openFindings[0]
  const healthScore = snapshot.project.healthScore
  const analysisHealthy = snapshot.diagnostics.length === 0 && coverage >= 90

  return (
    <>
      <PageHeader
        eyebrow={`${snapshot.project.name} · ${snapshot.project.branch ?? 'local'}`}
        title="시스템 개요"
        description={`마지막 분석 ${formatDateTime(snapshot.generatedAt)} · 코드와 데이터베이스에서 발견한 구조를 요약했습니다.`}
        actions={
          <Button variant="primary" onClick={() => void startAnalysis()} disabled={isAnalyzing}>
            <Play size={15} fill="currentColor" /> {isAnalyzing ? '준비 중' : '최신 상태 분석'}
          </Button>
        }
      />

      <section className="stat-grid" aria-label="분석 지표">
        <Card className="stat-card">
          <div className="stat-card__top"><span className="stat-icon stat-icon--navy"><Boxes size={18} /></span><Badge tone={coverage >= 90 ? 'success' : 'warning'}>{coverage}% 수집</Badge></div>
          <span>구성 요소</span><strong>{formatNumber(snapshot.graph.bounds.totalNodes)}</strong>
          <small>Controller부터 테이블까지</small>
        </Card>
        <Card className="stat-card">
          <div className="stat-card__top"><span className="stat-icon stat-icon--teal"><GitFork size={18} /></span><Badge tone="teal">{derivationCount}종 도출 방식</Badge></div>
          <span>관계</span><strong>{formatNumber(snapshot.graph.bounds.totalEdges)}</strong>
          <small>선언 · 정적 분석 · 추론</small>
        </Card>
        <Card className="stat-card">
          <div className="stat-card__top"><span className="stat-icon stat-icon--violet"><Database size={18} /></span><Badge tone="navy">{snapshot.tableRelations.length} 관계</Badge></div>
          <span>데이터 테이블</span><strong>{snapshot.tables.length}</strong>
          <small>FK와 SQL JOIN을 구분</small>
        </Card>
        <Card className="stat-card">
          <div className="stat-card__top"><span className="stat-icon stat-icon--coral"><ShieldAlert size={18} /></span><Badge tone="danger">{openFindings.filter((item) => item.severity === 'high' || item.severity === 'critical').length} high</Badge></div>
          <span>열린 발견사항</span><strong>{openFindings.length}</strong>
          <small>검토가 필요한 구조적 신호</small>
        </Card>
      </section>

      <div className="overview-grid">
        <Card className="overview-graph-card">
          <div className="card-heading">
            <div>
              <span className="eyebrow">Architecture map</span>
              <h2>{primaryFlow ? primaryFlow.name : '최근 스냅샷 구성 요소'}</h2>
              <p>{primaryFlow ? `${primaryFlow.entrypoint}에서 이어지는 근거 기반 경로입니다.` : '분석된 구성 요소의 일부를 표시합니다.'}</p>
            </div>
            <Link className="text-link" to="/graph">전체 그래프 <ArrowRight size={14} /></Link>
          </div>
          <GraphCanvas nodes={previewNodes} edges={previewEdges} />
          <div className="graph-legend">
            {previewLayers.map((layer) => <span key={layer}><i className={`legend-dot legend-dot--${layer.toLowerCase()}`} />{layer}</span>)}
          </div>
        </Card>

        <Card className="health-card">
          <div className="card-heading">
            <div><span className="eyebrow">Analysis health</span><h2>분석 완성도</h2></div>
            <Badge tone={coverage >= 90 ? 'success' : 'warning'}>{coverage}%</Badge>
          </div>
          <div className="health-score">
            <div className="health-score__ring" style={{ '--score': `${snapshot.project.healthScore ?? 0}%` } as React.CSSProperties}>
              <strong>{healthScore ?? '—'}</strong><span>/ 100</span>
            </div>
            <div>
              <strong>{analysisHealthy ? '분석기 실행 상태가 양호합니다.' : '진단과 coverage를 함께 확인하세요.'}</strong>
              <p>{analysisHealthy
                ? '발견된 분석기가 오류 없이 실행됐고 수집 범위도 충분합니다.'
                : `${snapshot.diagnostics.length}개 진단 메시지가 있으며, 확인된 범위의 결과만 표시합니다.`}</p>
            </div>
          </div>
          <div className="coverage-list">
            {snapshot.coverage.map((item) => {
              const percent = Math.round((item.analyzed / Math.max(item.total, 1)) * 100)
              return (
                <div key={item.key}>
                  <div><span>{item.label}</span><strong>{item.ratio === false ? item.analyzed : `${item.analyzed}/${item.total}`} {item.unit}</strong></div>
                  {item.ratio !== false && (
                    <progress value={item.analyzed} max={Math.max(item.total, 1)} aria-label={`${item.label} ${percent}%`} />
                  )}
                  {item.note && <small>{item.note}</small>}
                </div>
              )
            })}
          </div>
          {snapshot.diagnostics.length > 0 && (
            <Link className="diagnostic-link" to="/analyses">
              <ShieldAlert size={16} />
              <span><strong>{snapshot.diagnostics.length}개 진단 메시지</strong><small>부분 분석된 항목을 확인하세요.</small></span>
              <ArrowRight size={15} />
            </Link>
          )}
        </Card>
      </div>

      <div className="overview-lower-grid">
        <Card>
          <div className="card-heading">
            <div><span className="eyebrow">Critical flows</span><h2>주요 요청 흐름</h2></div>
            <Link className="text-link" to="/flows">모두 보기 <ArrowRight size={14} /></Link>
          </div>
          <div className="flow-summary-list">
            {flowPagination.items.map((flow) => (
              <Link to={`/flows?flow=${flow.id}`} key={flow.id}>
                <span className="flow-summary-list__icon"><Workflow size={18} /></span>
                <span><strong>{flow.name}</strong><small><Badge tone={flow.method === 'POST' ? 'coral' : 'navy'}>{flow.method ?? 'EVENT'}</Badge> {flow.entrypoint}</small></span>
                <span className="flow-summary-list__meta"><ConfidenceBadge value={flow.confidence} compact /><small>{flow.steps.length} steps</small></span>
                <ArrowRight size={15} />
              </Link>
            ))}
            {!snapshot.flows.length && <div className="overview-empty">발견된 요청 진입점이 없습니다.</div>}
          </div>
          <Pagination
            page={flowPagination.page}
            pageSize={flowPagination.pageSize}
            totalItems={flowPagination.totalItems}
            onPageChange={flowPagination.setPage}
            label="주요 요청 흐름"
          />
        </Card>

        <Card>
          <div className="card-heading">
            <div><span className="eyebrow">Attention needed</span><h2>주요 발견사항</h2></div>
            <Link className="text-link" to="/insights">모두 보기 <ArrowRight size={14} /></Link>
          </div>
          <div className="finding-preview-list">
            {openFindings.slice(0, 3).map((finding) => (
              <Link to={`/insights?finding=${finding.id}`} key={finding.id}>
                <SeverityBadge severity={finding.severity} />
                <span><strong>{finding.title}</strong><small>{finding.category}</small></span>
                <ArrowRight size={15} />
              </Link>
            ))}
            {!openFindings.length && <div className="overview-empty"><CheckCircle2 size={17} /> 열린 발견사항이 없습니다.</div>}
          </div>
        </Card>
      </div>

      <Card className="insight-banner">
        <div className="insight-banner__icon"><Sparkles size={21} /></div>
        <div>
          <span className="eyebrow">System insight</span>
          <h2>{primaryFinding?.title ?? '수집된 범위에서 열린 구조적 발견사항이 없습니다.'}</h2>
          <p>{primaryFinding?.summary ?? `${snapshot.flows.length}개 요청 흐름과 ${snapshot.tables.length}개 테이블을 소스 근거에 연결했습니다.`}</p>
        </div>
        <div className="insight-banner__facts">
          <span><ShieldAlert size={15} /> 진단 {snapshot.diagnostics.length}개</span>
          <span><Network size={15} /> 노드 {snapshot.graph.bounds.totalNodes}개</span>
          <span><CheckCircle2 size={15} /> 근거 {evidenceCount}개</span>
        </div>
        <Link to={primaryFinding ? `/insights?finding=${primaryFinding.id}` : '/analyses'}>
          <Button>{primaryFinding ? '발견사항 열기' : '분석 근거 확인'} <ArrowRight size={15} /></Button>
        </Link>
      </Card>
    </>
  )
}
