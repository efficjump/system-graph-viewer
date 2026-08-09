import {
  AlertTriangle,
  CheckCircle2,
  ChevronDown,
  Clock3,
  CodeXml,
  Database,
  FileWarning,
  GitCommitHorizontal,
  History,
  LoaderCircle,
  PackageCheck,
  Play,
  PlugZap,
  RotateCcw,
  Search,
  ShieldCheck,
  Square,
  Terminal,
} from 'lucide-react'
import { useMemo, useState } from 'react'
import {
  Badge,
  Button,
  Card,
  EmptyState,
  InlineNotice,
  PageHeader,
  Pagination,
  SegmentedControl,
} from '../components/ui'
import { WorkspaceGate } from '../components/WorkspaceGate'
import { useWorkspace } from '../context/WorkspaceContext'
import {
  analysisStatusLabel,
  formatDateTime,
  formatDuration,
  humanizeToken,
} from '../lib/format'
import type { AnalysisRun } from '../types/domain'
import { usePagination } from '../hooks/usePagination'
import {
  projectDiagnostics,
  type DiagnosticLevelFilter,
} from '../lib/diagnosticProjection'
import { ChangeReviewPanel } from '../components/ChangeReviewPanel'
import { OperationsPanel } from '../components/OperationsPanel'

type AnalysisView = 'history' | 'changes' | 'operations' | 'plugins'

export function AnalysesPage() {
  return <WorkspaceGate><AnalysesContent /></WorkspaceGate>
}

function AnalysesContent() {
  const {
    snapshot: workspaceSnapshot,
    plugins,
    selectedProjectId,
    dataSource,
    startAnalysis,
    cancelAnalysis,
    retryAnalysis,
    isAnalyzing,
    analysisProgress,
  } = useWorkspace()
  const snapshot = workspaceSnapshot!
  const [view, setView] = useState<AnalysisView>('history')
  const [expandedRun, setExpandedRun] = useState<string>()
  const [diagnosticQuery, setDiagnosticQuery] = useState('')
  const [diagnosticLevel, setDiagnosticLevel] = useState<DiagnosticLevelFilter>('all')
  const [diagnosticAnalyzer, setDiagnosticAnalyzer] = useState('all')

  const latestRun = snapshot.analyses[0]
  const latestStatus = latestRun?.status ?? snapshot.project.status
  const warningCount = snapshot.diagnostics.filter((item) => item.level === 'warning').length
  const errorCount = snapshot.diagnostics.filter((item) => item.level === 'error').length
  const infoCount = snapshot.diagnostics.filter((item) => item.level === 'info').length
  const diagnosticProjection = useMemo(
    () => projectDiagnostics(
      snapshot.diagnostics,
      diagnosticQuery,
      diagnosticLevel,
      diagnosticAnalyzer,
    ),
    [diagnosticAnalyzer, diagnosticLevel, diagnosticQuery, snapshot.diagnostics],
  )
  const runPagination = usePagination(snapshot.analyses, {
    density: 'standard',
    initialIndex: snapshot.analyses.findIndex((run) => run.id === expandedRun),
  })
  const diagnosticPagination = usePagination(diagnosticProjection.items, {
    density: 'preview',
    resetKey: `${diagnosticQuery}|${diagnosticLevel}|${diagnosticAnalyzer}`,
  })
  const pluginPagination = usePagination(plugins, { density: 'standard' })

  return (
    <>
      <PageHeader
        eyebrow="Analysis operations"
        title="분석 운영"
        description="실행 이력과 구조 변경, 연결 상태, 프로젝트 설정과 설치된 분석기를 한곳에서 관리합니다."
        actions={
          <div className="page-action-group">
            <SegmentedControl
              label="분석 운영 화면"
              value={view}
              onChange={setView}
              options={[
                { value: 'history', label: '실행 이력', count: snapshot.analyses.length },
                { value: 'changes', label: '변경 리뷰' },
                { value: 'operations', label: '환경 · 연결' },
                { value: 'plugins', label: '분석기', count: plugins.length },
              ]}
            />
            <Button
              variant={isAnalyzing ? 'danger' : 'primary'}
              onClick={() => void (isAnalyzing ? cancelAnalysis() : startAnalysis())}
            >
              {isAnalyzing ? <Square size={14} fill="currentColor" /> : <Play size={15} fill="currentColor" />}
              {isAnalyzing ? `${analysisProgress?.progress ?? 0}% · 취소` : '분석 실행'}
            </Button>
          </div>
        }
      />

      {view === 'history' ? (
        <>
          {isAnalyzing && (
            <InlineNotice tone="info">
              <LoaderCircle className="spin" size={15} />
              <strong>{analysisProgress?.progress ?? 0}%</strong>
              {' · '}{analysisProgress?.message ?? analysisProgress?.stage ?? '실행 상태를 연결하고 있습니다.'}
            </InlineNotice>
          )}
          <section className="analysis-summary">
            <Card><span className="stat-icon stat-icon--teal"><PackageCheck size={18} /></span><span><small>최근 상태</small><strong>{analysisStatusLabel(latestStatus)}</strong><small>{formatDateTime(snapshot.generatedAt)}</small></span></Card>
            <Card><span className="stat-icon stat-icon--navy"><Clock3 size={18} /></span><span><small>최근 소요 시간</small><strong>{formatDuration(latestRun?.durationSeconds)}</strong><small>스냅샷 생성까지 걸린 시간</small></span></Card>
            <Card><span className="stat-icon stat-icon--coral"><FileWarning size={18} /></span><span><small>진단 메시지</small><strong>{snapshot.diagnostics.length}</strong><small>오류 {errorCount} · 경고 {warningCount}</small></span></Card>
            <Card><span className="stat-icon stat-icon--violet"><PlugZap size={18} /></span><span><small>등록된 분석기</small><strong>{plugins.length}</strong><small>공통 그래프 계약 사용</small></span></Card>
          </section>

          {snapshot.diagnostics.length > 0 && (
            <InlineNotice tone="warning">
              최신 실행은 <strong>{analysisStatusLabel(latestStatus)}</strong> 상태입니다. 수집된 결과는 사용할 수 있으며, 아래 진단에서 제한된 분석 범위를 확인할 수 있습니다.
            </InlineNotice>
          )}

          <div className="analysis-layout">
            <div className="run-list">
              {runPagination.items.map((run) => (
                <AnalysisRunCard
                  key={run.id}
                  run={run}
                  expanded={expandedRun === run.id}
                  onToggle={() => setExpandedRun(expandedRun === run.id ? undefined : run.id)}
                  onRetry={['failed', 'partial', 'unsupported', 'cancelled'].includes(run.status)
                    ? () => void retryAnalysis(run.id)
                    : undefined}
                  retryDisabled={isAnalyzing}
                />
              ))}
              <Pagination
                page={runPagination.page}
                pageSize={runPagination.pageSize}
                totalItems={runPagination.totalItems}
                onPageChange={(page) => {
                  runPagination.setPage(page)
                  setExpandedRun(undefined)
                }}
                label="분석 이력"
              />
            </div>

            <Card className="diagnostics-panel">
              <div className="card-heading">
                <div><span className="eyebrow">Latest diagnostics</span><h2>분석 진단</h2><p>누락이나 부분 분석의 원인을 확인합니다.</p></div>
                <Badge tone="warning">{diagnosticProjection.items.length}/{snapshot.diagnostics.length}</Badge>
              </div>
              <div className="diagnostic-toolbar">
                <label className="search-field">
                  <Search size={15} />
                  <input
                    value={diagnosticQuery}
                    onChange={(event) => setDiagnosticQuery(event.target.value)}
                    placeholder="코드, 메시지, 파일 또는 분석기 검색"
                  />
                </label>
                <label className="diagnostic-analyzer-select">
                  <span>분석기</span>
                  <select
                    value={diagnosticAnalyzer}
                    onChange={(event) => setDiagnosticAnalyzer(event.target.value)}
                  >
                    <option value="all">전체 분석기</option>
                    {diagnosticProjection.analyzers.map((analyzer) => (
                      <option key={analyzer} value={analyzer}>{analyzer}</option>
                    ))}
                  </select>
                </label>
                <SegmentedControl
                  label="진단 심각도"
                  value={diagnosticLevel}
                  onChange={setDiagnosticLevel}
                  options={[
                    { value: 'all', label: '전체', count: snapshot.diagnostics.length },
                    { value: 'error', label: '오류', count: errorCount },
                    { value: 'warning', label: '경고', count: warningCount },
                    { value: 'info', label: '정보', count: infoCount },
                  ]}
                />
              </div>
              {diagnosticProjection.groups.length > 0 && (
                <div className="diagnostic-groups" aria-label="현재 진단 유형 요약">
                  {diagnosticProjection.groups.slice(0, 6).map((group) => (
                    <span key={`${group.level}:${group.analyzerId}:${group.code}`}>
                      <strong>{group.code}</strong>
                      <small>{group.analyzerId ?? 'unknown'} · {group.count}건</small>
                    </span>
                  ))}
                </div>
              )}
              <div className="diagnostic-list">
                {diagnosticPagination.items.map((diagnostic) => (
                  <article key={diagnostic.id}>
                    <span className={`diagnostic-icon diagnostic-icon--${diagnostic.level}`}>
                      {diagnostic.level === 'warning' ? <AlertTriangle size={16} /> : <Terminal size={16} />}
                    </span>
                    <div>
                      <div className="diagnostic-tags">
                        <Badge tone={diagnostic.level === 'warning' ? 'warning' : 'neutral'}>{diagnostic.code}</Badge>
                        {diagnostic.analyzerId && <code>{diagnostic.analyzerId}</code>}
                      </div>
                      <strong>{diagnostic.message}</strong>
                      {diagnostic.path && <code>{diagnostic.path}{diagnostic.line ? `:${diagnostic.line}` : ''}</code>}
                      {diagnostic.suggestion && <p><ShieldCheck size={14} /> {diagnostic.suggestion}</p>}
                    </div>
                  </article>
                ))}
                {!diagnosticProjection.items.length && (
                  <div className="diagnostics-ok">
                    <CheckCircle2 size={23} />
                    <strong>{snapshot.diagnostics.length ? '현재 조건에 맞는 진단이 없습니다.' : '진단 메시지가 없습니다.'}</strong>
                  </div>
                )}
              </div>
              <Pagination
                page={diagnosticPagination.page}
                pageSize={diagnosticPagination.pageSize}
                totalItems={diagnosticPagination.totalItems}
                onPageChange={diagnosticPagination.setPage}
                label="분석 진단"
              />
            </Card>
          </div>
        </>
      ) : view === 'changes' ? (
        <ChangeReviewPanel
          projectId={selectedProjectId!}
          dataSource={dataSource}
        />
      ) : view === 'operations' ? (
        <OperationsPanel />
      ) : (
        <Card className="analyzer-card analyzer-card--wide">
          <div className="card-heading">
            <div><span className="eyebrow">Analyzer registry</span><h2>설치된 분석기</h2><p>서버 레지스트리에서 조회한 기능입니다. 새 구현체는 동일한 계약으로 자동 노출됩니다.</p></div>
            <Badge tone="teal">{plugins.length}개</Badge>
          </div>
          {plugins.length > 0 ? (
            <>
              <div className="analyzer-list">
                {pluginPagination.items.map((plugin) => (
                  <article key={plugin.id}>
                    <span className="analyzer-list__icon">
                      {plugin.category === 'database' ? <Database size={18} /> : plugin.category === 'source' ? <CodeXml size={18} /> : <PlugZap size={18} />}
                    </span>
                    <div>
                      <strong>{plugin.name}</strong>
                      <p>{plugin.capabilities.map(humanizeToken).join(' · ')}</p>
                      <code>{plugin.id} · v{plugin.version} · {humanizeToken(plugin.category)}</code>
                    </div>
                    <Badge tone="success">등록됨</Badge>
                  </article>
                ))}
              </div>
              <Pagination
                page={pluginPagination.page}
                pageSize={pluginPagination.pageSize}
                totalItems={pluginPagination.totalItems}
                onPageChange={pluginPagination.setPage}
                label="분석기"
              />
            </>
          ) : (
            <EmptyState
              icon={<PlugZap size={24} />}
              title="분석기 레지스트리에 연결할 수 없습니다."
              description="백엔드 API 상태를 확인하면 설치된 분석기와 capability가 표시됩니다."
            />
          )}
          <div className="plugin-contract-note">
            <GitCommitHorizontal size={17} />
            <p><strong>확장 가능한 계약</strong><br />노드 kind, 관계 kind와 metadata를 열린 문자열로 처리하므로 JPA, PostgreSQL, 메시징, 런타임 분석기를 추가해도 기존 화면을 다시 작성할 필요가 없습니다.</p>
          </div>
        </Card>
      )}
    </>
  )
}

function AnalysisRunCard({
  run,
  expanded,
  onToggle,
  onRetry,
  retryDisabled = false,
}: {
  run: AnalysisRun
  expanded: boolean
  onToggle: () => void
  onRetry?: () => void
  retryDisabled?: boolean
}) {
  const sourceCoverage = run.coverage.find((item) => item.key === 'source-files')
  const coverage = sourceCoverage
    ? Math.round((sourceCoverage.analyzed / Math.max(sourceCoverage.total, 1)) * 100)
    : 0
  const analyzers = run.analyzers ?? []
  const reusedAnalyzers = analyzers.filter((analyzer) => analyzer.status === 'reused').length
  return (
    <Card className={`run-card ${expanded ? 'is-expanded' : ''}`}>
      <button className="run-card__summary" onClick={onToggle} aria-expanded={expanded}>
        <span className={`run-status run-status--${run.status}`}>{run.status === 'completed' ? <CheckCircle2 size={17} /> : ['partial', 'unsupported'].includes(run.status) ? <AlertTriangle size={17} /> : <History size={17} />}</span>
        <span><strong>{formatDateTime(run.startedAt)}</strong><small>{humanizeToken(run.trigger)} · {run.sourceRevision ?? 'working tree'}{reusedAnalyzers ? ` · 분석기 ${reusedAnalyzers}개 재사용` : ''}</small></span>
        <span className="run-card__metric"><strong>{coverage}%</strong><small>coverage</small></span>
        <span className="run-card__metric"><strong>{formatDuration(run.durationSeconds)}</strong><small>소요 시간</small></span>
        <Badge tone={run.status === 'completed' ? 'success' : ['partial', 'unsupported'].includes(run.status) ? 'warning' : 'muted'}>{run.status === 'completed' ? '완료' : run.status === 'partial' ? '부분 완료' : run.status === 'unsupported' ? '미지원' : humanizeToken(run.status)}</Badge>
        <ChevronDown className={expanded ? 'rotate' : ''} size={17} />
      </button>
      {expanded && (
        <div className="run-card__details">
          <p>{run.summary}</p>
          <div className="run-coverage">
            {run.coverage.map((item) => (
              <div key={item.key}>
                <span>{item.label}</span>
                {item.ratio !== false && <progress value={item.analyzed} max={Math.max(item.total, 1)} />}
                <strong>{item.ratio === false ? item.analyzed : `${item.analyzed}/${item.total}`}</strong>
                {item.note && <small>{item.note}</small>}
              </div>
            ))}
          </div>
          {run.timingsMillis && Object.keys(run.timingsMillis).length > 0 && (
            <div className="run-timings" aria-label="분석 단계별 소요 시간">
              {Object.entries(run.timingsMillis).map(([stage, millis]) => (
                <span key={stage}><small>{humanizeToken(stage)}</small><strong>{millis.toLocaleString()}ms</strong></span>
              ))}
            </div>
          )}
          {analyzers.length > 0 && (
            <div className="run-analyzers" aria-label="분석기 실행 결과">
              {analyzers.map((analyzer) => (
                <div key={analyzer.analyzerId}>
                  <span><strong>{analyzer.analyzerId}</strong><small>노드 {analyzer.nodesProduced} · 관계 {analyzer.edgesProduced} · {analyzer.durationMillis}ms</small></span>
                  <Badge tone={analyzer.status === 'failed' ? 'warning' : analyzer.status === 'reused' ? 'teal' : analyzer.status === 'completed' ? 'success' : 'muted'}>
                    {analyzer.status === 'reused' ? '재사용' : analyzer.status === 'completed' ? '실행' : humanizeToken(analyzer.status)}
                  </Badge>
                </div>
              ))}
            </div>
          )}
          {run.diagnostics.length > 0 && <div className="run-diagnostic-count"><AlertTriangle size={15} /> 진단 {run.diagnostics.length}건</div>}
          {onRetry && (
            <div className="run-card__actions">
              <Button onClick={onRetry} disabled={retryDisabled}>
                <RotateCcw size={14} /> 다시 실행
              </Button>
            </div>
          )}
        </div>
      )}
    </Card>
  )
}
