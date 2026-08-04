import {
  Braces,
  Database,
  Eye,
  GitFork,
  KeyRound,
  Link2,
  Search,
  ShieldAlert,
  Sparkles,
  Table2,
  X,
} from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { Link } from 'react-router-dom'
import { GraphCanvas } from '../components/GraphCanvas'
import {
  Badge,
  Card,
  ConfidenceBadge,
  DerivationBadge,
  EvidenceList,
  IconButton,
  InlineNotice,
  PageHeader,
  Pagination,
  SegmentedControl,
  SeverityBadge,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { formatNumber, fullNumberFormatter } from '../lib/format'
import { projectErd } from '../lib/erdProjection'
import { pageSizeForDensity, usePagination } from '../hooks/usePagination'
import type { SystemEdge, SystemNode, TableInfo } from '../types/domain'

type CatalogView = 'catalog' | 'erd'
const ERD_TABLE_BUDGET = pageSizeForDensity('graph')

export function DataCatalogPage() {
  return <WorkspaceGate><DataCatalogContent /></WorkspaceGate>
}

function DataCatalogContent() {
  const { snapshot: workspaceSnapshot, selectedProjectId } = useWorkspace()
  const snapshot = workspaceSnapshot!
  const [searchParams, setSearchParams] = useSearchParams()
  const [view, setView] = useState<CatalogView>('catalog')
  const [query, setQuery] = useState('')
  const [risk, setRisk] = useState<string>('all')
  const previousProjectId = useRef(selectedProjectId)
  const requestedTableId = searchParams.get('table') ?? undefined
  const normalizedQuery = query.trim()

  useEffect(() => {
    if (previousProjectId.current === selectedProjectId) return
    previousProjectId.current = selectedProjectId
    setView('catalog')
    setQuery('')
    setRisk('all')
    setSearchParams({}, { replace: true })
  }, [selectedProjectId, setSearchParams])

  const filteredTables = useMemo(() => snapshot.tables
    .filter((table) => (
      matchesTableQuery(table, normalizedQuery)
        && (risk === 'all' || table.changeRisk === risk)
    ))
    .sort((left, right) => (
      tableMatchScore(right, normalizedQuery) - tableMatchScore(left, normalizedQuery)
        || left.name.localeCompare(right.name)
    )), [normalizedQuery, risk, snapshot.tables])

  const graph = useMemo(() => {
    const riskEligibleTables = snapshot.tables
      .filter((table) => risk === 'all' || table.changeRisk === risk)
    const directlyMatchedIds = new Set(filteredTables.map((table) => table.id))
    const projection = normalizedQuery && !directlyMatchedIds.size
      ? {
          tables: [],
          relations: [],
          truncated: false,
          totalTables: riskEligibleTables.length,
          totalRelations: 0,
        }
      : projectErd({
          tables: riskEligibleTables,
          relations: snapshot.tableRelations,
          prioritizedTableIds: normalizedQuery
            ? [...directlyMatchedIds]
            : requestedTableId ? [requestedTableId] : [],
          maxTables: ERD_TABLE_BUDGET,
        })
    const erdTables = projection.tables
    const visibleIds = new Set(erdTables.map((table) => table.id))
    const columnPreviewLimit = Math.max(
      3,
      Math.min(
        pageSizeForDensity('compact'),
        Math.ceil(pageSizeForDensity('graph') / Math.max(erdTables.length, 1)),
      ),
    )
    const nodes: SystemNode[] = erdTables.map((table) => ({
      id: table.id,
      kind: 'DATABASE_TABLE',
      label: table.name,
      qualifiedName: `${table.schema}.${table.name}`,
      layer: 'Database',
      risk: table.changeRisk,
      confidence: 1,
      evidence: table.evidence,
      metadata: {
        columns: table.columns.length,
        rowEstimate: table.rowEstimate ?? 0,
        graphLabel: erdTableLabel(table, columnPreviewLimit),
      },
    }))
    const edges: SystemEdge[] = projection.relations
      .filter((relation) => visibleIds.has(relation.sourceTable) && visibleIds.has(relation.targetTable))
      .map((relation) => ({
        id: relation.id,
        source: relation.sourceTable,
        target: relation.targetTable,
        kind: relation.kind,
        label: relationLabel(relation.sourceColumns, relation.targetColumns, relation.kind),
        derivation: relation.derivation,
        confidence: relation.confidence,
        evidence: relation.evidence,
      }))
    return {
      nodes,
      edges,
      highlightedNodeIds: normalizedQuery ? [...directlyMatchedIds] : [],
      truncated: projection.truncated,
      totalTables: projection.totalTables,
      totalRelations: projection.totalRelations,
    }
  }, [filteredTables, normalizedQuery, requestedTableId, risk, snapshot.tableRelations, snapshot.tables])

  const selectableTableIds = new Set(
    view === 'erd' ? graph.nodes.map((node) => node.id) : filteredTables.map((table) => table.id),
  )
  const selectedTableId = requestedTableId && selectableTableIds.has(requestedTableId)
    ? requestedTableId
    : normalizedQuery && filteredTables.length
      ? filteredTables[0].id
      : selectableTableIds.values().next().value
  const selectedTable = snapshot.tables.find((table) => table.id === selectedTableId)
  const tablePagination = usePagination(filteredTables, {
    density: 'compact',
    resetKey: `${query}\u0000${risk}`,
    initialIndex: filteredTables.findIndex((table) => table.id === selectedTableId),
  })
  const relationships = selectedTable
    ? snapshot.tableRelations.filter((relation) => relation.sourceTable === selectedTable.id || relation.targetTable === selectedTable.id)
    : []
  const allColumnsMissing = snapshot.tables.length > 0
    && snapshot.tables.every((table) => table.columns.length === 0)

  const selectTable = useCallback((tableId: string) => {
    setSearchParams({ table: tableId }, { replace: true })
  }, [setSearchParams])

  return (
    <>
      <PageHeader
        eyebrow="Database intelligence"
        title="ERD · 테이블 카탈로그"
        description="물리 FK와 SQL에서 발견한 논리적 JOIN을 구분하고, 컬럼부터 사용 경로까지 확인합니다."
        actions={
          <SegmentedControl
            label="데이터 화면 선택"
            value={view}
            onChange={setView}
            options={[
              { value: 'catalog', label: '테이블 목록', count: snapshot.tables.length },
              { value: 'erd', label: '관계 지도', count: snapshot.tableRelations.length },
            ]}
          />
        }
      />

      <section className="catalog-stats" aria-label="데이터 카탈로그 요약">
        <Card><span className="stat-icon stat-icon--violet"><Database size={18} /></span><div><small>테이블</small><strong>{snapshot.tables.length}</strong></div></Card>
        <Card><span className="stat-icon stat-icon--navy"><KeyRound size={18} /></span><div><small>물리 FK</small><strong>{snapshot.tableRelations.filter((item) => item.kind === 'FOREIGN_KEY').length}</strong></div></Card>
        <Card><span className="stat-icon stat-icon--coral"><GitFork size={18} /></span><div><small>SQL JOIN 관계</small><strong>{snapshot.tableRelations.filter((item) => item.kind === 'SQL_JOIN').length}</strong></div></Card>
        <Card><span className="stat-icon stat-icon--teal"><Eye size={18} /></span><div><small>민감 컬럼</small><strong>{snapshot.tables.flatMap((table) => table.columns).filter((column) => column.sensitive).length}</strong></div></Card>
      </section>

      <div className="catalog-toolbar">
        <label className="search-field search-field--wide">
          <Search size={16} />
          <input
            value={query}
            onChange={(event) => {
              setQuery(event.target.value)
              setSearchParams({}, { replace: true })
            }}
            placeholder="테이블, 컬럼, 타입, 설명 또는 태그 검색"
          />
          {query && (
            <IconButton
              label="검색어 지우기"
              onClick={() => {
                setQuery('')
                setSearchParams({}, { replace: true })
              }}
            >
              <X size={14} />
            </IconButton>
          )}
        </label>
        <div className="chip-group" role="group" aria-label="변경 위험도">
          {[
            { value: 'all', label: '전체' },
            { value: 'high', label: '높은 위험' },
            { value: 'medium', label: '보통' },
            { value: 'low', label: '낮음' },
          ].map((option) => (
            <button key={option.value} className={risk === option.value ? 'is-selected' : ''} aria-pressed={risk === option.value} onClick={() => setRisk(option.value)}>
              {option.label}
            </button>
          ))}
        </div>
      </div>

      {allColumnsMissing && (
        <InlineNotice tone="warning">
          <strong>컬럼 정의를 발견하지 못했습니다.</strong>{' '}
          분석 대상에 CREATE TABLE DDL이 없으면 데이터베이스 연결을 추가해야 컬럼과 물리 FK를 표시할 수 있습니다.
        </InlineNotice>
      )}

      {view === 'catalog' ? (
        <div className={`catalog-layout ${selectedTable ? 'has-detail' : ''}`}>
          <Card className="table-list-card">
            <div className="data-table-wrap">
              <table className="data-table">
                <thead>
                  <tr><th>테이블</th><th>컬럼</th><th>추정 행</th><th>사용 경로</th><th>변경 위험</th></tr>
                </thead>
                <tbody>
                  {tablePagination.items.map((table) => (
                    <tr
                      key={table.id}
                      className={table.id === selectedTableId ? 'is-selected' : ''}
                      aria-selected={table.id === selectedTableId}
                      tabIndex={0}
                      onClick={() => selectTable(table.id)}
                      onKeyDown={(event) => {
                        if (event.key === 'Enter' || event.key === ' ') {
                          event.preventDefault()
                          selectTable(table.id)
                        }
                      }}
                    >
                      <td><span className="table-name"><Table2 size={17} /><span><strong>{table.name}</strong><small>{table.schema} · {table.comment}</small></span></span></td>
                      <td>{table.columns.length}</td>
                      <td>{table.rowEstimate == null ? '—' : formatNumber(table.rowEstimate)}</td>
                      <td><span className="usage-pair"><Badge tone="navy">R {table.readBy}</Badge><Badge tone="coral">W {table.writtenBy}</Badge></span></td>
                      <td><SeverityBadge severity={table.changeRisk} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {!filteredTables.length && <div className="table-empty">검색 조건에 맞는 테이블이 없습니다.</div>}
            </div>
            <Pagination
              page={tablePagination.page}
              pageSize={tablePagination.pageSize}
              totalItems={tablePagination.totalItems}
              onPageChange={(page) => {
                tablePagination.setPage(page)
                const nextTable = filteredTables[(page - 1) * tablePagination.pageSize]
                if (nextTable) selectTable(nextTable.id)
              }}
              label="테이블"
            />
          </Card>

          {selectedTable && (
            <Card className="table-detail">
              <div className="detail-panel__header">
                <div className="entity-icon entity-icon--database"><Database size={19} /></div>
                <IconButton label="테이블 상세 닫기" onClick={() => setSearchParams({}, { replace: true })}><X size={17} /></IconButton>
              </div>
              <span className="eyebrow">{selectedTable.schema}</span>
              <h2>{selectedTable.name}</h2>
              <p>{selectedTable.comment}</p>
              <div className="table-detail__facts">
                <span><strong>{selectedTable.rowEstimate == null ? '—' : fullNumberFormatter.format(selectedTable.rowEstimate)}</strong><small>추정 행</small></span>
                <span><strong>{selectedTable.readBy}</strong><small>읽기 경로</small></span>
                <span><strong>{selectedTable.writtenBy}</strong><small>쓰기 경로</small></span>
              </div>
              <Link
                className="button button--secondary table-detail__query-link"
                to={`/queries?table=${encodeURIComponent(selectedTable.id)}`}
              >
                <Sparkles size={15} />
                이 테이블로 쿼리 만들기
              </Link>
              <div className="detail-section">
                <div className="detail-section__title"><strong>컬럼</strong><span>{selectedTable.columns.length}</span></div>
                <div className="column-list">
                  {selectedTable.columns.map((column) => (
                    <article key={column.name}>
                      <div>
                        {column.primaryKey ? <KeyRound size={14} /> : column.foreignKey ? <Link2 size={14} /> : <Braces size={14} />}
                        <span><strong>{column.name}</strong><small>{column.comment ?? (column.nullable ? 'NULL 허용' : '필수')}</small></span>
                      </div>
                      <div>
                        {column.sensitive && <Badge tone="danger">민감</Badge>}
                        <code>{column.dataType}</code>
                      </div>
                    </article>
                  ))}
                </div>
              </div>
              <div className="detail-section">
                <div className="detail-section__title"><strong>관계</strong><span>{relationships.length}</span></div>
                <div className="table-relations">
                  {relationships.map((relation) => {
                    const outgoing = relation.sourceTable === selectedTable.id
                    const otherId = outgoing ? relation.targetTable : relation.sourceTable
                    const other = snapshot.tables.find((table) => table.id === otherId)
                    return (
                      <button key={relation.id} onClick={() => selectTable(otherId)}>
                        <div><Badge tone={relation.kind === 'FOREIGN_KEY' ? 'navy' : 'coral'}>{relation.kind === 'FOREIGN_KEY' ? 'FK' : 'SQL JOIN'}</Badge><ConfidenceBadge value={relation.confidence} compact /></div>
                        <strong>{outgoing ? '→' : '←'} {other?.name ?? otherId}</strong>
                        <small>{relation.sourceColumns.join(', ')} ↔ {relation.targetColumns.join(', ')}</small>
                        <DerivationBadge value={relation.derivation} />
                      </button>
                    )
                  })}
                </div>
              </div>
              <div className="detail-section">
                <div className="detail-section__title"><strong>스키마 근거</strong></div>
                <EvidenceList items={selectedTable.evidence} />
              </div>
            </Card>
          )}
        </div>
      ) : (
        <Card className="erd-card">
          <div className="erd-card__header">
            <div>
              <h2>테이블 관계 지도</h2>
              <p>
                {normalizedQuery
                  ? `직접 일치 ${filteredTables.length}개와 직접 연결된 이웃을 포함해 ${graph.nodes.length}개 테이블을 표시합니다.`
                  : graph.truncated
                    ? `관계 중심성이 높은 대표 테이블 ${graph.nodes.length}/${graph.totalTables}개를 표시합니다. 테이블이나 컬럼을 검색하면 해당 관계망으로 전환됩니다.`
                    : '보라색 실선은 데이터베이스 FK, 산호색 점선은 SQL JOIN으로 발견한 관계입니다.'}
              </p>
            </div>
            <div className="erd-legend">
              <span><i className="line-sample line-sample--fk" /> 물리 FK</span>
              <span><i className="line-sample line-sample--join" /> SQL JOIN</span>
            </div>
          </div>
          <GraphCanvas
            nodes={graph.nodes}
            edges={graph.edges}
            selectedNodeId={selectedTableId}
            highlightedNodeIds={graph.highlightedNodeIds}
            onSelectNode={selectTable}
            variant="erd"
          />
          {!graph.nodes.length && (
            <div className="erd-empty">
              <Search size={24} />
              <strong>조건에 맞는 테이블이 없습니다.</strong>
              <span>테이블이나 컬럼 검색어와 위험도 필터를 조정해 보세요.</span>
            </div>
          )}
          <div className="erd-selection">
            {selectedTable ? (
              <>
                <span className="entity-icon entity-icon--database"><Database size={16} /></span>
                <span><strong>{selectedTable.schema}.{selectedTable.name}</strong><small>{relationships.length}개 관계 · {selectedTable.columns.length}개 컬럼</small></span>
                <SeverityBadge severity={selectedTable.changeRisk} />
              </>
            ) : <span>테이블을 선택하면 요약을 표시합니다.</span>}
          </div>
        </Card>
      )}

      <div className="catalog-footnote">
        <ShieldAlert size={16} />
        <p><strong>관계 해석 안내</strong> 데이터베이스 메타데이터로 확인한 FK는 선언 관계로, Mapper SQL의 JOIN 조건은 정적 또는 추론 관계로 표시합니다. 추론 관계는 근거와 신뢰도를 함께 확인하세요.</p>
      </div>
    </>
  )
}

function matchesTableQuery(table: TableInfo, query: string): boolean {
  const terms = normalizeSearch(query).split(/\s+/).filter(Boolean)
  if (!terms.length) return true
  const searchable = normalizeSearch([
    table.schema,
    table.name,
    table.comment ?? '',
    ...table.tags,
    ...table.columns.flatMap((column) => [
      column.name,
      column.dataType,
      column.comment ?? '',
    ]),
  ].join(' '))
  return terms.every((term) => searchable.includes(term))
}

function tableMatchScore(table: TableInfo, query: string): number {
  const normalized = normalizeSearch(query).trim()
  if (!normalized) return 0
  const name = normalizeSearch(table.name)
  const qualifiedName = normalizeSearch([table.schema, table.name].filter(Boolean).join('.'))
  let score = 0
  if (name === normalized) score += 2_000
  if (qualifiedName === normalized) score += 1_900
  if (name.startsWith(normalized)) score += 900
  if (name.includes(normalized)) score += 500
  if (table.columns.some((column) => normalizeSearch(column.name) === normalized)) score += 350
  return score
}

function erdTableLabel(table: TableInfo, columnLimit: number): string {
  const columns = table.columns.slice(0, columnLimit).map((column) => {
    const markers = [
      column.primaryKey ? 'PK' : '',
      column.foreignKey ? 'FK' : '',
    ].filter(Boolean)
    const prefix = markers.length ? `${markers.join('/')} ` : '• '
    return `${prefix}${column.name} · ${column.dataType}`
  })
  const remaining = table.columns.length - columns.length
  const columnLines = columns.length ? columns : ['컬럼 정보를 발견하지 못함']
  if (remaining > 0) columnLines.push(`… ${remaining}개 컬럼 더 있음`)
  return [`${table.schema}.${table.name}`, '────────', ...columnLines].join('\n')
}

function relationLabel(sourceColumns: string[], targetColumns: string[], kind: string): string {
  if (sourceColumns.length || targetColumns.length) {
    return `${sourceColumns.join(', ') || '?'} → ${targetColumns.join(', ') || '?'}`
  }
  return kind === 'FOREIGN_KEY' ? 'FK' : 'SQL JOIN'
}

function normalizeSearch(value: string): string {
  return value.normalize('NFKC').toLocaleLowerCase()
}
