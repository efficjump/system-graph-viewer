import {
  Boxes,
  Braces,
  Clock3,
  Code2,
  Database,
  ExternalLink,
  FileCode2,
  Gauge,
  Globe2,
  Layers3,
  LoaderCircle,
  Radio,
  Route,
  Search,
  ServerCog,
  Sparkles,
  Workflow,
  X,
  type LucideIcon,
} from 'lucide-react'
import { type FormEvent, useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  EvidenceList,
  InlineNotice,
  PageHeader,
  Pagination,
  SegmentedControl,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { formatConfidence, humanizeToken } from '../lib/format'
import { usePagination } from '../hooks/usePagination'
import { systemGraphApi } from '../services/api'
import type {
  AssistantStatus,
  FeatureSearchResult,
  FlowExplanation,
  FlowSearchResponse,
  FlowSearchResult,
  RequestFlow,
} from '../types/domain'

type FlowFilter = 'all' | 'observed' | 'static'

interface PresentedFlow {
  flow: RequestFlow
  title: string
  summary: string
  match?: FlowSearchResult
}

const stepIcons: Record<string, LucideIcon> = {
  CLIENT_REQUEST: Code2,
  ENDPOINT: Globe2,
  HTTP: Globe2,
  CONTROLLER: Route,
  SERVICE: ServerCog,
  METHOD: Braces,
  TRANSACTION: ServerCog,
  MAPPER: Database,
  SQL: Database,
  SQL_STATEMENT: Database,
  TABLE: Boxes,
  EXTERNAL_API: ExternalLink,
  EXTERNAL_SYSTEM: ExternalLink,
  EVENT: Radio,
}

function isSqlStep(kind: string): boolean {
  return kind === 'SQL' || kind === 'SQL_STATEMENT'
}

function localMatches(flow: RequestFlow, query: string): boolean {
  const normalized = query.trim().toLowerCase()
  if (!normalized) return true
  return [
    flow.name,
    flow.entrypoint,
    flow.description,
    flow.handler,
    flow.module,
    ...(flow.clients ?? []),
    ...(flow.methods ?? []),
    ...(flow.services ?? []),
    ...(flow.persistence ?? []),
    ...(flow.resources ?? []),
    ...(flow.operations ?? []),
    ...flow.tags,
    ...flow.steps.flatMap((step) => [step.label, step.detail, step.operation, step.relation]),
  ].filter(Boolean).join(' ').toLowerCase().includes(normalized)
}

export function FlowsPage() {
  return <WorkspaceGate><FlowsContent /></WorkspaceGate>
}

function FlowsContent() {
  const { snapshot, selectedProjectId, dataSource } = useWorkspace()
  const [searchParams, setSearchParams] = useSearchParams()
  const urlQuery = searchParams.get('q')?.trim() ?? ''
  const [draftQuery, setDraftQuery] = useState(urlQuery)
  const [submittedQuery, setSubmittedQuery] = useState(urlQuery)
  const [filter, setFilter] = useState<FlowFilter>('all')
  const [selectedStepId, setSelectedStepId] = useState<string>()
  const [searchResponse, setSearchResponse] = useState<FlowSearchResponse>()
  const [searchError, setSearchError] = useState<string>()
  const [isSearching, setIsSearching] = useState(false)
  const [assistantStatus, setAssistantStatus] = useState<AssistantStatus>()
  const [explanation, setExplanation] = useState<FlowExplanation>()
  const [explanationError, setExplanationError] = useState<string>()
  const [isExplaining, setIsExplaining] = useState(false)

  const flows = useMemo(() => snapshot?.flows ?? [], [snapshot])

  useEffect(() => {
    setDraftQuery(urlQuery)
    setSubmittedQuery(urlQuery)
    setSearchResponse(undefined)
    setSearchError(undefined)
  }, [selectedProjectId, urlQuery])

  useEffect(() => {
    if (dataSource !== 'api') {
      setAssistantStatus(undefined)
      return
    }
    let active = true
    void systemGraphApi.getAssistantStatus()
      .then((status) => { if (active) setAssistantStatus(status) })
      .catch(() => { if (active) setAssistantStatus(undefined) })
    return () => { active = false }
  }, [dataSource, selectedProjectId])

  useEffect(() => {
    if (!submittedQuery || !selectedProjectId || dataSource !== 'api') {
      setIsSearching(false)
      return
    }
    const controller = new AbortController()
    setIsSearching(true)
    setSearchError(undefined)
    void systemGraphApi.searchFlows(selectedProjectId, submittedQuery, controller.signal)
      .then((response) => setSearchResponse(response))
      .catch((cause: unknown) => {
        if (!(cause instanceof DOMException && cause.name === 'AbortError')) {
          setSearchResponse(undefined)
          setSearchError(cause instanceof Error ? cause.message : '기능 검색에 실패했습니다.')
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setIsSearching(false)
      })
    return () => controller.abort()
  }, [dataSource, selectedProjectId, submittedQuery])

  const requestedFeatureId = searchParams.get('feature')
  const selectedFeature = submittedQuery && searchResponse?.features.length
    ? searchResponse.features.find((feature) => feature.featureId === requestedFeatureId)
      ?? searchResponse.features[0]
    : undefined

  const presentedFlows = useMemo(() => {
    let candidates: PresentedFlow[]
    if (submittedQuery && searchResponse) {
      const featureFlowIds = selectedFeature ? new Set(selectedFeature.flowIds) : undefined
      candidates = searchResponse.results
        .filter((result) => !featureFlowIds || featureFlowIds.has(result.flowId))
        .flatMap((result) => {
        const flow = flows.find((candidate) => candidate.id === result.flowId)
        return flow ? [{
          flow,
          title: result.title || flow.name,
          summary: result.summary || flow.description,
          match: result,
        }] : []
      })
    } else {
      candidates = flows
        .filter((flow) => !submittedQuery || localMatches(flow, submittedQuery))
        .map((flow) => ({ flow, title: flow.name, summary: flow.description }))
    }
    return candidates.filter(({ flow }) => (
      filter === 'all' || (filter === 'observed' ? flow.executionObserved : !flow.executionObserved)
    ))
  }, [filter, flows, searchResponse, selectedFeature, submittedQuery])

  const requestedFlowId = searchParams.get('flow')
  const preferredFlowId = requestedFlowId && (!selectedFeature || selectedFeature.flowIds.includes(requestedFlowId))
    ? requestedFlowId
    : selectedFeature?.primaryFlowId
  const selectedPresentation = presentedFlows.find(({ flow }) => flow.id === preferredFlowId)
    ?? presentedFlows[0]
  const selectedFlow = selectedPresentation?.flow
  const flowPagination = usePagination(presentedFlows, {
    density: 'standard',
    resetKey: `${submittedQuery}\u0000${filter}\u0000${searchResponse?.mode ?? ''}\u0000${selectedFeature?.featureId ?? ''}`,
    initialIndex: presentedFlows.findIndex(({ flow }) => flow.id === selectedFlow?.id),
  })
  const selectedStep = selectedFlow?.steps.find((step) => step.id === selectedStepId)
    ?? selectedFlow?.steps[0]

  useEffect(() => {
    setExplanation(undefined)
    setExplanationError(undefined)
    if (
      !selectedFlow
      || !selectedProjectId
      || dataSource !== 'api'
      || !assistantStatus?.configured
      || !assistantStatus.available
    ) {
      setIsExplaining(false)
      return
    }
    const controller = new AbortController()
    setIsExplaining(true)
    void systemGraphApi.explainFlow(selectedProjectId, selectedFlow.id, controller.signal)
      .then(setExplanation)
      .catch((cause: unknown) => {
        if (!(cause instanceof DOMException && cause.name === 'AbortError')) {
          setExplanationError(cause instanceof Error ? cause.message : '기능 설명을 생성하지 못했습니다.')
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setIsExplaining(false)
      })
    return () => controller.abort()
  }, [assistantStatus?.available, assistantStatus?.configured, dataSource, selectedFlow, selectedProjectId])

  if (!snapshot) return null

  const totalLatency = selectedFlow?.steps.reduce((sum, step) => sum + (step.latencyMs ?? 0), 0) ?? 0
  const slowestStep = selectedFlow?.steps.reduce(
    (slowest, step) => (step.latencyMs ?? 0) > (slowest?.latencyMs ?? 0) ? step : slowest,
    selectedFlow.steps[0],
  )
  const sqlCount = selectedFlow?.steps.filter((step) => isSqlStep(step.kind)).length ?? 0
  const heroTitle = explanation?.title ?? selectedPresentation?.title ?? selectedFlow?.name
  const heroSummary = explanation?.summary ?? selectedPresentation?.summary ?? selectedFlow?.description
  const semanticSource = explanation?.source
    ?? (selectedPresentation?.match ? searchResponse?.mode : selectedFlow?.semanticSource)
    ?? 'STRUCTURAL'

  const updateLocation = (updates: Record<string, string | undefined>) => {
    const next = new URLSearchParams(searchParams)
    Object.entries(updates).forEach(([key, value]) => {
      if (value) next.set(key, value)
      else next.delete(key)
    })
    setSearchParams(next, { replace: true })
  }

  const submitSearch = (event: FormEvent) => {
    event.preventDefault()
    const normalized = draftQuery.replace(/\s+/g, ' ').trim()
    setSearchResponse(undefined)
    setSearchError(undefined)
    setSubmittedQuery(normalized)
    setSelectedStepId(undefined)
    updateLocation({ q: normalized || undefined, feature: undefined, flow: undefined })
  }

  const clearSearch = () => {
    setDraftQuery('')
    setSubmittedQuery('')
    setSearchResponse(undefined)
    setSearchError(undefined)
    updateLocation({ q: undefined, feature: undefined, flow: undefined })
  }

  const selectFeature = (feature: FeatureSearchResult) => {
    updateLocation({ feature: feature.featureId, flow: feature.primaryFlowId })
    setSelectedStepId(undefined)
  }

  const selectFlow = (flowId: string) => {
    updateLocation({ flow: flowId })
    setSelectedStepId(undefined)
  }

  return (
    <>
      <PageHeader
        eyebrow="Feature discovery"
        title="요청 흐름 탐색"
        description="자연어로 기능을 찾고, 실제 코드와 데이터 접근 근거를 따라 요청의 목적과 처리 과정을 확인합니다."
      />

      <Card className="flow-discovery">
        <div className="flow-discovery__intro">
          <span className="flow-discovery__icon"><Sparkles size={20} /></span>
          <div>
            <strong>어떤 기능을 찾고 계신가요?</strong>
            <p>기술 이름을 몰라도 동작이나 업무 목적을 문장으로 입력할 수 있습니다.</p>
          </div>
          <Badge tone={assistantStatus?.available ? 'violet' : 'muted'}>
            {assistantStatus?.available ? `${assistantStatus.model || '로컬 모델'} 연결됨` : '그래프 검색 사용 가능'}
          </Badge>
        </div>
        <form className="flow-discovery__form" onSubmit={submitSearch}>
          <label>
            <Search size={18} />
            <input
              value={draftQuery}
              onChange={(event) => setDraftQuery(event.target.value)}
              placeholder="예: 설정 목록을 조회하고 저장하는 기능"
              aria-label="자연어 기능 검색"
              maxLength={500}
            />
          </label>
          {submittedQuery && (
            <Button type="button" variant="ghost" onClick={clearSearch}>
              <X size={15} /> 초기화
            </Button>
          )}
          <Button type="submit" variant="primary" disabled={!draftQuery.trim() || isSearching}>
            {isSearching ? <LoaderCircle className="spin" size={16} /> : <Sparkles size={16} />}
            {isSearching ? '의도 분석 중' : '기능 찾기'}
          </Button>
        </form>
        {searchResponse && (
          <div className="flow-search-context" aria-live="polite">
            <span>
              <Badge tone={searchResponse.mode === 'MODEL_ASSISTED' ? 'violet' : 'neutral'}>
                {searchResponse.mode === 'MODEL_ASSISTED' ? '모델 보조' : '그래프 검색'}
              </Badge>
              <strong>{searchResponse.interpretedIntent}</strong>
            </span>
            <small>
              {searchResponse.message} · {searchResponse.features.length}개 기능 · {searchResponse.results.length}개 요청 흐름
            </small>
          </div>
        )}
        {searchError && (
          <InlineNotice tone="warning">
            {searchError} 현재 화면에서는 코드 용어가 직접 일치하는 결과를 표시합니다.
          </InlineNotice>
        )}
      </Card>

      {!!searchResponse?.features.length && (
        <FeatureCatalog
          features={searchResponse.features}
          selectedFeature={selectedFeature}
          onSelect={selectFeature}
        />
      )}

      <div className="flow-toolbar">
        <div className="flow-result-heading">
          <strong>
            {selectedFeature
              ? `${selectedFeature.title}의 요청 흐름`
              : submittedQuery ? `“${submittedQuery}” 검색 결과` : '분석된 기능 흐름'}
          </strong>
          <span>{presentedFlows.length}개</span>
        </div>
        <SegmentedControl
          label="흐름 근거 필터"
          value={filter}
          onChange={setFilter}
          options={[
            { value: 'all', label: '전체', count: snapshot.flows.length },
            { value: 'observed', label: '실행 관측', count: snapshot.flows.filter((item) => item.executionObserved).length },
            { value: 'static', label: '코드 분석', count: snapshot.flows.filter((item) => !item.executionObserved).length },
          ]}
        />
      </div>

      <div className="flow-layout">
        <Card className="flow-list-panel">
          <div className="panel-title"><Workflow size={16} /><strong>관련 요청 흐름</strong><span>{presentedFlows.length}</span></div>
          <div className="flow-list">
            {flowPagination.items.map(({ flow, title, summary, match }) => (
              <button
                key={flow.id}
                className={`flow-list__item ${selectedFlow?.id === flow.id ? 'is-selected' : ''}`}
                aria-pressed={selectedFlow?.id === flow.id}
                onClick={() => selectFlow(flow.id)}
              >
                <div className="flow-list__badges">
                  <Badge tone={flow.method === 'POST' ? 'coral' : 'navy'}>{flow.method ?? 'EVENT'}</Badge>
                  {flow.executionObserved ? <Badge tone="success">실행 관측</Badge> : <Badge tone="muted">코드 분석</Badge>}
                  {match && <Badge tone="violet">{Math.round(match.score * 100)}% 일치</Badge>}
                </div>
                <strong>{title}</strong>
                <p>{summary}</p>
                <code>{flow.entrypoint}</code>
                {match?.reason && <small className="flow-list__reason">{match.reason}</small>}
                <span><small>{flow.steps.length}개 단계</small><ConfidenceBadge value={flow.confidence} compact /></span>
              </button>
            ))}
            {!presentedFlows.length && (
              <div className="list-empty">
                <Search size={22} />
                <strong>연결되는 기능 흐름을 찾지 못했습니다.</strong>
                <span>업무 대상과 동작을 함께 입력하거나 검색어를 더 짧게 바꿔보세요.</span>
              </div>
            )}
          </div>
          <Pagination
            page={flowPagination.page}
            pageSize={flowPagination.pageSize}
            totalItems={flowPagination.totalItems}
            onPageChange={(page) => {
              flowPagination.setPage(page)
              const nextFlow = presentedFlows[(page - 1) * flowPagination.pageSize]?.flow
              if (nextFlow) selectFlow(nextFlow.id)
            }}
            label="요청 흐름"
          />
        </Card>

        {selectedFlow && (
          <div className="flow-content">
            <Card className="flow-hero">
              {selectedFeature && (
                <div className="flow-feature-context">
                  <span><Layers3 size={15} /> 사용자 기능</span>
                  <strong>{selectedFeature.title}</strong>
                  <p>{selectedFeature.summary}</p>
                </div>
              )}
              <div className="flow-hero__heading">
                <div>
                  <div className="flow-hero__tags">
                    <Badge tone={selectedFlow.method === 'POST' ? 'coral' : 'navy'}>{selectedFlow.method ?? 'EVENT'}</Badge>
                    {selectedFlow.executionObserved
                      ? <Badge tone="success"><Radio size={12} /> 실행 관측 포함</Badge>
                      : <Badge tone="muted"><Code2 size={12} /> 코드 기반</Badge>}
                    <Badge tone={semanticSource === 'MODEL_ASSISTED' ? 'violet' : 'neutral'}>
                      {isExplaining ? <LoaderCircle className="spin" size={12} /> : semanticSource === 'MODEL_ASSISTED' ? <Sparkles size={12} /> : <Layers3 size={12} />}
                      {isExplaining ? '기능 해석 중' : semanticSource === 'MODEL_ASSISTED' ? '모델 보조 설명' : '그래프 설명'}
                    </Badge>
                    <ConfidenceBadge value={selectedFlow.confidence} />
                  </div>
                  <h2>{heroTitle}</h2>
                  <p>{heroSummary}</p>
                </div>
              </div>

              <div className="flow-route">
                <Globe2 size={17} />
                <span><small>요청 진입점</small><code>{selectedFlow.entrypoint}</code></span>
              </div>

              <div className="flow-facts">
                {!!selectedFlow.clients?.length && <FlowFact label="프런트엔드 호출" values={selectedFlow.clients} />}
                {selectedFlow.handler && <FlowFact label="처리 핸들러" values={[selectedFlow.handler]} />}
                {selectedFlow.module && <FlowFact label="모듈" values={[selectedFlow.module]} />}
                {!!selectedFlow.methods?.length && <FlowFact label="연결된 메서드" values={selectedFlow.methods} />}
                {!!selectedFlow.services?.length && <FlowFact label="서비스" values={selectedFlow.services} />}
                {!!selectedFlow.persistence?.length && <FlowFact label="데이터 접근" values={selectedFlow.persistence} />}
                {!!selectedFlow.resources?.length && <FlowFact label="데이터 자원" values={selectedFlow.resources} />}
                {!!selectedFlow.operations?.length && <FlowFact label="관찰된 작업" values={selectedFlow.operations} />}
              </div>

              {!!explanation?.capabilities.length && (
                <div className="flow-capabilities">
                  <strong>이 흐름에서 확인된 역할</strong>
                  <ul>{explanation.capabilities.map((capability) => <li key={capability}>{capability}</li>)}</ul>
                </div>
              )}
              {explanationError && <small className="flow-explanation-error">{explanationError}</small>}

              <div className="flow-hero__metrics">
                <span><Clock3 size={17} /><strong>{totalLatency || '—'}<small>{totalLatency ? 'ms' : ''}</small></strong><small>관측 시간</small></span>
                <span><Database size={17} /><strong>{sqlCount}</strong><small>SQL 단계</small></span>
                <span><Gauge size={17} /><strong>{slowestStep?.latencyMs ?? '—'}<small>{slowestStep?.latencyMs ? 'ms' : ''}</small></strong><small>최장 단계</small></span>
              </div>
            </Card>

            <Card className="journey-card">
              <div className="card-heading">
                <div><span className="eyebrow">Execution path</span><h2>처리 단계</h2><p>각 단계가 어떤 관계로 연결되고 무슨 역할을 하는지 그래프 근거와 함께 표시합니다.</p></div>
                <span className="journey-total">{selectedFlow.steps.length}개 단계</span>
              </div>
              <div className="journey">
                {selectedFlow.steps.map((step, index) => {
                  const Icon = stepIcons[step.kind] ?? Braces
                  const selected = selectedStep?.id === step.id
                  return (
                    <div className="journey__unit" key={step.id}>
                      <button
                        className={`journey-step ${selected ? 'is-selected' : ''}`}
                        aria-pressed={selected}
                        onClick={() => setSelectedStepId(step.id)}
                      >
                        <span className="journey-step__number">{String(step.order).padStart(2, '0')}</span>
                        <span className="journey-step__icon"><Icon size={19} /></span>
                        <span className="journey-step__body">
                          <span className="journey-step__badges">
                            <Badge tone={isSqlStep(step.kind) ? 'violet' : step.kind.includes('EXTERNAL') ? 'coral' : 'neutral'}>{humanizeToken(step.kind)}</Badge>
                            {step.relation && <Badge tone="muted">{humanizeToken(step.relation)}</Badge>}
                            {step.operation && <code>{step.operation}</code>}
                          </span>
                          <strong>{step.label}</strong>
                          <small>{step.detail || '분석 그래프에 연결된 처리 단계입니다.'}</small>
                        </span>
                        <span className="journey-step__meta">
                          <small>깊이 {step.depth ?? index}</small>
                          {step.latencyMs !== undefined && <strong>{step.latencyMs}ms</strong>}
                          <small>{formatConfidence(step.confidence)}</small>
                        </span>
                      </button>
                      {index < selectedFlow.steps.length - 1 && <span className="journey__connector" aria-hidden="true" />}
                    </div>
                  )
                })}
              </div>
            </Card>

            {selectedStep && (
              <Card className="step-detail-card">
                <div className="card-heading">
                  <div><span className="eyebrow">Selected step · {String(selectedStep.order).padStart(2, '0')}</span><h2>{selectedStep.label}</h2></div>
                  <ConfidenceBadge value={selectedStep.confidence} />
                </div>
                <div className="step-detail-grid">
                  <dl>
                    <div><dt>단계 종류</dt><dd>{humanizeToken(selectedStep.kind)}</dd></div>
                    <div><dt>연결 관계</dt><dd>{selectedStep.relation ? humanizeToken(selectedStep.relation) : '진입 단계'}</dd></div>
                    <div><dt>그래프 깊이</dt><dd>{selectedStep.depth ?? selectedStep.order - 1}</dd></div>
                    <div><dt>작업</dt><dd>{selectedStep.operation ?? '별도 작업 분류 없음'}</dd></div>
                    <div><dt>역할 설명</dt><dd>{selectedStep.detail || '분석 그래프에 연결된 처리 단계입니다.'}</dd></div>
                    <div><dt>관측 시간</dt><dd>{selectedStep.latencyMs !== undefined ? `${selectedStep.latencyMs}ms` : '실행 trace 없음'}</dd></div>
                  </dl>
                  <section>
                    <div className="detail-section__title"><strong><FileCode2 size={15} /> 코드 근거</strong><span>{selectedStep.evidence.length}</span></div>
                    <EvidenceList items={selectedStep.evidence} />
                  </section>
                </div>
              </Card>
            )}
          </div>
        )}
      </div>
    </>
  )
}

function FeatureCatalog({
  features,
  selectedFeature,
  onSelect,
}: {
  features: FeatureSearchResult[]
  selectedFeature?: FeatureSearchResult
  onSelect: (feature: FeatureSearchResult) => void
}) {
  return (
    <Card className="feature-catalog">
      <div className="feature-catalog__heading">
        <div>
          <span className="eyebrow">User capabilities</span>
          <h2>검색어와 연결된 사용자 기능</h2>
          <p>같은 이름의 메서드가 반복되어도 실제 요청 목적과 코드 경로를 기준으로 나누어 보여줍니다.</p>
        </div>
        <Badge tone="violet">{features.length}개 기능</Badge>
      </div>
      <div className="feature-catalog__grid">
        {features.map((feature) => {
          const selected = selectedFeature?.featureId === feature.featureId
          return (
            <button
              type="button"
              key={feature.featureId}
              className={`feature-card ${selected ? 'is-selected' : ''}`}
              aria-pressed={selected}
              onClick={() => onSelect(feature)}
            >
              <span className="feature-card__meta">
                <Badge tone={selected ? 'violet' : 'neutral'}>{feature.flowIds.length}개 흐름</Badge>
                <small>{Math.round(feature.score * 100)}% 일치</small>
              </span>
              <strong>{feature.title}</strong>
              <p>{feature.summary}</p>
              <small className="feature-card__reason">{feature.reason}</small>
            </button>
          )
        })}
      </div>
      {selectedFeature && (
        <section className="feature-methods" aria-label={`${selectedFeature.title} 관련 로직 및 메서드`}>
          <div className="feature-methods__heading">
            <span><Braces size={16} /></span>
            <div>
              <strong>연관 로직 및 메서드</strong>
              <small>기능에 속한 요청 흐름에서 실제로 연결된 코드입니다.</small>
            </div>
            <Badge tone="muted">{selectedFeature.methods.length}개</Badge>
          </div>
          <div className="feature-methods__list">
            {selectedFeature.methods.map((method) => (
              <div key={`${method.role}:${method.name}`} className="feature-method">
                <span>
                  <small>{method.role}</small>
                  <code>{method.name}</code>
                </span>
                <span>
                  {method.module && <small>{method.module}</small>}
                  <small>{method.flowIds.length}개 흐름</small>
                </span>
              </div>
            ))}
            {!selectedFeature.methods.length && (
              <span className="feature-methods__empty">현재 그래프에서 연결된 메서드 근거가 없습니다.</span>
            )}
          </div>
        </section>
      )}
    </Card>
  )
}

function FlowFact({ label, values }: { label: string; values: string[] }) {
  return (
    <div>
      <small>{label}</small>
      <span>{values.map((value) => <code key={value}>{value}</code>)}</span>
    </div>
  )
}
