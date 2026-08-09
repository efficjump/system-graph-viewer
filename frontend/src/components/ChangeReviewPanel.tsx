import {
  ArrowRight,
  CheckCircle2,
  CircleAlert,
  FileDiff,
  GitCompareArrows,
  LoaderCircle,
  Network,
  RefreshCw,
  Search,
} from 'lucide-react'
import {
  type FormEvent,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react'
import { Link } from 'react-router-dom'
import { usePagination } from '../hooks/usePagination'
import { analysisStatusLabel, formatDateTime, humanizeToken } from '../lib/format'
import { systemGraphApi } from '../services/api'
import type {
  AnalysisStatus,
  AnalysisSnapshotReference,
  ChangeReviewResponse,
  StructuralChange,
} from '../types/domain'
import {
  Badge,
  Button,
  Card,
  EmptyState,
  EvidenceList,
  InlineNotice,
  Pagination,
  SegmentedControl,
} from './ui'

interface ChangeReviewPanelProps {
  projectId: string
  dataSource: 'api' | 'demo'
}

interface ChangeFilters {
  changeType: string
  entityType: string
  query: string
}

const ALL = 'ALL'

export function normalizeChangeType(value: string): string {
  return value.trim().replaceAll('-', '_').toUpperCase()
}

export function changeTypeLabel(value: string): string {
  switch (normalizeChangeType(value)) {
    case 'ADDED':
      return '추가'
    case 'REMOVED':
      return '삭제'
    case 'MODIFIED':
      return '수정'
    default:
      return humanizeToken(value)
  }
}

function changeTypeTone(value: string): string {
  switch (normalizeChangeType(value)) {
    case 'ADDED':
      return 'success'
    case 'REMOVED':
      return 'danger'
    case 'MODIFIED':
      return 'warning'
    default:
      return 'neutral'
  }
}

export function filterStructuralChanges(
  changes: readonly StructuralChange[],
  { changeType, entityType, query }: ChangeFilters,
): StructuralChange[] {
  const normalizedQuery = query.trim().toLocaleLowerCase()
  return changes.filter((change) => {
    if (changeType !== ALL && normalizeChangeType(change.changeType) !== changeType) return false
    if (entityType !== ALL && change.entityType !== entityType) return false
    if (!normalizedQuery) return true
    return [
      change.title,
      change.detail,
      change.entityType,
      change.entityId,
      ...change.changedFields,
    ].join(' ').toLocaleLowerCase().includes(normalizedQuery)
  })
}

export function formatChangePayload(value?: Record<string, unknown> | null): string {
  if (!value || Object.keys(value).length === 0) return '해당 상태가 없습니다.'
  return JSON.stringify(value, null, 2)
}

function snapshotLabel(snapshot: AnalysisSnapshotReference): string {
  const normalizedStatus = snapshot.status.toLocaleLowerCase()
  const knownStatuses: AnalysisStatus[] = [
    'queued',
    'running',
    'completed',
    'partial',
    'unsupported',
    'failed',
  ]
  const status = knownStatuses.includes(normalizedStatus as AnalysisStatus)
    ? analysisStatusLabel(normalizedStatus as AnalysisStatus)
    : humanizeToken(snapshot.status)
  return `${formatDateTime(snapshot.generatedAt)} · ${status}`
}

export function ChangeReviewPanel({ projectId, dataSource }: ChangeReviewPanelProps) {
  const [review, setReview] = useState<ChangeReviewResponse>()
  const [baseSnapshotId, setBaseSnapshotId] = useState('')
  const [targetSnapshotId, setTargetSnapshotId] = useState('')
  const [changeType, setChangeType] = useState(ALL)
  const [entityType, setEntityType] = useState(ALL)
  const [query, setQuery] = useState('')
  const [selectedChangeId, setSelectedChangeId] = useState<string>()
  const [isLoading, setIsLoading] = useState(false)
  const [error, setError] = useState<string>()
  const activeRequest = useRef<AbortController>()

  const loadReview = useCallback(async (
    baseId?: string,
    targetId?: string,
  ) => {
    if (dataSource !== 'api') return
    activeRequest.current?.abort()
    const controller = new AbortController()
    activeRequest.current = controller
    setIsLoading(true)
    setError(undefined)
    try {
      const nextReview = await systemGraphApi.getChanges(
        projectId,
        baseId || undefined,
        targetId || undefined,
        controller.signal,
      )
      if (controller.signal.aborted) return
      const resolvedTarget = nextReview.target?.id
        ?? targetId
        ?? nextReview.availableSnapshots[0]?.id
        ?? ''
      const resolvedBase = nextReview.base?.id
        ?? baseId
        ?? nextReview.availableSnapshots.find((snapshot) => snapshot.id !== resolvedTarget)?.id
        ?? ''
      setReview(nextReview)
      setBaseSnapshotId(resolvedBase)
      setTargetSnapshotId(resolvedTarget)
      setChangeType(ALL)
      setEntityType(ALL)
      setQuery('')
      setSelectedChangeId(nextReview.changes[0]?.id)
    } catch (cause) {
      if (controller.signal.aborted) return
      setReview(undefined)
      setError(cause instanceof Error ? cause.message : '변경 리뷰를 불러오지 못했습니다.')
    } finally {
      if (activeRequest.current === controller) {
        activeRequest.current = undefined
        setIsLoading(false)
      }
    }
  }, [dataSource, projectId])

  useEffect(() => {
    setReview(undefined)
    setBaseSnapshotId('')
    setTargetSnapshotId('')
    setSelectedChangeId(undefined)
    setError(undefined)
    if (dataSource === 'api') void loadReview()
    return () => activeRequest.current?.abort()
  }, [dataSource, loadReview, projectId])

  const entityTypes = useMemo(() => [...new Set([
    ...Object.keys(review?.summary.byEntityType ?? {}),
    ...(review?.changes.map((change) => change.entityType) ?? []),
  ])].sort((left, right) => left.localeCompare(right)), [review])

  const availableChangeTypes = useMemo(() => [...new Set(
    review?.changes.map((change) => normalizeChangeType(change.changeType)) ?? [],
  )].sort(), [review])

  const filteredChanges = useMemo(() => filterStructuralChanges(review?.changes ?? [], {
    changeType,
    entityType,
    query,
  }), [changeType, entityType, query, review?.changes])

  const selectedChange = filteredChanges.find((change) => change.id === selectedChangeId)
    ?? filteredChanges[0]
  const changePagination = usePagination(filteredChanges, {
    density: 'standard',
    resetKey: `${review?.base?.id ?? ''}\u0000${review?.target?.id ?? ''}\u0000${changeType}\u0000${entityType}\u0000${query}`,
    initialIndex: filteredChanges.findIndex((change) => change.id === selectedChange?.id),
  })

  useEffect(() => {
    setSelectedChangeId((current) => (
      current && filteredChanges.some((change) => change.id === current)
        ? current
        : filteredChanges[0]?.id
    ))
  }, [filteredChanges])

  const compare = (event: FormEvent) => {
    event.preventDefault()
    if (!baseSnapshotId || !targetSnapshotId || baseSnapshotId === targetSnapshotId) return
    void loadReview(baseSnapshotId, targetSnapshotId)
  }

  if (dataSource !== 'api') {
    return (
      <Card className="change-review-state-card">
        <EmptyState
          icon={<GitCompareArrows size={25} />}
          title="데모에서는 스냅샷을 비교하지 않습니다."
          description="변경 리뷰는 실제 프로젝트에서 보존된 두 분석 스냅샷이 있을 때 사용할 수 있습니다."
        />
      </Card>
    )
  }

  if (isLoading && !review) {
    return (
      <Card className="change-review-state-card">
        <div className="change-review-loading" role="status">
          <LoaderCircle className="spin" size={25} />
          <strong>비교 가능한 분석 스냅샷을 확인하고 있습니다.</strong>
          <span>구조 변경과 연결된 근거를 준비합니다.</span>
        </div>
      </Card>
    )
  }

  if (error) {
    return (
      <Card className="change-review-state-card">
        <EmptyState
          icon={<CircleAlert size={25} />}
          title="변경 리뷰를 준비하지 못했습니다."
          description={error}
          action={(
            <Button onClick={() => void loadReview(baseSnapshotId, targetSnapshotId)}>
              <RefreshCw size={14} /> 다시 시도
            </Button>
          )}
        />
      </Card>
    )
  }

  if (!review) return null

  const snapshots = review.availableSnapshots
  const canCompareSelection = Boolean(
    baseSnapshotId
    && targetSnapshotId
    && baseSnapshotId !== targetSnapshotId
    && !isLoading,
  )

  return (
    <div className="change-review">
      <Card className="change-review-picker">
        <div className="card-heading">
          <div>
            <span className="eyebrow">Structural comparison</span>
            <h2>비교할 분석 스냅샷</h2>
            <p>기준 시점과 대상 시점 사이에 달라진 구조만 검토합니다.</p>
          </div>
          <Badge tone={review.comparable ? 'teal' : 'muted'}>{snapshots.length}개 보존</Badge>
        </div>
        <form className="change-review-picker__form" onSubmit={compare}>
          <label>
            <span>기준 스냅샷</span>
            <select value={baseSnapshotId} onChange={(event) => setBaseSnapshotId(event.target.value)}>
              <option value="">선택하세요</option>
              {snapshots.map((snapshot) => (
                <option key={snapshot.id} value={snapshot.id}>{snapshotLabel(snapshot)}</option>
              ))}
            </select>
          </label>
          <ArrowRight className="change-review-picker__arrow" size={18} aria-hidden="true" />
          <label>
            <span>대상 스냅샷</span>
            <select value={targetSnapshotId} onChange={(event) => setTargetSnapshotId(event.target.value)}>
              <option value="">선택하세요</option>
              {snapshots.map((snapshot) => (
                <option key={snapshot.id} value={snapshot.id}>{snapshotLabel(snapshot)}</option>
              ))}
            </select>
          </label>
          <Button variant="primary" type="submit" disabled={!canCompareSelection}>
            {isLoading ? <LoaderCircle className="spin" size={14} /> : <GitCompareArrows size={14} />}
            {isLoading ? '비교 중' : '비교'}
          </Button>
        </form>
        {baseSnapshotId && baseSnapshotId === targetSnapshotId && (
          <InlineNotice tone="warning">서로 다른 두 스냅샷을 선택해 주세요.</InlineNotice>
        )}
      </Card>

      {!review.comparable ? (
        <Card className="change-review-state-card">
          <EmptyState
            icon={<GitCompareArrows size={25} />}
            title="비교할 스냅샷이 부족합니다."
            description="분석을 한 번 더 실행하면 이전 상태와 최신 상태를 비교할 수 있습니다."
          />
        </Card>
      ) : (
        <>
          <section className="change-review-summary" aria-label="구조 변경 요약">
            <Card><span>전체 변경</span><strong>{review.summary.total}</strong><small>두 스냅샷의 구조 차이</small></Card>
            <Card><span>추가</span><strong>{review.summary.added}</strong><small>새로 발견된 엔터티</small></Card>
            <Card><span>삭제</span><strong>{review.summary.removed}</strong><small>대상에서 사라진 엔터티</small></Card>
            <Card><span>수정</span><strong>{review.summary.modified}</strong><small>속성이 달라진 엔터티</small></Card>
          </section>

          {entityTypes.length > 0 && (
            <div className="change-review-entity-summary" aria-label="엔터티 종류별 변경 수">
              {entityTypes.map((type) => (
                <span key={type}>
                  <strong>{humanizeToken(type)}</strong>
                  {review.summary.byEntityType[type]?.total
                    ?? review.changes.filter((change) => change.entityType === type).length}
                </span>
              ))}
            </div>
          )}

          {review.summary.total === 0 ? (
            <Card className="change-review-state-card">
              <EmptyState
                icon={<CheckCircle2 size={25} />}
                title="두 스냅샷의 구조가 같습니다."
                description="노드, 관계, 테이블과 요청 흐름에서 검토할 변경을 발견하지 못했습니다."
              />
            </Card>
          ) : (
            <>
              <div className="change-review-toolbar">
                <label className="search-field search-field--wide">
                  <Search size={15} />
                  <input
                    value={query}
                    onChange={(event) => setQuery(event.target.value)}
                    placeholder="이름, 식별자 또는 변경 필드 검색"
                  />
                </label>
                <label className="change-review-entity-filter">
                  <span>엔터티 종류</span>
                  <select value={entityType} onChange={(event) => setEntityType(event.target.value)}>
                    <option value={ALL}>전체</option>
                    {entityTypes.map((type) => <option key={type} value={type}>{humanizeToken(type)}</option>)}
                  </select>
                </label>
                <SegmentedControl
                  label="변경 유형"
                  value={changeType}
                  onChange={setChangeType}
                  options={[
                    { value: ALL, label: '전체', count: review.summary.total },
                    ...availableChangeTypes.map((type) => ({
                      value: type,
                      label: changeTypeLabel(type),
                      count: review.changes.filter((change) => normalizeChangeType(change.changeType) === type).length,
                    })),
                  ]}
                />
              </div>

              <div className="change-review-layout">
                <Card className="change-review-list-card">
                  <div className="card-heading">
                    <div><span className="eyebrow">Changed entities</span><h2>변경 목록</h2></div>
                    <Badge tone="navy">{filteredChanges.length}</Badge>
                  </div>
                  <div className="change-review-list">
                    {changePagination.items.map((change) => (
                      <button
                        key={change.id}
                        className={selectedChange?.id === change.id ? 'is-selected' : ''}
                        aria-pressed={selectedChange?.id === change.id}
                        onClick={() => setSelectedChangeId(change.id)}
                      >
                        <span className="change-review-list__icon"><FileDiff size={16} /></span>
                        <span className="change-review-list__body">
                          <span>
                            <Badge tone={changeTypeTone(change.changeType)}>{changeTypeLabel(change.changeType)}</Badge>
                            <Badge tone="muted">{humanizeToken(change.entityType)}</Badge>
                          </span>
                          <strong>{change.title}</strong>
                          <small>{change.detail || change.entityId}</small>
                        </span>
                        <span className="change-review-list__meta">{change.changedFields.length}개 필드</span>
                        <ArrowRight size={14} aria-hidden="true" />
                      </button>
                    ))}
                    {!filteredChanges.length && (
                      <EmptyState
                        icon={<Search size={22} />}
                        title="조건에 맞는 변경이 없습니다."
                        description="검색어나 변경 유형, 엔터티 필터를 바꿔 보세요."
                      />
                    )}
                  </div>
                  <Pagination
                    page={changePagination.page}
                    pageSize={changePagination.pageSize}
                    totalItems={changePagination.totalItems}
                    onPageChange={changePagination.setPage}
                    label="구조 변경"
                  />
                </Card>

                {selectedChange && (
                  <Card className="change-review-detail">
                    <div className="change-review-detail__heading">
                      <div>
                        <Badge tone={changeTypeTone(selectedChange.changeType)}>{changeTypeLabel(selectedChange.changeType)}</Badge>
                        <Badge tone="navy">{humanizeToken(selectedChange.entityType)}</Badge>
                      </div>
                      <code>{selectedChange.entityId}</code>
                    </div>
                    <h2>{selectedChange.title}</h2>
                    <p>{selectedChange.detail || '구조 속성의 변경 내용을 비교합니다.'}</p>

                    {selectedChange.changedFields.length > 0 && (
                      <section className="change-review-fields">
                        <strong>변경 필드</strong>
                        <div>{selectedChange.changedFields.map((field) => <code key={field}>{field}</code>)}</div>
                      </section>
                    )}

                    <div className="change-review-payloads">
                      <section>
                        <h3>이전 상태</h3>
                        <pre><code>{formatChangePayload(selectedChange.before)}</code></pre>
                      </section>
                      <section>
                        <h3>변경 후</h3>
                        <pre><code>{formatChangePayload(selectedChange.after)}</code></pre>
                      </section>
                    </div>

                    {selectedChange.affectedNodeIds.length > 0 && (
                      <section className="change-review-affected">
                        <strong><Network size={14} /> 영향 연결 노드</strong>
                        <div>
                          {selectedChange.affectedNodeIds.map((nodeId) => (
                            <Link key={nodeId} to={`/graph?node=${encodeURIComponent(nodeId)}`}>{nodeId}</Link>
                          ))}
                        </div>
                      </section>
                    )}

                    <div className="change-review-evidence">
                      <section>
                        <div><strong>이전 근거</strong><span>{selectedChange.beforeEvidence.length}</span></div>
                        <EvidenceList items={selectedChange.beforeEvidence} compact />
                      </section>
                      <section>
                        <div><strong>변경 후 근거</strong><span>{selectedChange.afterEvidence.length}</span></div>
                        <EvidenceList items={selectedChange.afterEvidence} compact />
                      </section>
                    </div>
                  </Card>
                )}
              </div>
            </>
          )}
        </>
      )}
    </div>
  )
}
