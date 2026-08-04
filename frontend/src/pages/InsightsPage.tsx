import {
  AlertCircle,
  ArrowRight,
  CircleDot,
  FileCode2,
  GitFork,
  Network,
  Radar,
  Search,
  ShieldCheck,
  Sparkles,
  Target,
} from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { GraphCanvas } from '../components/GraphCanvas'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  EmptyState,
  EvidenceList,
  PageHeader,
  Pagination,
  SegmentedControl,
  SeverityBadge,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { humanizeToken, severityLabel } from '../lib/format'
import { usePagination } from '../hooks/usePagination'
import { systemGraphApi } from '../services/api'
import type { Finding, Severity, SystemGraph, SystemNode } from '../types/domain'

type InsightView = 'findings' | 'impact'
type FindingFilter = 'all' | Severity
type Direction = 'both' | 'upstream' | 'downstream'

export function InsightsPage() {
  return <WorkspaceGate><InsightsContent /></WorkspaceGate>
}

function InsightsContent() {
  const { snapshot: workspaceSnapshot, selectedProjectId, dataSource } = useWorkspace()
  const snapshot = workspaceSnapshot!
  const [searchParams, setSearchParams] = useSearchParams()
  const initialFindingId = searchParams.get('finding')
  const [view, setView] = useState<InsightView>(initialFindingId ? 'findings' : 'findings')
  const [findingFilter, setFindingFilter] = useState<FindingFilter>('all')
  const [query, setQuery] = useState('')
  const [impactRootId, setImpactRootId] = useState(
    () => snapshot.graph.nodes.find((node) => node.kind.includes('TABLE'))?.id
      ?? snapshot.graph.nodes[0]?.id
      ?? '',
  )
  const [direction, setDirection] = useState<Direction>('both')
  const [depth, setDepth] = useState(3)
  const [impactSourceGraph, setImpactSourceGraph] = useState<SystemGraph>(snapshot.graph)
  const findings = snapshot.findings.filter((finding) => {
    const normalized = query.trim().toLowerCase()
    const matches = !normalized || `${finding.title} ${finding.summary} ${finding.category}`.toLowerCase().includes(normalized)
    return matches && (findingFilter === 'all' || finding.severity === findingFilter)
  })
  const selectedFindingId = searchParams.get('finding') ?? findings[0]?.id
  const selectedFinding = snapshot.findings.find((finding) => finding.id === selectedFindingId)
  const findingsPagination = usePagination(findings, {
    density: 'standard',
    resetKey: `${query}\u0000${findingFilter}`,
    initialIndex: findings.findIndex((finding) => finding.id === selectedFindingId),
  })

  useEffect(() => {
    if (view !== 'impact' || !impactRootId || !selectedProjectId || dataSource !== 'api') {
      setImpactSourceGraph(snapshot.graph)
      return
    }
    const controller = new AbortController()
    void systemGraphApi.getGraph(selectedProjectId, {
      rootId: impactRootId,
      direction: direction.toUpperCase() as 'BOTH' | 'UPSTREAM' | 'DOWNSTREAM',
      depth,
      limit: 96,
    }, controller.signal).then((result) => {
      setImpactSourceGraph(result.graph)
    }).catch((cause: unknown) => {
      if (!(cause instanceof DOMException && cause.name === 'AbortError')) {
        setImpactSourceGraph(snapshot.graph)
      }
    })
    return () => controller.abort()
  }, [dataSource, depth, direction, impactRootId, selectedProjectId, snapshot.graph, view])

  const impactGraph = useMemo(() => {
    const distances = new Map<string, number>([[impactRootId, 0]])
    let frontier = [impactRootId]
    for (let currentDepth = 1; currentDepth <= depth && frontier.length; currentDepth += 1) {
      const next: string[] = []
      for (const nodeId of frontier) {
        impactSourceGraph.edges.forEach((edge) => {
          const candidates: string[] = []
          if ((direction === 'both' || direction === 'downstream') && edge.source === nodeId) candidates.push(edge.target)
          if ((direction === 'both' || direction === 'upstream') && edge.target === nodeId) candidates.push(edge.source)
          candidates.forEach((id) => {
            if (!distances.has(id)) {
              distances.set(id, currentDepth)
              next.push(id)
            }
          })
        })
      }
      frontier = next
    }
    const nodes = impactSourceGraph.nodes.filter((node) => distances.has(node.id))
    const ids = new Set(nodes.map((node) => node.id))
    const edges = impactSourceGraph.edges.filter((edge) => ids.has(edge.source) && ids.has(edge.target))
    return { nodes, edges, distances }
  }, [depth, direction, impactRootId, impactSourceGraph.edges, impactSourceGraph.nodes])
  const impactedNodes = impactGraph.nodes
    .filter((node) => node.id !== impactRootId)
    .sort((left, right) => (
      (impactGraph.distances.get(left.id) ?? 0) - (impactGraph.distances.get(right.id) ?? 0)
    ))
  const impactPagination = usePagination(impactedNodes, {
    density: 'standard',
    resetKey: `${impactRootId}\u0000${direction}\u0000${depth}`,
  })

  const impactOptions = useMemo(() => {
    const options = new Map<string, SystemNode>()
    snapshot.graph.nodes.forEach((node) => options.set(node.id, node))
    impactSourceGraph.nodes.forEach((node) => options.set(node.id, node))
    return Array.from(options.values())
  }, [impactSourceGraph.nodes, snapshot.graph.nodes])
  const impactRoot = impactOptions.find((node) => node.id === impactRootId)
  const riskCounts = impactGraph.nodes.filter((node) => node.id !== impactRootId).reduce<Record<string, number>>((acc, node) => {
    const key = node.risk ?? 'low'
    acc[key] = (acc[key] ?? 0) + 1
    return acc
  }, {})
  const impactGuidance = impactRoot?.kind.includes('TABLE')
    ? '읽기·쓰기 Mapper, 응답 모델, 배치와 이벤트 소비자까지 함께 검토하세요.'
    : '상위 호출자와 하위 의존성을 각각 확인하고, 관계의 신뢰도와 코드 근거를 함께 검토하세요.'

  return (
    <>
      <PageHeader
        eyebrow="Change intelligence"
        title="영향도 · 발견사항"
        description="변경이 퍼지는 경로를 미리 확인하고, 분석기가 찾아낸 구조적 위험 신호를 근거와 함께 검토합니다."
        actions={
          <SegmentedControl
            label="분석 화면 선택"
            value={view}
            onChange={setView}
            options={[
              { value: 'findings', label: '발견사항', count: snapshot.findings.length },
              { value: 'impact', label: '영향도 분석' },
            ]}
          />
        }
      />

      {view === 'findings' ? (
        <>
          <section className="insight-stats" aria-label="발견사항 요약">
            {[
              { severity: 'high' as const, icon: AlertCircle, tone: 'danger' },
              { severity: 'medium' as const, icon: Target, tone: 'warning' },
              { severity: 'low' as const, icon: CircleDot, tone: 'teal' },
            ].map((item) => {
              const Icon = item.icon
              const count = snapshot.findings.filter((finding) => finding.severity === item.severity).length
              return (
                <button
                  key={item.severity}
                  className={findingFilter === item.severity ? 'is-selected' : ''}
                  aria-pressed={findingFilter === item.severity}
                  onClick={() => setFindingFilter(findingFilter === item.severity ? 'all' : item.severity)}
                >
                  <span className={`stat-icon stat-icon--${item.tone}`}><Icon size={18} /></span>
                  <span><small>{severityLabel(item.severity)} 위험</small><strong>{count}</strong></span>
                </button>
              )
            })}
            <div><span className="stat-icon stat-icon--navy"><ShieldCheck size={18} /></span><span><small>확인 완료</small><strong>{snapshot.findings.filter((finding) => finding.status !== 'open').length}</strong></span></div>
          </section>

          <div className="finding-toolbar">
            <label className="search-field search-field--wide"><Search size={16} /><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="제목, 카테고리 또는 설명 검색" /></label>
            <div className="chip-group" role="group" aria-label="심각도 필터">
              {(['all', 'high', 'medium', 'low'] as FindingFilter[]).map((item) => (
                <button key={item} className={findingFilter === item ? 'is-selected' : ''} aria-pressed={findingFilter === item} onClick={() => setFindingFilter(item)}>
                  {item === 'all' ? '전체' : severityLabel(item)}
                </button>
              ))}
            </div>
          </div>

          <div className="findings-layout">
            <Card className="findings-list">
              {findingsPagination.items.map((finding) => (
                <button
                  key={finding.id}
                  className={`finding-list__item ${selectedFinding?.id === finding.id ? 'is-selected' : ''}`}
                  aria-pressed={selectedFinding?.id === finding.id}
                  onClick={() => setSearchParams({ finding: finding.id }, { replace: true })}
                >
                  <div className="findings-list__top">
                    <SeverityBadge severity={finding.severity} />
                    <Badge tone={finding.status === 'open' ? 'warning' : finding.status === 'resolved' ? 'success' : 'muted'}>
                      {finding.status === 'open' ? '검토 필요' : finding.status === 'resolved' ? '해결됨' : '확인됨'}
                    </Badge>
                  </div>
                  <strong>{finding.title}</strong>
                  <p>{finding.summary}</p>
                  <div><span>{finding.category}</span><span><FileCode2 size={13} /> 근거 {finding.evidence.length}</span><ArrowRight size={14} /></div>
                </button>
              ))}
              {!findings.length && <EmptyState title="조건에 맞는 발견사항이 없습니다." description="다른 심각도나 검색어를 선택해 보세요." />}
              <Pagination
                page={findingsPagination.page}
                pageSize={findingsPagination.pageSize}
                totalItems={findingsPagination.totalItems}
                onPageChange={(page) => {
                  findingsPagination.setPage(page)
                  const nextFinding = findings[(page - 1) * findingsPagination.pageSize]
                  if (nextFinding) {
                    setSearchParams({ finding: nextFinding.id }, { replace: true })
                  }
                }}
                label="발견사항"
              />
            </Card>

            {selectedFinding && <FindingDetail finding={selectedFinding} nodes={snapshot.graph.nodes} />}
          </div>
        </>
      ) : (
        <>
          <Card className="impact-controls">
            <div className="impact-source">
              <label><span>변경 대상</span>
                <select value={impactRootId} onChange={(event) => setImpactRootId(event.target.value)}>
                  {impactOptions.map((node) => <option key={node.id} value={node.id}>{node.label} · {humanizeToken(node.kind)}</option>)}
                </select>
              </label>
            </div>
            <fieldset>
              <legend>탐색 방향</legend>
              <SegmentedControl
                label="영향 탐색 방향"
                value={direction}
                onChange={setDirection}
                options={[
                  { value: 'both', label: '양방향' },
                  { value: 'upstream', label: '상위 호출자' },
                  { value: 'downstream', label: '하위 의존성' },
                ]}
              />
            </fieldset>
            <label className="impact-depth"><span>최대 깊이 <strong>{depth}</strong></span><input type="range" min="1" max="6" value={depth} onChange={(event) => setDepth(Number(event.target.value))} /></label>
            <div className="impact-controls__summary"><Radar size={18} /><span><strong>{Math.max(impactGraph.nodes.length - 1, 0)}개 영향 후보</strong><small>{impactGraph.edges.length}개 연결 경로</small></span></div>
          </Card>

          <div className="impact-layout">
            <Card className="impact-graph-card">
              <div className="card-heading">
                <div><span className="eyebrow">Blast radius</span><h2>{impactRoot?.label ?? '선택 항목'} 변경 영향도</h2><p>정적 구조를 기반으로 한 후보이며 실제 런타임 동작과 다를 수 있습니다.</p></div>
                <Badge tone="warning">depth {depth}</Badge>
              </div>
              <GraphCanvas nodes={impactGraph.nodes} edges={impactGraph.edges} selectedNodeId={impactRootId} onSelectNode={setImpactRootId} />
            </Card>

            <Card className="impact-results">
              <div className="card-heading">
                <div><span className="eyebrow">Affected components</span><h2>영향 후보</h2></div>
                <Badge tone="navy">{Math.max(impactGraph.nodes.length - 1, 0)}</Badge>
              </div>
              <div className="impact-risk-summary">
                <span><i className="risk-dot risk-dot--high" /> 높은 위험 <strong>{riskCounts.high ?? 0}</strong></span>
                <span><i className="risk-dot risk-dot--medium" /> 보통 <strong>{riskCounts.medium ?? 0}</strong></span>
                <span><i className="risk-dot risk-dot--low" /> 낮음 <strong>{riskCounts.low ?? 0}</strong></span>
              </div>
              <div className="impact-node-list">
                {impactPagination.items.map((node) => (
                  <button key={node.id} onClick={() => setImpactRootId(node.id)}>
                    <span className="entity-icon"><Network size={16} /></span>
                    <span><strong>{node.label}</strong><small>{humanizeToken(node.kind)} · {impactGraph.distances.get(node.id)}단계</small></span>
                    <SeverityBadge severity={node.risk ?? 'low'} />
                    <ArrowRight size={14} />
                  </button>
                ))}
              </div>
              <Pagination
                page={impactPagination.page}
                pageSize={impactPagination.pageSize}
                totalItems={impactPagination.totalItems}
                onPageChange={impactPagination.setPage}
                label="영향 후보"
              />
            </Card>
          </div>

          <Card className="impact-guidance">
            <div className="insight-banner__icon"><Sparkles size={20} /></div>
            <div><strong>{impactRoot?.label ?? '선택 항목'} 변경 전 확인 권장</strong><p>{impactGuidance} 각 그래프 관계는 정적 분석 후보이므로 실제 동작과 함께 확인해야 합니다.</p></div>
            <Button onClick={() => setView('findings')}>관련 발견사항 <ArrowRight size={15} /></Button>
          </Card>
        </>
      )}
    </>
  )
}

function FindingDetail({ finding, nodes }: { finding: Finding; nodes: SystemNode[] }) {
  const affected = nodes.filter((node) => finding.affectedNodeIds.includes(node.id))
  return (
    <Card className="finding-detail">
      <div className="finding-detail__heading">
        <div><SeverityBadge severity={finding.severity} /><Badge>{finding.category}</Badge></div>
        <Badge tone={finding.status === 'open' ? 'warning' : finding.status === 'resolved' ? 'success' : 'muted'}>
          {finding.status === 'open' ? '검토 필요' : finding.status === 'resolved' ? '해결됨' : '확인됨'}
        </Badge>
      </div>
      <h2>{finding.title}</h2>
      <p className="finding-detail__summary">{finding.summary}</p>
      {finding.recommendation && (
        <div className="recommendation">
          <Sparkles size={18} />
          <div><strong>권장 검토 방향</strong><p>{finding.recommendation}</p></div>
        </div>
      )}
      <section className="detail-section">
        <div className="detail-section__title"><strong><GitFork size={15} /> 영향 구성 요소</strong><span>{affected.length}</span></div>
        <div className="affected-pills">
          {affected.map((node) => <span key={node.id}><Network size={14} /><span><strong>{node.label}</strong><small>{humanizeToken(node.kind)}</small></span><ConfidenceBadge value={node.confidence} compact /></span>)}
          {!affected.length && <small>정적 그래프에서 특정 구성 요소를 확정하지 못했습니다.</small>}
        </div>
      </section>
      <section className="detail-section">
        <div className="detail-section__title"><strong><FileCode2 size={15} /> 판단 근거</strong><span>{finding.evidence.length}</span></div>
        <EvidenceList items={finding.evidence} />
      </section>
    </Card>
  )
}
