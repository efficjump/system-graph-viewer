import {
  ArrowUpRight,
  CircleDot,
  Filter,
  Layers3,
  LoaderCircle,
  Network,
  Route,
  Search,
  SlidersHorizontal,
  X,
} from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { GraphCanvas } from '../components/GraphCanvas'
import {
  Badge,
  Button,
  Card,
  ConfidenceBadge,
  DerivationBadge,
  EvidenceList,
  IconButton,
  InlineNotice,
  KeyValueList,
  PageHeader,
  Pagination,
  SegmentedControl,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { usePagination } from '../hooks/usePagination'
import { humanizeToken } from '../lib/format'
import { buildFocusedGraph, matchesGraphQuery } from '../lib/graphFocus'
import { systemGraphApi } from '../services/api'
import type {
  Derivation,
  GraphQueryResult,
  SystemEdge,
  SystemGraph,
  WorkspaceSnapshot,
} from '../types/domain'

type DerivationFilter = 'ALL' | 'DECLARED' | 'STATIC' | 'INFERRED' | 'OBSERVED'
type GraphDirection = 'AUTO' | 'BOTH' | 'UPSTREAM' | 'DOWNSTREAM'
type RelationScope = 'FLOW' | 'STRUCTURE' | 'ALL'
const GRAPH_NODE_BUDGET = 72
const FLOW_RELATIONS = new Set(['ROUTES_TO', 'CALLS', 'EXECUTES', 'READS', 'WRITES', 'DEPENDS_ON'])
const STRUCTURE_RELATIONS = new Set(['DECLARES', 'CONTAINS', 'FOREIGN_KEY', 'SQL_JOIN'])

export function SystemGraphPage() {
  return <WorkspaceGate><SystemGraphContent /></WorkspaceGate>
}

function SystemGraphContent() {
  const { snapshot, selectedProjectId, dataSource } = useWorkspace()
  const activeSnapshot = snapshot!
  const [searchParams, setSearchParams] = useSearchParams()
  const [query, setQuery] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')
  const [derivation, setDerivation] = useState<DerivationFilter>('ALL')
  const [selectedLayers, setSelectedLayers] = useState<string[]>([])
  const [minimumConfidence, setMinimumConfidence] = useState(0)
  const [direction, setDirection] = useState<GraphDirection>('AUTO')
  const [relationScope, setRelationScope] = useState<RelationScope>('FLOW')
  const [depth, setDepth] = useState(6)
  const [filterOpen, setFilterOpen] = useState(true)
  const [result, setResult] = useState<GraphQueryResult>(() => snapshotResult(activeSnapshot))
  const [isQuerying, setIsQuerying] = useState(false)
  const [queryError, setQueryError] = useState<string>()
  const previousProjectId = useRef(selectedProjectId)
  const selectedNodeId = searchParams.get('node') ?? undefined

  useEffect(() => {
    if (previousProjectId.current === selectedProjectId) return
    previousProjectId.current = selectedProjectId
    setQuery('')
    setDebouncedQuery('')
    setDerivation('ALL')
    setSelectedLayers([])
    setMinimumConfidence(0)
    setDirection('AUTO')
    setRelationScope('FLOW')
    setDepth(6)
    setSearchParams({}, { replace: true })
  }, [selectedProjectId, setSearchParams])

  useEffect(() => {
    const timeout = window.setTimeout(() => setDebouncedQuery(query.trim()), 250)
    return () => window.clearTimeout(timeout)
  }, [query])

  useEffect(() => {
    setResult(snapshotResult(activeSnapshot))
  }, [activeSnapshot.generatedAt, activeSnapshot])

  useEffect(() => {
    if (!selectedProjectId) return
    if (dataSource === 'demo') {
      setResult(localGraphResult(
        activeSnapshot,
        debouncedQuery,
        selectedLayers,
        derivation,
        minimumConfidence,
        selectedNodeId,
        relationScope,
      ))
      setIsQuerying(false)
      setQueryError(undefined)
      return
    }

    const controller = new AbortController()
    setIsQuerying(true)
    setQueryError(undefined)
    void systemGraphApi.getGraph(selectedProjectId, {
      query: debouncedQuery,
      layers: selectedLayers,
      derivation,
      minimumConfidence,
      depth,
      limit: GRAPH_NODE_BUDGET,
      rootId: selectedNodeId,
      direction,
      relationScope,
    }, controller.signal).then((nextResult) => {
      setResult(nextResult)
    }).catch((cause: unknown) => {
      if (cause instanceof DOMException && cause.name === 'AbortError') return
      setQueryError(cause instanceof Error ? cause.message : '그래프를 조회하지 못했습니다.')
    }).finally(() => {
      if (!controller.signal.aborted) setIsQuerying(false)
    })
    return () => controller.abort()
  }, [
    activeSnapshot,
    dataSource,
    debouncedQuery,
    derivation,
    minimumConfidence,
    depth,
    direction,
    relationScope,
    selectedLayers,
    selectedNodeId,
    selectedProjectId,
  ])

  const graph = result.graph
  const selectedNode = graph.nodes.find((node) => node.id === selectedNodeId)
    ?? result.matches.find((node) => node.id === selectedNodeId)
  const layers = Object.keys(result.layerCounts).sort((left, right) => left.localeCompare(right))
  const searchPagination = usePagination(result.matches, {
    density: 'standard',
    resetKey: `${debouncedQuery}\u0000${derivation}\u0000${minimumConfidence}\u0000${direction}\u0000${relationScope}\u0000${selectedLayers.join('\u0000')}`,
  })
  const connectedEdges = selectedNode
    ? graph.edges.filter((edge) => edge.source === selectedNode.id || edge.target === selectedNode.id)
    : []
  const relationPagination = usePagination(connectedEdges, {
    density: 'standard',
    resetKey: selectedNodeId ?? '',
  })
  const matchedNodeIds = useMemo(() => result.matches.map((node) => node.id), [result.matches])

  const selectNode = useCallback((nodeId: string) => {
    setSearchParams({ node: nodeId }, { replace: true })
  }, [setSearchParams])

  const clearSelection = useCallback(() => {
    setSearchParams({}, { replace: true })
  }, [setSearchParams])

  const toggleLayer = (layer: string) => {
    setSelectedLayers((current) => current.includes(layer)
      ? current.filter((item) => item !== layer)
      : [...current, layer])
    clearSelection()
  }

  return (
    <div className="graph-page">
      <PageHeader
        eyebrow="Interactive topology"
        title="시스템 그래프"
        description="전체 스냅샷을 내려받지 않고 검색한 로직의 상·하류 경로를 서버에서 계산해 근거와 함께 표시합니다."
        actions={
          <Button onClick={() => setFilterOpen((value) => !value)}>
            <SlidersHorizontal size={16} /> {filterOpen ? '필터 접기' : '필터 열기'}
          </Button>
        }
      />

      {graph.bounds.truncated && (
        <InlineNotice tone="warning">
          <strong>목적에 맞춘 부분 그래프입니다.</strong>{' '}
          {graph.bounds.reason} 현재 {graph.bounds.displayedNodes}/{graph.bounds.totalNodes}개 노드,{' '}
          {graph.bounds.displayedEdges}/{graph.bounds.totalEdges}개 관계가 표시됩니다.
        </InlineNotice>
      )}
      {queryError && <InlineNotice tone="danger"><strong>그래프 조회 실패:</strong> {queryError}</InlineNotice>}

      <div className={`graph-workbench ${filterOpen ? '' : 'graph-workbench--filters-closed'} ${selectedNode ? 'has-detail' : ''}`}>
        {filterOpen && (
          <aside className="graph-filter-panel" aria-label="그래프 필터">
            <div className="panel-title"><Filter size={16} /><strong>표시 범위</strong></div>
            <label className="search-field">
              <Search size={15} />
              <input
                value={query}
                onChange={(event) => {
                  setQuery(event.target.value)
                  clearSelection()
                }}
                placeholder="메서드, 클래스, 경로, 테이블 검색"
              />
              {query && (
                <IconButton
                  label="검색어 지우기"
                  onClick={() => {
                    setQuery('')
                    clearSelection()
                  }}
                >
                  <X size={14} />
                </IconButton>
              )}
            </label>

            {debouncedQuery && (
              <section className="graph-search-results" aria-label="직접 일치한 구성 요소">
                <div className="graph-search-results__header">
                  <strong>직접 일치</strong>
                  <span>{result.matches.length < result.totalMatches
                    ? `${result.matches.length}/${result.totalMatches}`
                    : result.totalMatches}</span>
                </div>
                <div className="graph-search-results__list">
                  {searchPagination.items.map((node) => (
                    <button
                      key={node.id}
                      className={node.id === selectedNodeId ? 'is-selected' : ''}
                      aria-pressed={node.id === selectedNodeId}
                      onClick={() => selectNode(node.id)}
                    >
                      <span className={`legend-dot legend-dot--${(node.layer ?? 'other').toLowerCase()}`} />
                      <span>
                        <strong title={node.qualifiedName}>{node.presentation?.displayName ?? node.label}</strong>
                        <small>{node.presentation
                          ? nodeContextLine(node)
                          : node.qualifiedName ?? humanizeToken(node.kind)}</small>
                        {!!node.presentation?.featureCount && (
                          <em>{node.presentation.featureCount}개 요청 기능에서 사용</em>
                        )}
                      </span>
                    </button>
                  ))}
                  {!result.totalMatches && <p>이 검색어와 직접 일치하는 구성 요소가 없습니다.</p>}
                </div>
                <Pagination
                  page={searchPagination.page}
                  pageSize={searchPagination.pageSize}
                  totalItems={result.matches.length}
                  onPageChange={searchPagination.setPage}
                  label="검색 결과"
                />
              </section>
            )}

            <fieldset className="filter-group">
              <legend>레이어</legend>
              <div className="filter-options">
                {layers.map((layer) => {
                  const active = selectedLayers.includes(layer)
                  return (
                    <button key={layer} className={active ? 'is-selected' : ''} aria-pressed={active} onClick={() => toggleLayer(layer)}>
                      <span className={`legend-dot legend-dot--${layer.toLowerCase()}`} />
                      <span>{layer}</span><small>{result.layerCounts[layer] ?? 0}</small>
                    </button>
                  )
                })}
              </div>
            </fieldset>

            <fieldset className="filter-group">
              <legend>관계 근거</legend>
              <SegmentedControl
                label="관계 근거"
                value={derivation}
                onChange={(value) => {
                  setDerivation(value)
                  clearSelection()
                }}
                options={[
                  { value: 'ALL', label: '전체', count: Object.values(result.derivationCounts).reduce((sum, count) => sum + count, 0) },
                  { value: 'DECLARED', label: '선언', count: result.derivationCounts.DECLARED ?? 0 },
                  { value: 'STATIC', label: '정적', count: result.derivationCounts.STATIC ?? 0 },
                  { value: 'INFERRED', label: '추론', count: result.derivationCounts.INFERRED ?? 0 },
                  { value: 'OBSERVED', label: '관찰', count: result.derivationCounts.OBSERVED ?? 0 },
                ]}
              />
            </fieldset>

            <fieldset className="filter-group">
              <legend>관계 범위</legend>
              <SegmentedControl
                label="관계 범위"
                value={relationScope}
                onChange={(value) => {
                  setRelationScope(value)
                  clearSelection()
                }}
                options={[
                  { value: 'FLOW', label: '실행 흐름' },
                  { value: 'STRUCTURE', label: '구조' },
                  { value: 'ALL', label: '전체' },
                ]}
              />
            </fieldset>

            <fieldset className="filter-group">
              <legend>탐색 방향</legend>
              <SegmentedControl
                label="탐색 방향"
                value={direction}
                onChange={(value) => {
                  setDirection(value)
                  clearSelection()
                }}
                options={[
                  { value: 'AUTO', label: '자동' },
                  { value: 'DOWNSTREAM', label: '하류' },
                  { value: 'UPSTREAM', label: '상류' },
                  { value: 'BOTH', label: '양방향' },
                ]}
              />
            </fieldset>

            <fieldset className="filter-group">
              <legend><span>탐색 깊이</span><strong>{depth}</strong></legend>
              <input
                type="range"
                min="1"
                max="12"
                step="1"
                value={depth}
                onChange={(event) => {
                  setDepth(Number(event.target.value))
                  clearSelection()
                }}
                aria-label="탐색 깊이"
              />
              <div className="range-labels"><span>직접 연결</span><span>넓은 경로</span></div>
            </fieldset>

            <fieldset className="filter-group">
              <legend><span>최소 신뢰도</span><strong>{Math.round(minimumConfidence * 100)}%</strong></legend>
              <input
                type="range"
                min="0"
                max="1"
                step="0.05"
                value={minimumConfidence}
                onChange={(event) => {
                  setMinimumConfidence(Number(event.target.value))
                  clearSelection()
                }}
                aria-label="최소 신뢰도"
              />
              <div className="range-labels"><span>모든 추론</span><span>확실한 관계</span></div>
            </fieldset>

            <div className="filter-summary">
              {isQuerying ? <LoaderCircle className="spin" size={16} /> : <Layers3 size={16} />}
              <span>
                <strong>{graph.nodes.length}개 노드</strong>
                <small>{debouncedQuery
                  ? `직접 일치 ${result.totalMatches}개 · 연결 관계 ${graph.edges.length}개`
                  : `${graph.edges.length}개 대표 관계 표시`}</small>
              </span>
            </div>
          </aside>
        )}

        <Card className="graph-stage" aria-busy={isQuerying}>
          <div className="graph-stage__toolbar">
            <div className="graph-stage__stats">
              <span><CircleDot size={14} /> 노드 {graph.nodes.length}/{graph.bounds.totalNodes}</span>
              <span><Route size={14} /> 관계 {graph.edges.length}/{graph.bounds.totalEdges}</span>
            </div>
            <div className="graph-stage__legend">
              <span><i className="line-sample line-sample--solid" /> 선언/정적</span>
              <span><i className="line-sample line-sample--dashed" /> 추론/SQL JOIN</span>
            </div>
          </div>
          {debouncedQuery && result.totalMatches > 0 && (
            <div className="graph-focus-notice">
              <Route size={15} />
              <span>
                직접 일치도가 높은 로직을 우선하고 {direction === 'AUTO'
                  ? '항목 의미에 맞는 방향으로'
                  : direction === 'DOWNSTREAM' ? '하류로'
                    : direction === 'UPSTREAM' ? '상류로' : '양방향으로'} 경로를 확장했습니다.
              </span>
            </div>
          )}
          <GraphCanvas
            nodes={graph.nodes}
            edges={graph.edges}
            selectedNodeId={selectedNodeId}
            highlightedNodeIds={matchedNodeIds}
            onSelectNode={selectNode}
          />
          {!graph.nodes.length && (
            <div className="graph-empty">
              <Search size={25} />
              <strong>조건에 맞는 노드가 없습니다.</strong>
              <span>검색어, 레이어 또는 신뢰도 필터를 조정해 보세요.</span>
            </div>
          )}
        </Card>

        {selectedNode && (
          <aside
            className="graph-detail-panel"
            aria-label={`${selectedNode.presentation?.displayName ?? selectedNode.label} 상세 정보`}
          >
            <div className="detail-panel__header">
              <div className="entity-icon"><Network size={19} /></div>
              <IconButton label="상세 패널 닫기" onClick={clearSelection}><X size={17} /></IconButton>
            </div>
            <Badge tone="navy">{selectedNode.presentation?.role ?? humanizeToken(selectedNode.kind)}</Badge>
            <h2>{selectedNode.presentation?.displayName ?? selectedNode.label}</h2>
            <code className="qualified-name">{selectedNode.qualifiedName ?? selectedNode.id}</code>
            {(selectedNode.presentation?.summary || selectedNode.description) && (
              <p className="graph-node-summary">
                {selectedNode.presentation?.summary ?? selectedNode.description}
              </p>
            )}
            <div className="detail-badges">
              <Badge>{selectedNode.layer ?? 'Other'}</Badge>
              <ConfidenceBadge value={selectedNode.confidence} />
            </div>
            {selectedNode.presentation && (
              <>
                <dl className="graph-context-facts">
                  {selectedNode.presentation.owner && (
                    <div><dt>선언 주체</dt><dd>{selectedNode.presentation.owner}</dd></div>
                  )}
                  {selectedNode.presentation.signature && (
                    <div><dt>시그니처</dt><dd><code>{selectedNode.presentation.signature}</code></dd></div>
                  )}
                  {selectedNode.presentation.module && (
                    <div><dt>모듈</dt><dd>{selectedNode.presentation.module}</dd></div>
                  )}
                  <div>
                    <dt>전체 연결</dt>
                    <dd>상류 {selectedNode.presentation.incomingCount} · 하류 {selectedNode.presentation.outgoingCount}</dd>
                  </div>
                </dl>

                {!!selectedNode.presentation.entrypoints.length && (
                  <div className="graph-context-group">
                    <strong>연결된 진입점</strong>
                    <div className="graph-context-chips">
                      {selectedNode.presentation.entrypoints.map((entrypoint) => (
                        <code key={entrypoint}>{entrypoint}</code>
                      ))}
                    </div>
                  </div>
                )}

                {!!selectedNode.presentation.dataAccesses.length && (
                  <div className="graph-context-group">
                    <strong>도달하는 데이터·외부 대상</strong>
                    <div className="graph-data-targets">
                      {selectedNode.presentation.dataAccesses.map((access) => (
                        <span key={access.nodeId}>
                          <strong>{access.qualifiedName ?? access.label}</strong>
                          <small>{access.operations.map(accessOperationLabel).join(' · ')}</small>
                        </span>
                      ))}
                    </div>
                  </div>
                )}
              </>
            )}

            {!!selectedNode.presentation?.features.length && (
              <section className="detail-section graph-feature-contexts">
                <div className="detail-section__title">
                  <strong>이 구성 요소가 쓰이는 기능</strong>
                  <span>{selectedNode.presentation.featureCount}</span>
                </div>
                <div className="graph-feature-list">
                  {selectedNode.presentation.features.map((feature) => (
                    <Link
                      key={feature.flowId}
                      to={`/flows?flow=${encodeURIComponent(feature.flowId)}`}
                    >
                      <strong>{feature.title}</strong>
                      {feature.entrypoint && <code>{feature.entrypoint}</code>}
                      <small>{feature.summary}</small>
                      <em>요청 흐름에서 자세히 보기 <ArrowUpRight size={12} /></em>
                    </Link>
                  ))}
                </div>
                {selectedNode.presentation.featureCount > selectedNode.presentation.features.length && (
                  <p className="graph-feature-overflow">
                    대표 {selectedNode.presentation.features.length}개를 표시했습니다. 요청 흐름 화면에서 나머지 기능도 검색할 수 있습니다.
                  </p>
                )}
              </section>
            )}

            <section className="detail-section">
              <div className="detail-section__title"><strong>연결된 관계</strong><span>{connectedEdges.length}</span></div>
              <div className="relation-list">
                {relationPagination.items.map((edge) => (
                  <RelationItem key={edge.id} edge={edge} selectedNodeId={selectedNode.id} nodes={graph.nodes} onSelect={selectNode} />
                ))}
              </div>
              <Pagination
                page={relationPagination.page}
                pageSize={relationPagination.pageSize}
                totalItems={relationPagination.totalItems}
                onPageChange={relationPagination.setPage}
                label="연결 관계"
              />
            </section>
            <section className="detail-section">
              <div className="detail-section__title"><strong>발견 근거</strong><span>{selectedNode.evidence?.length ?? 0}</span></div>
              <EvidenceList items={selectedNode.evidence} />
            </section>
            {selectedNode.metadata && Object.keys(selectedNode.metadata).length > 0 && (
              <details className="graph-technical-details">
                <summary>기술 메타데이터</summary>
                <KeyValueList items={Object.entries(selectedNode.metadata).map(([key, value]) => ({
                  label: humanizeToken(key),
                  value: String(value),
                }))} />
              </details>
            )}
          </aside>
        )}
      </div>
    </div>
  )
}

function snapshotResult(snapshot: WorkspaceSnapshot): GraphQueryResult {
  return {
    graph: snapshot.graph,
    matches: [],
    totalMatches: 0,
    layerCounts: countBy(snapshot.graph.nodes.map((node) => node.layer ?? 'Other')),
    derivationCounts: countBy(snapshot.graph.edges.map((edge) => edge.derivation)),
  }
}

function localGraphResult(
  snapshot: WorkspaceSnapshot,
  query: string,
  selectedLayers: string[],
  derivation: DerivationFilter,
  minimumConfidence: number,
  rootId?: string,
  relationScope: RelationScope = 'FLOW',
): GraphQueryResult {
  const nodes = snapshot.graph.nodes.filter((node) => (
    !selectedLayers.length || selectedLayers.includes(node.layer ?? 'Other')
  ))
  const nodeIds = new Set(nodes.map((node) => node.id))
  const edges = snapshot.graph.edges.filter((edge) => (
    nodeIds.has(edge.source)
    && nodeIds.has(edge.target)
    && (derivation === 'ALL' || edge.derivation === derivation)
    && edge.confidence >= minimumConfidence
    && matchesRelationScope(edge.kind, relationScope)
  ))
  const matches = query ? nodes.filter((node) => matchesGraphQuery(node, query)) : []
  const focusIds = rootId ? [rootId] : matches.map((node) => node.id)
  const focused = focusIds.length
    ? buildFocusedGraph({
      nodes,
      edges,
      matchedNodeIds: focusIds,
      maxDepth: snapshot.graph.bounds.maxDepth,
      maxNodes: GRAPH_NODE_BUDGET,
    })
    : { nodes, edges, truncated: snapshot.graph.bounds.truncated }
  const graph: SystemGraph = {
    nodes: focused.nodes,
    edges: focused.edges,
    bounds: {
      ...snapshot.graph.bounds,
      displayedNodes: focused.nodes.length,
      totalNodes: nodes.length,
      displayedEdges: focused.edges.length,
      totalEdges: edges.length,
      truncated: focused.truncated || focused.nodes.length < nodes.length || focused.edges.length < edges.length,
    },
  }
  return {
    graph,
    matches,
    totalMatches: matches.length,
    layerCounts: countBy(snapshot.graph.nodes.map((node) => node.layer ?? 'Other')),
    derivationCounts: countBy(snapshot.graph.edges.map((edge) => edge.derivation)),
  }
}

function matchesRelationScope(kind: string, scope: RelationScope): boolean {
  if (scope === 'ALL') return true
  const normalized = kind.toUpperCase().replaceAll('-', '_')
  return scope === 'FLOW' ? FLOW_RELATIONS.has(normalized) : STRUCTURE_RELATIONS.has(normalized)
}

function countBy(values: string[]): Record<string, number> {
  return values.reduce<Record<string, number>>((counts, value) => {
    counts[value] = (counts[value] ?? 0) + 1
    return counts
  }, {})
}

function RelationItem({
  edge,
  selectedNodeId,
  nodes,
  onSelect,
}: {
  edge: SystemEdge
  selectedNodeId: string
  nodes: SystemGraph['nodes']
  onSelect: (id: string) => void
}) {
  const outgoing = edge.source === selectedNodeId
  const otherId = outgoing ? edge.target : edge.source
  const other = nodes.find((node) => node.id === otherId)
  const otherTitle = other?.presentation?.displayName ?? other?.label ?? otherId
  const otherContext = other?.presentation?.role
  return (
    <button onClick={() => onSelect(otherId)}>
      <span className="relation-list__direction">{outgoing ? 'OUT' : 'IN'}</span>
      <span>
        <strong>{otherTitle}</strong>
        <small>{[humanizeToken(edge.kind), otherContext].filter(Boolean).join(' · ')}</small>
      </span>
      <span><DerivationBadge value={edge.derivation as Derivation} /><ConfidenceBadge value={edge.confidence} compact /></span>
    </button>
  )
}

function nodeContextLine(node: SystemGraph['nodes'][number]): string {
  const presentation = node.presentation
  if (!presentation) return node.qualifiedName ?? humanizeToken(node.kind)
  const module = presentation.module?.replaceAll('\\', '/').split('/').filter(Boolean).at(-1)
  return [presentation.role, module, presentation.signature]
    .filter(Boolean)
    .join(' · ')
}

function accessOperationLabel(operation: string): string {
  switch (operation) {
    case 'READ': return '조회'
    case 'WRITE': return '변경'
    case 'CALL': return '호출'
    default: return '접근'
  }
}
