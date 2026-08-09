import {
  ArrowRight,
  BookMarked,
  CheckCircle2,
  Download,
  FileCode2,
  FileSearch,
  FlaskConical,
  GitCompareArrows,
  Network,
  RefreshCw,
  Route,
  Save,
  Search,
  ShieldCheck,
  Trash2,
  Users,
} from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { WorkspaceGate } from '../components/WorkspaceGate'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  EmptyState,
  InlineNotice,
  LoadingState,
  PageHeader,
  Pagination,
  workspaceEvidenceHref,
} from '../components/ui'
import { useWorkspace } from '../context/WorkspaceContext'
import { usePagination } from '../hooks/usePagination'
import { formatDateTime, formatNumber, humanizeToken } from '../lib/format'
import {
  filterLineageColumns,
  type LineageFilter,
  isWorkspaceFileEvidence,
  readSavedInvestigations,
  runtimeStatusCount,
  runtimeStatusLabel,
  writeSavedInvestigations,
} from '../lib/reviewHubProjection'
import { systemGraphApi, type LocalExportFormat } from '../services/api'
import type {
  FieldLineageReport,
  ReviewRoutingReport,
  RuntimeDivergenceReport,
  SavedInvestigation,
  SystemLandscape,
} from '../types/reviewHub'
import type { Evidence } from '../types/domain'

type RuntimeFilter = 'all' | 'runtime_only' | 'static_only' | 'observed_static'

interface IntelligenceErrors {
  runtime?: string
  landscape?: string
  lineage?: string
}

const exportOptions: Array<{ format: LocalExportFormat; label: string }> = [
  { format: 'markdown', label: 'Markdown' },
  { format: 'json', label: 'JSON' },
  { format: 'graphml', label: 'GraphML' },
]
const PENDING_INVESTIGATION_KEY = 'atlascope:pending-review-investigation'

function errorMessage(cause: unknown): string {
  return cause instanceof Error ? cause.message : '요청한 정보를 불러오지 못했습니다.'
}

function normalizedStatus(value: string): string {
  return value.toLowerCase().replaceAll('-', '_')
}

function statusTone(value: string): string {
  const normalized = normalizedStatus(value)
  if (normalized === 'observed_static' || normalized === 'exact') return 'success'
  if (normalized === 'runtime_only' || normalized === 'candidate' || normalized === 'ambiguous') return 'warning'
  if (normalized === 'static_only') return 'coral'
  return 'neutral'
}

function landscapeStatusLabel(value: string): string {
  const normalized = normalizedStatus(value)
  if (normalized === 'exact') return '계약 일치'
  if (normalized === 'candidate') return '연결 후보'
  if (normalized === 'ambiguous') return '추가 확인 필요'
  return humanizeToken(value)
}

function runtimeCoverageMessage(report: RuntimeDivergenceReport): string {
  const scope = report.truncated
    ? `전체 ${formatNumber(report.totalRelations)}개 중 ${formatNumber(report.returnedRelations)}개를 표시합니다.`
    : `${formatNumber(report.totalRelations)}개 관계를 모두 비교했습니다.`
  return `${scope} ‘코드에서만 확인’은 이번 스냅샷에 실행 관찰이 없다는 뜻이며, 실제로 절대 실행되지 않는다는 의미는 아닙니다.`
}

function landscapeCoverageMessage(report: SystemLandscape): string {
  const analyzed = report.projects.filter((project) => Boolean(project.snapshotId)).length
  return `등록된 ${formatNumber(report.projects.length)}개 프로젝트 중 ${formatNumber(analyzed)}개의 최신 분석을 비교해 계약 일치 ${formatNumber(report.exactConnections)}개와 연결 후보 ${formatNumber(report.candidateConnections)}개를 찾았습니다.`
}

function lineageLimitationMessage(report: FieldLineageReport): string {
  const bounded = report.columns.length < report.columnCount
    ? ` 현재 전체 ${formatNumber(report.columnCount)}개 컬럼 중 ${formatNumber(report.columns.length)}개를 표시합니다.`
    : ''
  return `컬럼에 직접 연결된 데이터 관계나 SQL·매핑 근거가 있을 때만 ‘컬럼 근거 있음’으로 표시합니다. ‘테이블 기준 추정’은 테이블의 상위 경로를 확장한 후보이며, 모든 작업이 해당 필드를 읽는다는 뜻은 아닙니다.${bounded}`
}

function routingCoverageMessage(report: ReviewRoutingReport): string {
  return `선택한 ${formatNumber(report.requestedNodeIds.length)}개 구성 요소에서 담당 후보 ${formatNumber(report.owners.length)}명과 테스트 후보 ${formatNumber(report.testCandidates.length)}개를 찾았습니다.`
}

function CompactEvidenceLink({ evidence }: { evidence?: Evidence }) {
  if (!evidence) return <span className="review-hub__evidence-link is-empty">연결 근거 없음</span>
  if (!isWorkspaceFileEvidence(evidence)) {
    return (
      <span className="review-hub__evidence-link is-provenance" title={evidence.excerpt}>
        <FileCode2 size={13} /> {evidence.detector ? humanizeToken(evidence.detector) : '수집 근거'} · {evidence.path}
      </span>
    )
  }
  return (
    <Link className="review-hub__evidence-link" to={workspaceEvidenceHref(evidence)}>
      <FileCode2 size={13} /> {evidence.path}{evidence.startLine ? `:${evidence.startLine}` : ''}
    </Link>
  )
}

export function ReviewHubPage() {
  return <WorkspaceGate><ReviewHubContent /></WorkspaceGate>
}

function ReviewHubContent() {
  const [searchParams, setSearchParams] = useSearchParams()
  const {
    projects,
    snapshot: workspaceSnapshot,
    selectedProjectId,
    selectProject,
    dataSource,
  } = useWorkspace()
  const snapshot = workspaceSnapshot!
  const [runtime, setRuntime] = useState<RuntimeDivergenceReport>()
  const [landscape, setLandscape] = useState<SystemLandscape>()
  const [lineage, setLineage] = useState<FieldLineageReport>()
  const [errors, setErrors] = useState<IntelligenceErrors>({})
  const [isLoading, setIsLoading] = useState(false)
  const [refreshKey, setRefreshKey] = useState(0)
  const [runtimeFilter, setRuntimeFilter] = useState<RuntimeFilter>('all')
  const [lineageFilter, setLineageFilter] = useState<LineageFilter>('all')
  const [lineageQuery, setLineageQuery] = useState('')
  const [nodeQuery, setNodeQuery] = useState('')
  const [selectedNodeIds, setSelectedNodeIds] = useState<string[]>([])
  const [reviewScopeProjectId, setReviewScopeProjectId] = useState(selectedProjectId)
  const [routing, setRouting] = useState<ReviewRoutingReport>()
  const [isRouting, setIsRouting] = useState(false)
  const [routingError, setRoutingError] = useState<string>()
  const [investigationTitle, setInvestigationTitle] = useState('')
  const [investigationNotes, setInvestigationNotes] = useState('')
  const [investigationNotice, setInvestigationNotice] = useState<string>()
  const [restoredInvestigationKey, setRestoredInvestigationKey] = useState('')
  const [lastDeletedInvestigation, setLastDeletedInvestigation] = useState<{
    investigation: SavedInvestigation
    index: number
  }>()
  const [savedInvestigations, setSavedInvestigations] = useState<SavedInvestigation[]>(() => (
    typeof window === 'undefined' ? [] : readSavedInvestigations(window.localStorage)
  ))
  const previousProjectIdRef = useRef(selectedProjectId)
  const routingRequestSequenceRef = useRef(0)

  useEffect(() => {
    if (previousProjectIdRef.current === selectedProjectId) return
    previousProjectIdRef.current = selectedProjectId
    routingRequestSequenceRef.current += 1
    setReviewScopeProjectId(selectedProjectId)
    setSelectedNodeIds([])
    setRouting(undefined)
    setRoutingError(undefined)
    setIsRouting(false)
    setNodeQuery('')
    setLineageQuery('')
    setInvestigationTitle('')
    setInvestigationNotes('')
    setInvestigationNotice(undefined)
    setLastDeletedInvestigation(undefined)
    setRestoredInvestigationKey('')
  }, [selectedProjectId])

  useEffect(() => {
    const requestedId = searchParams.get('investigation')
      ?? window.sessionStorage.getItem(PENDING_INVESTIGATION_KEY)
    if (!requestedId) return
    const investigation = savedInvestigations.find((item) => item.id === requestedId)
    if (!investigation) {
      window.sessionStorage.removeItem(PENDING_INVESTIGATION_KEY)
      const nextParams = new URLSearchParams(searchParams)
      nextParams.delete('investigation')
      setSearchParams(nextParams, { replace: true })
      setInvestigationNotice('저장된 조사를 찾지 못했습니다. 삭제되었거나 다른 브라우저에서 만든 조사일 수 있습니다.')
      return
    }
    if (!projects.some((project) => project.id === investigation.projectId)) {
      window.sessionStorage.removeItem(PENDING_INVESTIGATION_KEY)
      const nextParams = new URLSearchParams(searchParams)
      nextParams.delete('investigation')
      setSearchParams(nextParams, { replace: true })
      setInvestigationNotice('이 조사가 참조한 프로젝트를 더 이상 찾을 수 없습니다. 저장된 조사는 삭제하거나 메모로만 확인할 수 있습니다.')
      return
    }
    if (investigation.projectId !== selectedProjectId) {
      window.sessionStorage.setItem(PENDING_INVESTIGATION_KEY, investigation.id)
      selectProject(investigation.projectId)
      return
    }
    if (snapshot.project.id !== selectedProjectId) return
    const restorationKey = `${selectedProjectId}:${investigation.id}`
    if (restoredInvestigationKey === restorationKey) return
    const snapshotNodeIds = new Set(snapshot.graph.nodes.map((node) => node.id))
    const restoredNodeIds = [...new Set(investigation.selectedNodeIds)]
      .filter((nodeId) => snapshotNodeIds.has(nodeId))
    const omittedNodeCount = investigation.selectedNodeIds.length - restoredNodeIds.length
    routingRequestSequenceRef.current += 1
    setReviewScopeProjectId(selectedProjectId)
    setSelectedNodeIds(restoredNodeIds)
    setInvestigationTitle(investigation.title)
    setInvestigationNotes(investigation.notes)
    setRouting(undefined)
    setRoutingError(undefined)
    setRestoredInvestigationKey(restorationKey)
    window.sessionStorage.removeItem(PENDING_INVESTIGATION_KEY)
    const nextParams = new URLSearchParams(searchParams)
    nextParams.delete('investigation')
    setSearchParams(nextParams, { replace: true })
    setInvestigationNotice(omittedNodeCount > 0
      ? `‘${investigation.title}’ 조사 범위를 불러왔습니다. 현재 분석에 없는 구성 요소 ${omittedNodeCount}개는 제외했습니다.`
      : `‘${investigation.title}’ 조사 범위를 불러왔습니다.`)
  }, [projects, restoredInvestigationKey, savedInvestigations, searchParams, selectProject, selectedProjectId, setSearchParams, snapshot.graph.nodes, snapshot.project.id])

  useEffect(() => {
    setRuntime(undefined)
    setLandscape(undefined)
    setLineage(undefined)
    setErrors({})
    setRouting(undefined)
    setRoutingError(undefined)

    if (!selectedProjectId || dataSource !== 'api') {
      setIsLoading(false)
      return
    }

    const controller = new AbortController()
    setIsLoading(true)
    void Promise.allSettled([
      systemGraphApi.getRuntimeDivergence(selectedProjectId, controller.signal),
      systemGraphApi.getSystemLandscape(controller.signal),
      systemGraphApi.getFieldLineage(selectedProjectId, controller.signal),
    ]).then(([runtimeResult, landscapeResult, lineageResult]) => {
      if (controller.signal.aborted) return
      if (runtimeResult.status === 'fulfilled') setRuntime(runtimeResult.value)
      if (landscapeResult.status === 'fulfilled') setLandscape(landscapeResult.value)
      if (lineageResult.status === 'fulfilled') setLineage(lineageResult.value)
      setErrors({
        runtime: runtimeResult.status === 'rejected' ? errorMessage(runtimeResult.reason) : undefined,
        landscape: landscapeResult.status === 'rejected' ? errorMessage(landscapeResult.reason) : undefined,
        lineage: lineageResult.status === 'rejected' ? errorMessage(lineageResult.reason) : undefined,
      })
    }).finally(() => {
      if (!controller.signal.aborted) setIsLoading(false)
    })
    return () => controller.abort()
  }, [dataSource, refreshKey, selectedProjectId])

  const runtimeRelations = useMemo(() => (
    (runtime?.relations ?? []).filter((relation) => (
      runtimeFilter === 'all' || normalizedStatus(relation.status) === runtimeFilter
    ))
  ), [runtime?.relations, runtimeFilter])
  const runtimePagination = usePagination(runtimeRelations, {
    density: 'standard',
    resetKey: runtimeFilter,
  })

  const connectionPagination = usePagination(landscape?.connections ?? [], {
    density: 'standard',
    resetKey: selectedProjectId ?? '',
  })

  const lineageColumns = useMemo(() => filterLineageColumns(
    lineage?.columns ?? [],
    lineageQuery,
    lineageFilter,
  ), [lineage?.columns, lineageFilter, lineageQuery])
  const lineagePagination = usePagination(lineageColumns, {
    density: 'standard',
    resetKey: `${lineageQuery}\u0000${lineageFilter}`,
  })

  const availableNodes = useMemo(() => {
    const query = nodeQuery.trim().toLocaleLowerCase()
    return snapshot.graph.nodes
      .filter((node) => !query || [
        node.label,
        node.qualifiedName,
        node.kind,
        node.layer,
      ].filter(Boolean).join(' ').toLocaleLowerCase().includes(query))
      .slice(0, 16)
  }, [nodeQuery, snapshot.graph.nodes])
  const validSelectedNodeIds = useMemo(() => {
    if (reviewScopeProjectId !== selectedProjectId) return []
    const snapshotNodeIds = new Set(snapshot.graph.nodes.map((node) => node.id))
    return selectedNodeIds.filter((nodeId) => snapshotNodeIds.has(nodeId))
  }, [reviewScopeProjectId, selectedNodeIds, selectedProjectId, snapshot.graph.nodes])
  const selectedNodes = useMemo(() => {
    const byId = new Map(snapshot.graph.nodes.map((node) => [node.id, node]))
    return validSelectedNodeIds.map((id) => byId.get(id)).filter((node) => node !== undefined)
  }, [validSelectedNodeIds, snapshot.graph.nodes])
  const scopedInvestigationTitle = reviewScopeProjectId === selectedProjectId ? investigationTitle : ''
  const scopedInvestigationNotes = reviewScopeProjectId === selectedProjectId ? investigationNotes : ''

  const toggleNode = (nodeId: string) => {
    routingRequestSequenceRef.current += 1
    setReviewScopeProjectId(selectedProjectId)
    setSelectedNodeIds((current) => current.includes(nodeId)
      ? current.filter((id) => id !== nodeId)
      : [...current, nodeId])
    setRouting(undefined)
    setRoutingError(undefined)
    setIsRouting(false)
  }

  const findReviewRoute = async () => {
    if (!selectedProjectId || dataSource !== 'api' || !validSelectedNodeIds.length) return
    const requestSequence = ++routingRequestSequenceRef.current
    const requestProjectId = selectedProjectId
    const requestNodeIds = [...validSelectedNodeIds]
    setIsRouting(true)
    setRoutingError(undefined)
    try {
      const report = await systemGraphApi.getReviewRouting(requestProjectId, { nodeIds: requestNodeIds })
      if (routingRequestSequenceRef.current === requestSequence) setRouting(report)
    } catch (cause) {
      if (routingRequestSequenceRef.current === requestSequence) setRoutingError(errorMessage(cause))
    } finally {
      if (routingRequestSequenceRef.current === requestSequence) setIsRouting(false)
    }
  }

  const updateSavedInvestigations = (next: SavedInvestigation[]) => {
    try {
      writeSavedInvestigations(window.localStorage, next)
      setSavedInvestigations(next)
      return true
    } catch {
      setInvestigationNotice('브라우저 저장 공간에 기록하지 못했습니다. 저장 허용 여부를 확인해 주세요.')
      return false
    }
  }

  const saveInvestigation = () => {
    const title = scopedInvestigationTitle.trim()
    if (!title) {
      setInvestigationNotice('나중에 찾을 수 있도록 조사 이름을 입력해 주세요.')
      return
    }
    const investigation: SavedInvestigation = {
      id: window.crypto.randomUUID(),
      title,
      projectId: selectedProjectId!,
      projectName: snapshot.project.name,
      selectedNodeIds: validSelectedNodeIds,
      notes: scopedInvestigationNotes.trim(),
      url: window.location.href,
      savedAt: new Date().toISOString(),
    }
    const duplicate = savedInvestigations.find((item) => (
      item.projectId === selectedProjectId
      && item.title.toLocaleLowerCase() === title.toLocaleLowerCase()
    ))
    const next = [
      { ...investigation, id: duplicate?.id ?? investigation.id },
      ...savedInvestigations.filter((item) => item.id !== duplicate?.id),
    ]
    if (updateSavedInvestigations(next)) {
      setLastDeletedInvestigation(undefined)
      setInvestigationNotice(duplicate
        ? '같은 이름으로 저장한 조사를 최신 검토 범위와 메모로 갱신했습니다.'
        : '현재 검토 범위와 메모를 이 브라우저에 저장했습니다.')
    }
  }

  const loadInvestigation = (investigation: SavedInvestigation) => {
    window.sessionStorage.setItem(PENDING_INVESTIGATION_KEY, investigation.id)
    const next = new URLSearchParams(searchParams)
    next.set('investigation', investigation.id)
    setRestoredInvestigationKey('')
    setSearchParams(next, { replace: true })
    if (investigation.projectId !== selectedProjectId) selectProject(investigation.projectId)
  }

  const deleteInvestigation = (id: string) => {
    const index = savedInvestigations.findIndex((item) => item.id === id)
    if (index < 0) return
    const investigation = savedInvestigations[index]
    const next = savedInvestigations.filter((item) => item.id !== id)
    if (updateSavedInvestigations(next)) {
      setLastDeletedInvestigation({ investigation, index })
      setInvestigationNotice('저장된 조사를 삭제했습니다.')
    }
  }

  const undoDeleteInvestigation = () => {
    if (!lastDeletedInvestigation) return
    const next = [...savedInvestigations]
    next.splice(
      Math.min(lastDeletedInvestigation.index, next.length),
      0,
      lastDeletedInvestigation.investigation,
    )
    if (updateSavedInvestigations(next)) {
      setLastDeletedInvestigation(undefined)
      setInvestigationNotice('삭제한 조사를 다시 복원했습니다.')
    }
  }

  const downloadExport = (format: LocalExportFormat) => {
    if (!selectedProjectId || dataSource !== 'api') return
    const anchor = document.createElement('a')
    anchor.href = systemGraphApi.exportUrl(selectedProjectId, format)
    anchor.download = ''
    document.body.append(anchor)
    anchor.click()
    anchor.remove()
  }

  const currentProjectConnections = landscape?.connections.filter((connection) => (
    connection.sourceProjectId === selectedProjectId || connection.targetProjectId === selectedProjectId
  )).length ?? 0

  return (
    <>
      <PageHeader
        eyebrow="Review workspace"
        title="검토 허브"
        description="코드와 실제 실행의 차이, 프로젝트 사이 연결, 데이터가 닿는 위치를 한곳에서 확인하고 검토할 사람과 테스트를 찾습니다."
        actions={
          <div className="review-hub__header-actions">
            <Button onClick={() => setRefreshKey((value) => value + 1)} disabled={isLoading || dataSource !== 'api'}>
              <RefreshCw size={15} className={isLoading ? 'spin' : ''} /> 새로 확인
            </Button>
            <div className="review-hub__exports" aria-label="분석 결과 내려받기">
              {exportOptions.map((option) => (
                <Button key={option.format} onClick={() => downloadExport(option.format)} disabled={dataSource !== 'api'}>
                  <Download size={14} /> {option.label}
                </Button>
              ))}
            </div>
          </div>
        }
      />

      {dataSource !== 'api' && (
        <InlineNotice tone="warning">
          검토 허브는 실제 프로젝트 분석 결과가 필요합니다. API 연결이 복구되면 현재 프로젝트를 다시 분석해 주세요.
        </InlineNotice>
      )}

      <section className="review-hub__summary" aria-label="검토 요약">
        <Card className="review-hub__summary-card">
          <span className="stat-icon stat-icon--coral"><GitCompareArrows size={18} /></span>
          <div><span>코드·실행 차이</span><strong>{formatNumber(runtimeStatusCount(runtime, 'runtime_only') + runtimeStatusCount(runtime, 'static_only'))}</strong><small>{runtime?.returnedRelations ?? 0}개 관계 비교</small></div>
        </Card>
        <Card className="review-hub__summary-card">
          <span className="stat-icon stat-icon--teal"><Network size={18} /></span>
          <div><span>프로젝트 연결</span><strong>{formatNumber(currentProjectConnections)}</strong><small>전체 {landscape?.projects.length ?? 0}개 프로젝트 기준</small></div>
        </Card>
        <Card className="review-hub__summary-card">
          <span className="stat-icon stat-icon--violet"><ShieldCheck size={18} /></span>
          <div><span>민감 필드</span><strong>{formatNumber(lineage?.sensitiveColumnCount)}</strong><small>정확한 컬럼 근거 {lineage?.exactColumnEvidenceCount ?? 0}개</small></div>
        </Card>
        <Card className="review-hub__summary-card">
          <span className="stat-icon stat-icon--navy"><BookMarked size={18} /></span>
          <div><span>저장한 조사</span><strong>{formatNumber(savedInvestigations.length)}</strong><small>이 브라우저에만 보관</small></div>
        </Card>
      </section>

      {isLoading && !runtime && !landscape && !lineage && (
        <Card><LoadingState label="검토에 필요한 연결과 근거를 모으는 중입니다." /></Card>
      )}

      <div className="review-hub__grid">
        <Card className="review-hub__section">
          <div className="card-heading">
            <div><span className="eyebrow">Runtime divergence</span><h2>코드와 실제 실행 비교</h2><p>코드에서 예상한 연결과 수집된 실행 관계가 같은지 확인합니다.</p></div>
            {runtime && <Badge tone={runtime.truncated ? 'warning' : 'success'}>{runtime.returnedRelations}/{runtime.totalRelations}</Badge>}
          </div>
          {runtime && <InlineNotice tone={runtime.truncated ? 'warning' : 'info'}>{runtimeCoverageMessage(runtime)}</InlineNotice>}
          <div className="chip-group review-hub__filters" role="group" aria-label="실행 관계 필터">
            {([
              ['all', '전체', runtime?.returnedRelations ?? 0],
              ['runtime_only', '실행에서만 관찰', runtimeStatusCount(runtime, 'runtime_only')],
              ['static_only', '코드에서만 확인', runtimeStatusCount(runtime, 'static_only')],
              ['observed_static', '일치', runtimeStatusCount(runtime, 'observed_static')],
            ] as Array<[RuntimeFilter, string, number]>).map(([value, label, count]) => (
              <button key={value} className={runtimeFilter === value ? 'is-selected' : ''} aria-pressed={runtimeFilter === value} onClick={() => setRuntimeFilter(value)}>
                {label} <span>{count}</span>
              </button>
            ))}
          </div>
          {errors.runtime ? (
            <InlineNotice tone="danger">실행 비교를 불러오지 못했습니다. {errors.runtime}</InlineNotice>
          ) : runtimePagination.items.length ? (
            <div className="review-hub__relation-list">
              {runtimePagination.items.map((relation) => (
                <article key={relation.edgeId}>
                  <div className="review-hub__relation-heading">
                    <Badge tone={statusTone(relation.status)}>{runtimeStatusLabel(relation.status)}</Badge>
                    <span>{humanizeToken(relation.kind)}</span>
                    <ConfidenceBadge value={relation.confidence} compact />
                  </div>
                  <div className="review-hub__route-line">
                    <Link to={`/graph?node=${encodeURIComponent(relation.sourceNodeId)}`}>{relation.sourceLabel}</Link>
                    <ArrowRight size={15} aria-hidden="true" />
                    <Link to={`/graph?node=${encodeURIComponent(relation.targetNodeId)}`}>{relation.targetLabel}</Link>
                  </div>
                  <div className="review-hub__facts">
                    {relation.observedCount !== undefined && <span>관찰 {formatNumber(relation.observedCount)}회</span>}
                    {relation.producerCount !== undefined && <span>수집원 {formatNumber(relation.producerCount)}개</span>}
                    {relation.lastSeen && <span>최근 {formatDateTime(relation.lastSeen)}</span>}
                    <span>근거 {relation.evidence.length}개</span>
                  </div>
                  <CompactEvidenceLink evidence={relation.evidence[0]} />
                </article>
              ))}
              <Pagination page={runtimePagination.page} pageSize={runtimePagination.pageSize} totalItems={runtimePagination.totalItems} onPageChange={runtimePagination.setPage} label="실행 관계" />
            </div>
          ) : !isLoading && (
            <EmptyState icon={<CheckCircle2 size={24} />} title="이 조건에 맞는 관계가 없습니다." description="다른 필터를 선택하거나 실행 근거가 수집된 뒤 다시 확인해 주세요." />
          )}
        </Card>

        <Card className="review-hub__section">
          <div className="card-heading">
            <div><span className="eyebrow">System landscape</span><h2>프로젝트 사이 연결</h2><p>HTTP 경로와 메시지 계약이 맞닿는 프로젝트를 찾아 연결 후보를 보여줍니다.</p></div>
            {landscape && <Badge tone="navy">{landscape.projects.length}개 프로젝트</Badge>}
          </div>
          {landscape && <InlineNotice>{landscapeCoverageMessage(landscape)}</InlineNotice>}
          {errors.landscape ? (
            <InlineNotice tone="danger">프로젝트 연결을 불러오지 못했습니다. {errors.landscape}</InlineNotice>
          ) : connectionPagination.items.length ? (
            <div className="review-hub__connection-list">
              {connectionPagination.items.map((connection) => (
                <article key={connection.id}>
                  <div className="review-hub__connection-meta">
                    <Badge tone={statusTone(connection.status)}>{landscapeStatusLabel(connection.status)}</Badge>
                    <Badge>{humanizeToken(connection.protocol)}</Badge>
                    <ConfidenceBadge value={connection.confidence} compact />
                  </div>
                  <code>{connection.contract}</code>
                  <div className="review-hub__project-route">
                    <div><small>{connection.sourceProjectName}</small><strong>{connection.sourceLabel}</strong></div>
                    <ArrowRight size={16} aria-hidden="true" />
                    <div><small>{connection.targetProjectName}</small><strong>{connection.targetLabel}</strong></div>
                  </div>
                  <CompactEvidenceLink evidence={connection.evidence[0]} />
                </article>
              ))}
              <Pagination page={connectionPagination.page} pageSize={connectionPagination.pageSize} totalItems={connectionPagination.totalItems} onPageChange={connectionPagination.setPage} label="프로젝트 연결" />
            </div>
          ) : !isLoading && (
            <EmptyState icon={<Network size={24} />} title="연결된 다른 프로젝트를 찾지 못했습니다." description="둘 이상의 프로젝트를 분석하면 일치하는 HTTP·메시지 계약을 함께 확인할 수 있습니다." />
          )}
        </Card>
      </div>

      <Card className="review-hub__section review-hub__lineage">
        <div className="card-heading">
          <div><span className="eyebrow">Field lineage</span><h2>필드가 닿는 위치</h2><p>테이블 컬럼에서 요청 진입점과 흐름까지 역으로 따라갑니다.</p></div>
          {lineage && <Badge tone="violet">{lineage.columnCount}개 컬럼</Badge>}
        </div>
        {lineage && <InlineNotice tone="warning">{lineageLimitationMessage(lineage)}</InlineNotice>}
        <div className="review-hub__toolbar">
          <label className="search-field search-field--wide"><Search size={16} /><input value={lineageQuery} onChange={(event) => setLineageQuery(event.target.value)} placeholder="테이블, 컬럼, 요청 또는 흐름 검색" /></label>
          <div className="chip-group review-hub__filters" role="group" aria-label="필드 계보 필터">
            {([
              ['all', '전체'],
              ['sensitive', '민감 필드'],
              ['exact', '컬럼 근거 있음'],
              ['fallback', '테이블 기준 추정'],
            ] as Array<[LineageFilter, string]>).map(([value, label]) => (
              <button key={value} className={lineageFilter === value ? 'is-selected' : ''} aria-pressed={lineageFilter === value} onClick={() => setLineageFilter(value)}>{label}</button>
            ))}
          </div>
        </div>
        <div className="review-hub__precision-guide" aria-label="계보 정확도 안내">
          <span><Badge tone="success">컬럼 근거 있음</Badge> SQL·매핑 근거에서 컬럼을 직접 확인했습니다.</span>
          <span><Badge tone="warning">테이블 기준 추정</Badge> 테이블 연결에서 확장한 후보이므로 코드를 다시 확인해야 합니다.</span>
        </div>
        {errors.lineage ? (
          <InlineNotice tone="danger">필드 경로를 불러오지 못했습니다. {errors.lineage}</InlineNotice>
        ) : lineagePagination.items.length ? (
          <div className="review-hub__lineage-list">
            {lineagePagination.items.map((column) => {
              const exact = column.basis.toLowerCase().replaceAll('_', '-') === 'column-evidence'
              return (
                <article key={`${column.tableId}:${column.columnName}`}>
                  <div className="review-hub__column-name">
                    <span><strong>{column.tableName}.{column.columnName}</strong><code>{column.dataType}</code></span>
                    <div>{column.sensitive && <Badge tone="danger">민감</Badge>}<Badge tone={exact ? 'success' : 'warning'}>{exact ? '컬럼 근거 있음' : '테이블 기준 추정'}</Badge></div>
                  </div>
                  <div className="review-hub__lineage-paths">
                    <div><small>연결된 요청</small><span>{column.endpointLabels.length ? column.endpointLabels.join(' · ') : '확인된 요청 없음'}</span></div>
                    <div><small>관련 흐름</small><span>{column.flowNames.length ? column.flowNames.join(' · ') : '확인된 흐름 없음'}</span></div>
                    <div><small>작업</small><span>{column.operations.length ? column.operations.map(humanizeToken).join(' · ') : '작업 미확인'}</span></div>
                  </div>
                  <div className="review-hub__lineage-evidence">
                    <CompactEvidenceLink evidence={column.evidence[0]} />
                    <small className="review-hub__evidence-count">연결 근거 {column.evidence.length}개</small>
                  </div>
                </article>
              )
            })}
            <Pagination page={lineagePagination.page} pageSize={lineagePagination.pageSize} totalItems={lineagePagination.totalItems} onPageChange={lineagePagination.setPage} label="필드 경로" />
          </div>
        ) : !isLoading && (
          <EmptyState icon={<FileSearch size={24} />} title="조건에 맞는 필드 경로가 없습니다." description="검색어와 필터를 바꾸거나 데이터 접근 코드가 포함되도록 다시 분석해 주세요." />
        )}
      </Card>

      <div className="review-hub__review-grid">
        <Card className="review-hub__section">
          <div className="card-heading">
            <div><span className="eyebrow">Review routing</span><h2>누가 무엇을 확인할지 찾기</h2><p>검토할 구성 요소를 고르면 코드 소유 규칙과 가까운 테스트를 함께 찾습니다.</p></div>
            <Badge tone="navy">{validSelectedNodeIds.length}개 선택</Badge>
          </div>
          <label className="search-field search-field--wide"><Search size={16} /><input value={nodeQuery} onChange={(event) => setNodeQuery(event.target.value)} placeholder="구성 요소 이름이나 종류 검색" /></label>
          <div className="review-hub__node-picker" role="group" aria-label="검토할 구성 요소 선택">
            {availableNodes.map((node) => {
              const selected = validSelectedNodeIds.includes(node.id)
              return (
                <label key={node.id} className={selected ? 'is-selected' : ''}>
                  <input type="checkbox" checked={selected} onChange={() => toggleNode(node.id)} />
                  <span><strong>{node.label}</strong><small>{humanizeToken(node.kind)}{node.layer ? ` · ${node.layer}` : ''}</small></span>
                </label>
              )
            })}
            {!availableNodes.length && <span className="review-hub__picker-empty">검색 결과가 없습니다.</span>}
          </div>
          {selectedNodes.length > 0 && (
            <div className="review-hub__selected-nodes" aria-label="선택한 구성 요소">
              {selectedNodes.map((node) => <button key={node.id} onClick={() => toggleNode(node.id)} aria-label={`${node.label} 선택 해제`}>{node.label} ×</button>)}
            </div>
          )}
          <Button variant="primary" onClick={() => void findReviewRoute()} disabled={!validSelectedNodeIds.length || isRouting || dataSource !== 'api'}>
            <Route size={15} /> {isRouting ? '검토 경로를 찾는 중' : '담당자와 테스트 찾기'}
          </Button>
          {routingError && <InlineNotice tone="danger">{routingError}</InlineNotice>}
          {routing?.projectId === selectedProjectId && (
            <div className="review-hub__routing-results">
              <InlineNotice>{routingCoverageMessage(routing)}</InlineNotice>
              <section>
                <h3><Users size={16} /> 검토 담당 후보</h3>
                {routing.owners.length ? routing.owners.map((owner) => (
                  <article key={owner.owner}><strong>{owner.owner}</strong><span>{owner.evidencePaths.join(' · ')}</span></article>
                )) : <p>코드 소유 규칙에서 담당자를 찾지 못했습니다.</p>}
              </section>
              <section>
                <h3><FlaskConical size={16} /> 먼저 확인할 테스트</h3>
                {routing.testCandidates.length ? routing.testCandidates.map((test) => (
                  <article key={test.path}>
                    <Link to={`/workspace?file=${encodeURIComponent(test.path)}`}><strong>{test.path}</strong></Link>
                    <span>{test.reason}</span>
                    <small>관련 이름 {test.matchedSymbols.join(' · ') || '없음'} · 점수 {test.score}</small>
                  </article>
                )) : <p>선택한 구성 요소와 가까운 테스트를 찾지 못했습니다.</p>}
              </section>
              {(routing.unmatchedEvidencePaths.length > 0 || routing.unknownNodeIds.length > 0) && (
                <small className="review-hub__routing-caveat">담당자 미확인 경로 {routing.unmatchedEvidencePaths.length}개 · 알 수 없는 구성 요소 {routing.unknownNodeIds.length}개</small>
              )}
            </div>
          )}
        </Card>

        <Card className="review-hub__section">
          <div className="card-heading">
            <div><span className="eyebrow">Saved investigation</span><h2>조사 저장하기</h2><p>현재 프로젝트, 선택한 구성 요소와 메모를 이 브라우저에만 보관합니다.</p></div>
            <Badge tone="teal">로컬 저장</Badge>
          </div>
          <div className="review-hub__save-form">
            <label><span>조사 이름</span><input value={scopedInvestigationTitle} onChange={(event) => {
              setReviewScopeProjectId(selectedProjectId)
              setInvestigationTitle(event.target.value)
            }} placeholder="예: 주문 API 배포 전 확인" /></label>
            <label><span>메모</span><textarea value={scopedInvestigationNotes} onChange={(event) => {
              setReviewScopeProjectId(selectedProjectId)
              setInvestigationNotes(event.target.value)
            }} placeholder="확인한 내용과 다음 할 일을 남겨 주세요." /></label>
            <Button onClick={saveInvestigation}><Save size={15} /> 현재 조사 저장</Button>
          </div>
          {investigationNotice && (
            <InlineNotice onClose={() => {
              setInvestigationNotice(undefined)
              setLastDeletedInvestigation(undefined)
            }}>
              <span className="review-hub__notice-content">
                {investigationNotice}
                {lastDeletedInvestigation && <Button variant="ghost" onClick={undoDeleteInvestigation}>되돌리기</Button>}
              </span>
            </InlineNotice>
          )}
          <div className="review-hub__saved-list">
            {savedInvestigations.length ? savedInvestigations.map((investigation) => (
              <article key={investigation.id}>
                <button className="review-hub__saved-open" onClick={() => loadInvestigation(investigation)}>
                  <strong>{investigation.title}</strong>
                  <span>{investigation.projectName} · 구성 요소 {investigation.selectedNodeIds.length}개</span>
                  <small>{formatDateTime(investigation.savedAt)}{investigation.notes ? ` · ${investigation.notes}` : ''}</small>
                </button>
                <button className="icon-button" aria-label={`${investigation.title} 삭제`} title="저장된 조사 삭제" onClick={() => deleteInvestigation(investigation.id)}><Trash2 size={15} /></button>
              </article>
            )) : (
              <EmptyState icon={<BookMarked size={22} />} title="저장한 조사가 없습니다." description="검토 범위와 메모를 저장하면 다음에 그대로 이어갈 수 있습니다." />
            )}
          </div>
        </Card>
      </div>
    </>
  )
}
