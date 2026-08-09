import {
  CheckCircle2,
  CircleAlert,
  Clock3,
  EyeOff,
  GitFork,
  LoaderCircle,
  Network,
  PauseCircle,
  RefreshCw,
  RotateCcw,
  Save,
  Search,
} from 'lucide-react'
import { type FormEvent, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { usePagination } from '../hooks/usePagination'
import { formatDateTime, humanizeToken } from '../lib/format'
import { systemGraphApi } from '../services/api'
import type {
  RelationReview,
  RelationReviewDecision,
  SystemEdge,
  SystemNode,
} from '../types/domain'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  DerivationBadge,
  EmptyState,
  EvidenceList,
  InlineNotice,
  Pagination,
  SegmentedControl,
} from './ui'

type RelationDecisionFilter = 'all' | RelationReviewDecision

const decisionOptions: Array<{
  value: RelationReviewDecision
  label: string
  description: string
}> = [
  { value: 'default', label: '미검토', description: '분석기의 기본 판단을 그대로 사용합니다.' },
  { value: 'confirmed', label: '확인됨', description: '코드와 근거를 검토해 유효한 관계로 확인했습니다.' },
  { value: 'hidden', label: '숨김', description: '오탐 또는 현재 조사에서 불필요한 관계로 처리합니다.' },
  { value: 'on_hold', label: '보류', description: '추가 근거나 담당자 확인 전까지 판단을 미룹니다.' },
]

export function relationDecisionLabel(decision: RelationReviewDecision): string {
  return decisionOptions.find((option) => option.value === decision)?.label
    ?? humanizeToken(decision)
}

export function relationDecisionTone(decision: RelationReviewDecision): string {
  if (decision === 'confirmed') return 'success'
  if (decision === 'hidden') return 'muted'
  if (decision === 'on_hold') return 'warning'
  return 'neutral'
}

export function isReviewableRelation(edge: Pick<SystemEdge, 'derivation'>): boolean {
  const derivation = edge.derivation.trim().toLowerCase()
  return derivation === 'inferred'
    || derivation.includes('inference')
    || derivation.includes('heuristic')
}

export function reviewableRelationCount(
  relations: ReadonlyArray<Pick<SystemEdge, 'id' | 'derivation'>>,
): number {
  return new Set(relations.filter(isReviewableRelation).map((relation) => relation.id)).size
}

function toLocalDateTime(value?: string): string {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return local.toISOString().slice(0, 16)
}

function toIsoDateTime(value: string): string | null {
  if (!value) return null
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? null : date.toISOString()
}

function decisionIcon(decision: RelationReviewDecision) {
  if (decision === 'confirmed') return CheckCircle2
  if (decision === 'hidden') return EyeOff
  if (decision === 'on_hold') return PauseCircle
  return GitFork
}

function reviewsFromEdges(edges: readonly SystemEdge[]): RelationReview[] {
  return edges.filter(isReviewableRelation).map((edge) => ({
    relationId: edge.id,
    sourceNodeId: edge.source,
    targetNodeId: edge.target,
    kind: edge.kind,
    derivation: edge.derivation,
    confidence: edge.confidence,
    decision: edge.reviewDecision ?? 'default',
    storedDecision: edge.reviewStoredDecision ?? edge.reviewDecision ?? 'default',
    note: edge.reviewNote,
    updatedAt: edge.reviewedAt,
    expiresAt: edge.reviewExpiresAt,
    expired: edge.reviewExpired,
    evidence: edge.evidence,
  }))
}

export function RelationReviewPanel({
  projectId,
  dataSource,
  nodes,
  edges,
}: {
  projectId: string
  dataSource: 'api' | 'demo'
  nodes: SystemNode[]
  edges: SystemEdge[]
}) {
  const [relations, setRelations] = useState<RelationReview[]>(() => reviewsFromEdges(edges))
  const [query, setQuery] = useState('')
  const [decisionFilter, setDecisionFilter] = useState<RelationDecisionFilter>('all')
  const [selectedRelationId, setSelectedRelationId] = useState<string>()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string>()
  const requestRef = useRef<AbortController>()
  const nodeById = useMemo(() => new Map(nodes.map((node) => [node.id, node])), [nodes])

  const load = useCallback(async () => {
    requestRef.current?.abort()
    if (dataSource !== 'api') {
      setRelations(reviewsFromEdges(edges))
      return
    }
    const controller = new AbortController()
    requestRef.current = controller
    setLoading(true)
    setError(undefined)
    try {
      const response = await systemGraphApi.getRelationReviews(projectId, controller.signal)
      if (controller.signal.aborted) return
      setRelations(response.relations)
      setSelectedRelationId((current) => (
        current && response.relations.some((relation) => relation.relationId === current)
          ? current
          : response.relations[0]?.relationId
      ))
    } catch (cause) {
      if (controller.signal.aborted) return
      setError(cause instanceof Error ? cause.message : '관계 검토 상태를 불러오지 못했습니다.')
    } finally {
      if (requestRef.current === controller) {
        requestRef.current = undefined
        setLoading(false)
      }
    }
  }, [dataSource, edges, projectId])

  useEffect(() => {
    setRelations(reviewsFromEdges(edges))
    setSelectedRelationId(undefined)
    void load()
    return () => requestRef.current?.abort()
    // edges is intentionally included so a new analysis replaces the review candidates.
  }, [edges, load])

  const filteredRelations = useMemo(() => {
    const normalized = query.trim().toLowerCase()
    return relations.filter((relation) => {
      if (decisionFilter !== 'all' && relation.decision !== decisionFilter) return false
      if (!normalized) return true
      const source = nodeById.get(relation.sourceNodeId)
      const target = nodeById.get(relation.targetNodeId)
      return [
        relation.kind,
        relation.derivation,
        source?.label,
        source?.qualifiedName,
        target?.label,
        target?.qualifiedName,
        relation.note,
      ].filter(Boolean).join(' ').toLowerCase().includes(normalized)
    })
  }, [decisionFilter, nodeById, query, relations])
  const selectedRelation = filteredRelations.find((relation) => relation.relationId === selectedRelationId)
    ?? filteredRelations[0]
  const pagination = usePagination(filteredRelations, {
    density: 'standard',
    resetKey: `${query}\u0000${decisionFilter}\u0000${relations.length}`,
    initialIndex: filteredRelations.findIndex((relation) => relation.relationId === selectedRelation?.relationId),
  })

  useEffect(() => {
    setSelectedRelationId((current) => (
      current && filteredRelations.some((relation) => relation.relationId === current)
        ? current
        : filteredRelations[0]?.relationId
    ))
  }, [filteredRelations])

  const updateRelation = (next: RelationReview) => {
    setRelations((current) => current.map((relation) => (
      relation.relationId === next.relationId ? next : relation
    )))
  }

  const decisionCounts = useMemo(() => relations.reduce<Record<string, number>>((counts, relation) => {
    counts[relation.decision] = (counts[relation.decision] ?? 0) + 1
    return counts
  }, {}), [relations])

  return (
    <div className="relation-review">
      <Card className="relation-review-intro">
        <div className="card-heading">
          <div>
            <span className="eyebrow">Relation decisions</span>
            <h2>관계 판단 검토</h2>
            <p>분석기가 만든 관계를 코드 근거와 함께 확인하고, 숨김이나 보류 판단을 기록합니다.</p>
          </div>
          <Button onClick={() => void load()} disabled={loading}>
            <RefreshCw className={loading ? 'spin' : undefined} size={14} /> 새로고침
          </Button>
        </div>
        <div className="relation-review-summary" aria-label="관계 판단 요약">
          {decisionOptions.map((option) => (
            <button
              key={option.value}
              className={decisionFilter === option.value ? 'is-selected' : ''}
              aria-pressed={decisionFilter === option.value}
              onClick={() => setDecisionFilter((current) => current === option.value ? 'all' : option.value)}
            >
              <span>{option.label}</span><strong>{decisionCounts[option.value] ?? 0}</strong>
            </button>
          ))}
        </div>
      </Card>

      {dataSource !== 'api' && (
        <InlineNotice tone="warning">데모에서는 판단을 저장하지 않습니다. 목록 탐색과 상태 UI만 확인할 수 있습니다.</InlineNotice>
      )}
      {error && (
        <InlineNotice tone="danger">
          {error} <Button onClick={() => void load()}><RefreshCw size={13} /> 다시 시도</Button>
        </InlineNotice>
      )}

      <div className="relation-review-toolbar">
        <label className="search-field search-field--wide">
          <Search size={15} />
          <input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="구성 요소, 관계 종류 또는 메모 검색" />
        </label>
        <SegmentedControl
          label="관계 판단 필터"
          value={decisionFilter}
          onChange={setDecisionFilter}
          options={[
            { value: 'all', label: '전체', count: relations.length },
            { value: 'confirmed', label: '확인됨', count: decisionCounts.confirmed ?? 0 },
            { value: 'hidden', label: '숨김', count: decisionCounts.hidden ?? 0 },
            { value: 'on_hold', label: '보류', count: decisionCounts.on_hold ?? 0 },
          ]}
        />
      </div>

      <div className="relation-review-layout">
        <Card className="relation-review-list-card">
          <div className="relation-review-list" aria-busy={loading}>
            {pagination.items.map((relation) => {
              const source = nodeById.get(relation.sourceNodeId)
              const target = nodeById.get(relation.targetNodeId)
              const Icon = decisionIcon(relation.decision)
              return (
                <button
                  key={relation.relationId}
                  className={selectedRelation?.relationId === relation.relationId ? 'is-selected' : ''}
                  aria-pressed={selectedRelation?.relationId === relation.relationId}
                  onClick={() => setSelectedRelationId(relation.relationId)}
                >
                  <span className="relation-review-list__icon"><Icon size={15} /></span>
                  <span className="relation-review-list__body">
                    <strong>{source?.label ?? relation.sourceNodeId}</strong>
                    <span><GitFork size={12} /> {humanizeToken(relation.kind)}</span>
                    <strong>{target?.label ?? relation.targetNodeId}</strong>
                  </span>
                  <Badge tone={relationDecisionTone(relation.decision)}>{relationDecisionLabel(relation.decision)}</Badge>
                </button>
              )
            })}
            {loading && !relations.length && <div className="relation-review-loading" role="status"><LoaderCircle className="spin" size={20} /> 관계를 불러오는 중입니다.</div>}
            {!loading && !filteredRelations.length && (
              <EmptyState
                icon={<Network size={23} />}
                title="조건에 맞는 관계가 없습니다."
                description="필터를 바꾸거나 다른 검색어를 입력해 보세요."
              />
            )}
          </div>
          <Pagination
            page={pagination.page}
            pageSize={pagination.pageSize}
            totalItems={pagination.totalItems}
            onPageChange={pagination.setPage}
            label="관계 검토"
          />
        </Card>

        {selectedRelation && (
          <RelationReviewDetail
            key={selectedRelation.relationId}
            projectId={projectId}
            relation={selectedRelation}
            source={nodeById.get(selectedRelation.sourceNodeId)}
            target={nodeById.get(selectedRelation.targetNodeId)}
            readOnly={dataSource !== 'api'}
            onUpdated={updateRelation}
          />
        )}
      </div>
    </div>
  )
}

function RelationReviewDetail({
  projectId,
  relation,
  source,
  target,
  readOnly,
  onUpdated,
}: {
  projectId: string
  relation: RelationReview
  source?: SystemNode
  target?: SystemNode
  readOnly: boolean
  onUpdated: (relation: RelationReview) => void
}) {
  const [decision, setDecision] = useState<RelationReviewDecision>(relation.storedDecision ?? relation.decision)
  const [note, setNote] = useState(relation.note ?? '')
  const [expiresAt, setExpiresAt] = useState(toLocalDateTime(relation.expiresAt))
  const [saving, setSaving] = useState(false)
  const [message, setMessage] = useState<string>()
  const [error, setError] = useState<string>()
  const option = decisionOptions.find((item) => item.value === decision)!

  useEffect(() => {
    setDecision(relation.storedDecision ?? relation.decision)
    setNote(relation.note ?? '')
    setExpiresAt(toLocalDateTime(relation.expiresAt))
  }, [relation.decision, relation.expiresAt, relation.note, relation.storedDecision])

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (readOnly || saving) return
    setSaving(true)
    setMessage(undefined)
    setError(undefined)
    try {
      const updated = await systemGraphApi.updateRelationReview(projectId, relation.relationId, {
        decision,
        note: note.trim() || undefined,
        expiresAt: toIsoDateTime(expiresAt),
      })
      onUpdated(updated)
      setMessage('관계 판단을 저장했습니다.')
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '관계 판단을 저장하지 못했습니다.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <Card className="relation-review-detail">
      <div className="relation-review-detail__heading">
        <div><DerivationBadge value={relation.derivation} /><Badge>{humanizeToken(relation.kind)}</Badge></div>
        <ConfidenceBadge value={relation.confidence} />
      </div>
      <div className="relation-endpoints">
        <span><small>출발</small><strong>{source?.label ?? relation.sourceNodeId}</strong><code>{source?.qualifiedName}</code></span>
        <GitFork size={18} aria-hidden="true" />
        <span><small>도착</small><strong>{target?.label ?? relation.targetNodeId}</strong><code>{target?.qualifiedName}</code></span>
      </div>
      {relation.expired && (
        <InlineNotice tone="warning">
          저장된 {relationDecisionLabel(relation.storedDecision ?? 'default')} 판단이 만료되어 현재는 미검토로 표시됩니다.
        </InlineNotice>
      )}
      <form className="review-form" onSubmit={(event) => void submit(event)}>
        <fieldset disabled={readOnly || saving}>
          <legend>검토 판단</legend>
          <div className="review-decision-grid">
            {decisionOptions.map((item) => {
              const Icon = decisionIcon(item.value)
              return (
                <label key={item.value} className={decision === item.value ? 'is-selected' : ''}>
                  <input type="radio" name={`relation-decision-${relation.relationId}`} value={item.value} checked={decision === item.value} onChange={() => setDecision(item.value)} />
                  <Icon size={16} />
                  <span><strong>{item.label}</strong><small>{item.description}</small></span>
                </label>
              )
            })}
          </div>
        </fieldset>
        <p className="review-form__guidance"><CircleAlert size={14} /> {option.description}</p>
        <label className="review-form__note"><span>판단 메모</span><textarea maxLength={2000} value={note} onChange={(event) => setNote(event.target.value)} placeholder="판단 근거, 확인한 담당자 또는 다시 볼 조건을 남겨 주세요." disabled={readOnly || saving} /></label>
        <label className="review-form__expiry"><span><Clock3 size={14} /> 재검토 시점</span><input type="datetime-local" value={expiresAt} min={toLocalDateTime(new Date().toISOString())} onChange={(event) => setExpiresAt(event.target.value)} disabled={readOnly || saving} /><small>비워 두면 판단이 만료되지 않습니다.</small></label>
        {message && <InlineNotice tone="success">{message}</InlineNotice>}
        {error && <InlineNotice tone="danger">{error}</InlineNotice>}
        <div className="review-form__actions">
          <Button type="button" onClick={() => { setDecision('default'); setNote(''); setExpiresAt('') }} disabled={readOnly || saving}><RotateCcw size={14} /> 기본값으로</Button>
          <Button variant="primary" type="submit" disabled={readOnly || saving}>
            {saving ? <LoaderCircle className="spin" size={14} /> : <Save size={14} />} 판단 저장
          </Button>
        </div>
      </form>
      <section className="detail-section">
        <div className="detail-section__title"><strong>코드 근거</strong><span>{relation.evidence.length}</span></div>
        <EvidenceList items={relation.evidence} compact />
      </section>
      {relation.updatedAt && <p className="review-audit">마지막 검토 {formatDateTime(relation.updatedAt)}{relation.expiresAt ? ` · ${formatDateTime(relation.expiresAt)} 재검토` : ''}</p>}
    </Card>
  )
}
