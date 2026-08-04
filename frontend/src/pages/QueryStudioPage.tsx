import {
  Braces,
  Check,
  Copy,
  Database,
  KeyRound,
  LoaderCircle,
  Search,
  ShieldCheck,
  Sparkles,
  Table2,
  TriangleAlert,
  X,
} from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import {
  Badge,
  Button,
  Card,
  EmptyState,
  IconButton,
  InlineNotice,
  PageHeader,
  SegmentedControl,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import { systemGraphApi } from '../services/api'
import type {
  AssistantStatus,
  GeneratedQuery,
  QueryGenerationMode,
  TableInfo,
} from '../types/domain'

export function QueryStudioPage() {
  return <WorkspaceGate><QueryStudioContent /></WorkspaceGate>
}

function QueryStudioContent() {
  const { snapshot: workspaceSnapshot, selectedProjectId, dataSource } = useWorkspace()
  const snapshot = workspaceSnapshot!
  const [searchParams] = useSearchParams()
  const requestedTableId = searchParams.get('table')
  const initialTableId = requestedTableId
    && snapshot.tables.some((table) => table.id === requestedTableId)
    ? requestedTableId
    : undefined
  const [request, setRequest] = useState('')
  const [mode, setMode] = useState<QueryGenerationMode>('READ_ONLY')
  const [selectedTableIds, setSelectedTableIds] = useState<string[]>(
    initialTableId ? [initialTableId] : [],
  )
  const [tableQuery, setTableQuery] = useState('')
  const [assistantStatus, setAssistantStatus] = useState<AssistantStatus>()
  const [result, setResult] = useState<GeneratedQuery>()
  const [error, setError] = useState<string>()
  const [isGenerating, setIsGenerating] = useState(false)
  const [copied, setCopied] = useState(false)
  const previousProjectId = useRef(selectedProjectId)
  const activeRequest = useRef<AbortController>()

  useEffect(() => {
    return () => activeRequest.current?.abort()
  }, [])

  useEffect(() => {
    if (previousProjectId.current === selectedProjectId) return
    previousProjectId.current = selectedProjectId
    activeRequest.current?.abort()
    setRequest('')
    setMode('READ_ONLY')
    setSelectedTableIds([])
    setTableQuery('')
    setResult(undefined)
    setError(undefined)
    setCopied(false)
  }, [selectedProjectId])

  useEffect(() => {
    if (dataSource !== 'api') {
      setAssistantStatus(undefined)
      return
    }
    const controller = new AbortController()
    void systemGraphApi.getAssistantStatus(controller.signal)
      .then(setAssistantStatus)
      .catch(() => setAssistantStatus(undefined))
    return () => controller.abort()
  }, [dataSource, selectedProjectId])

  const selectedTableIdSet = useMemo(
    () => new Set(selectedTableIds),
    [selectedTableIds],
  )
  const selectedTables = useMemo(() => selectedTableIds
    .map((id) => snapshot.tables.find((table) => table.id === id))
    .filter((table): table is TableInfo => table !== undefined), [selectedTableIds, snapshot.tables])
  const filteredTables = useMemo(() => {
    const normalized = tableQuery.trim().toLocaleLowerCase()
    if (!normalized) return snapshot.tables
    return snapshot.tables.filter((table) => [
      table.schema,
      table.name,
      table.comment ?? '',
      ...table.columns.map((column) => column.name),
    ].join(' ').toLocaleLowerCase().includes(normalized))
  }, [snapshot.tables, tableQuery])

  const toggleTable = (tableId: string) => {
    setSelectedTableIds((current) => current.includes(tableId)
      ? current.filter((id) => id !== tableId)
      : [...current, tableId])
    setResult(undefined)
    setError(undefined)
  }

  const generate = async () => {
    const normalized = request.trim()
    if (!normalized || !selectedProjectId || dataSource !== 'api' || isGenerating) return
    activeRequest.current?.abort()
    const controller = new AbortController()
    activeRequest.current = controller
    setIsGenerating(true)
    setError(undefined)
    setCopied(false)
    try {
      const nextResult = await systemGraphApi.generateQuery(selectedProjectId, {
        request: normalized,
        tableIds: selectedTableIds,
        mode,
        language: 'ko',
      }, controller.signal)
      setResult(nextResult)
    } catch (cause) {
      if (cause instanceof DOMException && cause.name === 'AbortError') return
      setError(cause instanceof Error ? cause.message : '쿼리를 생성하지 못했습니다.')
    } finally {
      if (activeRequest.current === controller) {
        activeRequest.current = undefined
        setIsGenerating(false)
      }
    }
  }

  const copySql = async () => {
    if (!result?.sql) return
    try {
      await navigator.clipboard.writeText(result.sql)
      setCopied(true)
      window.setTimeout(() => setCopied(false), 1_800)
    } catch {
      setError('클립보드에 복사하지 못했습니다. SQL을 직접 선택해 주세요.')
    }
  }

  const connected = assistantStatus?.configured && assistantStatus.available

  return (
    <>
      <PageHeader
        eyebrow="Schema-grounded SQL"
        title="SQL 쿼리 스튜디오"
        description="자연어 요청을 최신 분석 스키마에 맞는 SQL로 바꿉니다. 생성 결과는 실행하지 않으며, 테이블과 컬럼 참조를 스냅샷에서 다시 확인합니다."
        actions={
          <div className={`query-model-status ${connected ? 'is-connected' : ''}`}>
            <span aria-hidden="true" />
            <div>
              <strong>{connected ? assistantStatus.model : '로컬 AI 확인 중'}</strong>
              <small>{connected ? '스키마 기반 생성 사용 가능' : assistantStatus?.message ?? '연결 상태를 확인하고 있습니다.'}</small>
            </div>
          </div>
        }
      />

      {dataSource !== 'api' && (
        <InlineNotice tone="warning">
          쿼리 생성은 실제 분석 스냅샷과 로컬 AI가 연결된 LIVE 환경에서 사용할 수 있습니다.
        </InlineNotice>
      )}

      <div className="query-studio-layout">
        <Card className="query-builder-card">
          <div className="query-card-heading">
            <span className="query-card-icon"><Sparkles size={18} /></span>
            <div>
              <span className="eyebrow">Query request</span>
              <h2>원하는 결과 설명</h2>
            </div>
          </div>

          <label className="query-request-field">
            <span>자연어 요청</span>
            <textarea
              value={request}
              maxLength={2_000}
              onChange={(event) => {
                setRequest(event.target.value)
                setResult(undefined)
                setError(undefined)
              }}
              onKeyDown={(event) => {
                if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
                  event.preventDefault()
                  void generate()
                }
              }}
              placeholder="필요한 데이터와 조건, 집계, 정렬 기준을 자연어로 입력하세요."
            />
            <small>{request.length.toLocaleString()} / 2,000 · ⌘ Enter로 생성</small>
          </label>

          <div className="query-mode-field">
            <div>
              <strong>생성 범위</strong>
              <small>기본값은 데이터를 바꾸지 않는 조회 전용입니다.</small>
            </div>
            <SegmentedControl
              label="SQL 생성 범위"
              value={mode}
              onChange={(value) => {
                setMode(value)
                setResult(undefined)
                setError(undefined)
              }}
              options={[
                { value: 'READ_ONLY', label: '조회 전용' },
                { value: 'ALLOW_MUTATION', label: '변경 허용' },
              ]}
            />
          </div>

          <div className="query-context-section">
            <div className="query-section-heading">
              <div>
                <strong>스키마 컨텍스트</strong>
                <small>선택하지 않으면 요청과 관계를 기준으로 자동 구성합니다.</small>
              </div>
              <Badge tone={selectedTableIds.length ? 'violet' : 'muted'}>
                {selectedTableIds.length ? `${selectedTableIds.length}개 선택` : '자동'}
              </Badge>
            </div>

            {selectedTables.length > 0 && (
              <div className="query-selected-tables" aria-label="선택한 테이블">
                {selectedTables.map((table) => (
                  <span key={table.id}>
                    <Table2 size={13} />
                    {table.schema}.{table.name}
                    <button onClick={() => toggleTable(table.id)} aria-label={`${table.name} 선택 해제`}>
                      <X size={12} />
                    </button>
                  </span>
                ))}
              </div>
            )}

            <label className="query-table-search">
              <Search size={15} />
              <input
                value={tableQuery}
                onChange={(event) => setTableQuery(event.target.value)}
                placeholder="테이블 또는 컬럼 찾기"
              />
              {tableQuery && (
                <IconButton label="테이블 검색어 지우기" onClick={() => setTableQuery('')}>
                  <X size={13} />
                </IconButton>
              )}
            </label>
            <div className="query-table-options">
              {filteredTables.map((table) => {
                const selected = selectedTableIdSet.has(table.id)
                return (
                  <button
                    key={table.id}
                    className={selected ? 'is-selected' : ''}
                    aria-pressed={selected}
                    onClick={() => toggleTable(table.id)}
                  >
                    <span className="query-table-option__check">
                      {selected ? <Check size={13} /> : <Database size={13} />}
                    </span>
                    <span>
                      <strong>{table.name}</strong>
                      <small>{table.schema} · {table.columns.length}개 컬럼</small>
                    </span>
                    <span className="query-table-option__keys">
                      <KeyRound size={12} />
                      {table.columns.filter((column) => column.primaryKey || column.foreignKey).length}
                    </span>
                  </button>
                )
              })}
              {!filteredTables.length && <p className="query-table-empty">조건에 맞는 테이블이 없습니다.</p>}
            </div>
          </div>

          {mode === 'ALLOW_MUTATION' && (
            <InlineNotice tone="warning">
              변경 모드는 INSERT·UPDATE·DELETE 생성을 허용합니다. 생성된 SQL은 자동 실행되지 않습니다.
            </InlineNotice>
          )}
          <Button
            variant="primary"
            className="query-generate-button"
            disabled={!request.trim() || isGenerating || dataSource !== 'api'}
            onClick={() => void generate()}
          >
            {isGenerating ? <LoaderCircle className="spin" size={16} /> : <Sparkles size={16} />}
            {isGenerating ? '스키마와 요청을 해석하는 중' : 'SQL 생성'}
          </Button>
        </Card>

        <Card className="query-result-card" aria-live="polite">
          <div className="query-result-header">
            <div>
              <span className="eyebrow">Generated result</span>
              <h2>검증된 SQL</h2>
            </div>
            {result?.generated && (
              <div className="query-result-actions">
                <Badge tone={result.readOnly ? 'success' : 'warning'}>
                  {result.readOnly ? 'READ ONLY' : 'DATA CHANGE'}
                </Badge>
                <Button onClick={() => void copySql()}>
                  {copied ? <Check size={14} /> : <Copy size={14} />}
                  {copied ? '복사됨' : 'SQL 복사'}
                </Button>
              </div>
            )}
          </div>

          {error && <InlineNotice tone="danger" onClose={() => setError(undefined)}>{error}</InlineNotice>}

          {isGenerating ? (
            <div className="query-generating-state" role="status">
              <LoaderCircle className="spin" size={28} />
              <strong>분석 스키마에 맞는 SQL을 구성하고 있습니다.</strong>
              <p>로컬 모델의 결과를 받은 뒤 테이블, 컬럼, 문장 범위를 다시 검증합니다.</p>
            </div>
          ) : result?.generated && result.sql ? (
            <div className="query-result-content">
              <div className="query-result-meta">
                <Badge tone="navy">{result.statementType}</Badge>
                <Badge tone="teal">{result.dialect || 'SQL'}</Badge>
                {result.model && <span>{result.model}</span>}
              </div>
              <div className="query-code-block">
                <div><Braces size={14} /><span>{result.dialect || 'SQL'}</span></div>
                <pre><code>{result.sql}</code></pre>
              </div>

              <section className="query-result-section">
                <h3>쿼리 설명</h3>
                <p>{result.summary}</p>
              </section>

              <section className="query-result-section">
                <div className="query-result-section__heading">
                  <h3>검증한 스키마 참조</h3>
                  <Badge tone="muted">{result.tables.length}개 테이블</Badge>
                </div>
                <div className="query-reference-list">
                  {result.tables.map((table) => (
                    <article key={`${table.tableId}-${table.alias}`}>
                      <span><Database size={15} /></span>
                      <div>
                        <strong>{[table.schema, table.name].filter(Boolean).join('.')}</strong>
                        <small>
                          {table.alias ? `별칭 ${table.alias}` : '별칭 없음'}
                          {table.columns.length ? ` · ${table.columns.join(', ')}` : ' · 컬럼 참조 없음'}
                        </small>
                      </div>
                    </article>
                  ))}
                </div>
              </section>

              {result.parameters.length > 0 && (
                <section className="query-result-section">
                  <div className="query-result-section__heading">
                    <h3>입력 파라미터</h3>
                    <Badge tone="violet">{result.parameters.length}</Badge>
                  </div>
                  <div className="query-parameter-list">
                    {result.parameters.map((parameter) => (
                      <article key={parameter.name}>
                        <code>{parameter.name}</code>
                        <span>{parameter.dataType || '타입 미지정'}</span>
                        <p>{parameter.description || '요청 시 값을 전달해야 합니다.'}</p>
                      </article>
                    ))}
                  </div>
                </section>
              )}

              {result.assumptions.length > 0 && (
                <section className="query-result-section">
                  <h3>생성 가정</h3>
                  <ul className="query-assumption-list">
                    {result.assumptions.map((assumption) => <li key={assumption}>{assumption}</li>)}
                  </ul>
                </section>
              )}

              <section className="query-safety-panel">
                <div><ShieldCheck size={17} /><strong>실행 전 확인</strong></div>
                {result.warnings.map((warning) => (
                  <p key={warning}><TriangleAlert size={14} />{warning}</p>
                ))}
              </section>
            </div>
          ) : result ? (
            <div className="query-unavailable-state">
              <TriangleAlert size={28} />
              <strong>SQL을 생성하지 못했습니다.</strong>
              <p>{result.message}</p>
              {!result.configured && (
                <small>로컬 AI endpoint와 model 환경변수를 설정한 뒤 다시 시도해 주세요.</small>
              )}
            </div>
          ) : (
            <EmptyState
              icon={<Braces size={25} />}
              title="아직 생성된 SQL이 없습니다."
              description="왼쪽에서 원하는 결과와 스키마 범위를 정하면 이곳에 SQL, 파라미터, 검증된 참조와 주의사항을 표시합니다."
            />
          )}
        </Card>
      </div>
    </>
  )
}
