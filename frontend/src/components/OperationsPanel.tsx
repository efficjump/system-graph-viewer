import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  CircleAlert,
  Database,
  Download,
  KeyRound,
  LoaderCircle,
  PlugZap,
  RefreshCw,
  Save,
  ServerCog,
  Settings2,
  ShieldCheck,
  Square,
  Trash2,
} from 'lucide-react'
import { type FormEvent, useCallback, useEffect, useMemo, useState } from 'react'
import { useWorkspace } from '../context/WorkspaceContext'
import { formatDateTime, humanizeToken } from '../lib/format'
import { systemGraphApi } from '../services/api'
import type {
  AnalysisQueue,
  ConnectionTestResult,
  DatabaseSettingsInput,
  ProjectSettings,
  SystemHealth,
  SystemHealthComponent,
} from '../types/domain'
import { FreshnessBadge, presentFreshness } from './FreshnessBadge'
import { Badge, Button, Card, EmptyState, InlineNotice } from './ui'

type OperationState = 'idle' | 'loading' | 'success' | 'error'

export function healthComponentEntries(
  health?: SystemHealth,
): Array<[string, SystemHealthComponent]> {
  if (!health) return []
  return Object.entries(health).filter((entry): entry is [string, SystemHealthComponent] => {
    const [key, value] = entry
    return key !== 'status'
      && key !== 'checkedAt'
      && typeof value === 'object'
      && value !== null
      && 'status' in value
  })
}

function healthTone(status: string): string {
  const normalized = status.toLowerCase()
  if (['healthy', 'available', 'connected', 'ready', 'up'].includes(normalized)) return 'success'
  if (['degraded', 'warning', 'partial', 'attention', 'busy'].includes(normalized)) return 'warning'
  if (['unavailable', 'failed', 'down', 'error'].includes(normalized)) return 'danger'
  return 'muted'
}

function healthLabel(status: string): string {
  const normalized = status.toLowerCase()
  if (['healthy', 'available', 'connected', 'ready', 'up'].includes(normalized)) return '정상'
  if (['degraded', 'warning', 'partial', 'attention'].includes(normalized)) return '확인 필요'
  if (normalized === 'busy') return '사용 중'
  if (normalized === 'not_configured') return '미설정'
  if (['unavailable', 'failed', 'down', 'error'].includes(normalized)) return '연결 안 됨'
  return humanizeToken(status)
}

function componentIcon(key: string) {
  const normalized = key.toLowerCase()
  if (normalized.includes('database')) return Database
  if (normalized.includes('assistant')) return KeyRound
  if (normalized.includes('analysis')) return Activity
  return ServerCog
}

function componentLabel(key: string): string {
  const normalized = key.toLowerCase()
  if (normalized.includes('database')) return '데이터베이스'
  if (normalized.includes('assistant')) return '로컬 AI'
  if (normalized.includes('analysis')) return '분석 실행'
  if (normalized === 'api') return '로컬 API'
  return humanizeToken(key)
}

function componentMessage(key: string, component: SystemHealthComponent): string {
  const normalizedKey = key.toLowerCase()
  const normalizedStatus = component.status.toLowerCase()
  if (normalizedKey === 'api') return '로컬 API가 정상적으로 응답하고 있습니다.'
  if (normalizedKey.includes('database')) {
    if (normalizedStatus === 'healthy') return '데이터베이스를 읽기 전용으로 확인했습니다.'
    if (normalizedStatus === 'not_configured') return '이 프로젝트에는 데이터베이스 연결이 없습니다.'
    return '저장된 데이터베이스 연결을 확인할 수 없습니다.'
  }
  if (normalizedKey.includes('analysis')) {
    if (normalizedStatus === 'busy') return '이 프로젝트의 분석이 진행 중입니다.'
    if (normalizedStatus === 'attention') return '최근 분석 상태를 확인해 주세요.'
    return '새 분석을 실행할 준비가 되었습니다.'
  }
  if (normalizedKey.includes('assistant')) {
    if (component.message) return component.message
    return normalizedStatus === 'healthy'
      ? '로컬 AI에 연결되어 있습니다.'
      : '로컬 AI가 설정되지 않았거나 응답하지 않습니다.'
  }
  return component.message ?? '추가 진단 메시지가 없습니다.'
}

function connectionSummary(result: ConnectionTestResult): string {
  const database = [result.product, result.version].filter(Boolean).join(' ')
  const details = [
    database,
    result.schema ? `스키마 ${result.schema}` : undefined,
    result.latencyMillis !== undefined ? `${result.latencyMillis}ms` : undefined,
    result.readOnly ? '읽기 전용 확인' : undefined,
  ].filter(Boolean)
  return details.join(' · ') || '데이터베이스 연결을 확인했습니다.'
}

export function OperationsPanel() {
  const {
    selectedProjectId,
    snapshot,
    dataSource,
    freshness,
    isAnalyzing,
    analysisProgress,
    startAnalysis,
    cancelAnalysis,
    reload,
  } = useWorkspace()
  const [health, setHealth] = useState<SystemHealth>()
  const [settings, setSettings] = useState<ProjectSettings>()
  const [queue, setQueue] = useState<AnalysisQueue>()
  const [loading, setLoading] = useState(false)
  const [loadError, setLoadError] = useState<string>()
  const [settingsState, setSettingsState] = useState<OperationState>('idle')
  const [settingsMessage, setSettingsMessage] = useState<string>()
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [enabledAnalyzers, setEnabledAnalyzers] = useState<string[]>([])
  const [database, setDatabase] = useState<DatabaseSettingsInput>({ jdbcUrl: '' })
  const [databaseState, setDatabaseState] = useState<OperationState>('idle')
  const [databaseMessage, setDatabaseMessage] = useState<string>()
  const [testedDatabase, setTestedDatabase] = useState<string>()
  const [confirmRemoveDatabase, setConfirmRemoveDatabase] = useState(false)

  const loadOperations = useCallback(async (signal?: AbortSignal) => {
    if (!selectedProjectId || dataSource !== 'api') return
    setLoading(true)
    setLoadError(undefined)
    const [healthResult, settingsResult, queueResult] = await Promise.allSettled([
      systemGraphApi.getSystemHealth(selectedProjectId, signal),
      systemGraphApi.getProjectSettings(selectedProjectId),
      systemGraphApi.getAnalysisQueue(signal),
    ])
    if (signal?.aborted) return

    if (healthResult.status === 'fulfilled') setHealth(healthResult.value)
    if (queueResult.status === 'fulfilled') setQueue(queueResult.value)
    if (settingsResult.status === 'fulfilled') {
      const value = settingsResult.value
      setSettings(value)
      setName(value.project.name)
      setDescription(value.project.description ?? '')
      setEnabledAnalyzers(value.analyzers.filter((item) => item.enabled).map((item) => item.id))
    }

    const failures = [healthResult, settingsResult, queueResult]
      .filter((result): result is PromiseRejectedResult => result.status === 'rejected')
    if (failures.length === 3) {
      const first = failures[0]?.reason
      setLoadError(first instanceof Error ? first.message : '운영 상태를 불러오지 못했습니다.')
    } else if (failures.length > 0) {
      setLoadError('일부 운영 정보를 불러오지 못했습니다. 표시된 항목은 계속 사용할 수 있습니다.')
    }
    setLoading(false)
  }, [dataSource, selectedProjectId])

  useEffect(() => {
    const controller = new AbortController()
    void loadOperations(controller.signal)
    return () => controller.abort()
  }, [loadOperations])

  const healthComponents = useMemo(() => healthComponentEntries(health), [health])
  const currentQueueItems = useMemo(
    () => queue?.items.filter((item) => item.projectId === selectedProjectId) ?? [],
    [queue?.items, selectedProjectId],
  )
  const freshnessPresentation = presentFreshness(freshness, snapshot?.generatedAt, isAnalyzing)
  const databaseFingerprint = JSON.stringify(database)

  const saveSettings = async (event: FormEvent) => {
    event.preventDefault()
    if (!selectedProjectId || settingsState === 'loading') return
    setSettingsState('loading')
    setSettingsMessage(undefined)
    try {
      const result = await systemGraphApi.updateProjectSettings(selectedProjectId, {
        name: name.trim(),
        description: description.trim(),
        analyzers: enabledAnalyzers,
      })
      setSettings(result)
      setSettingsState('success')
      setSettingsMessage('프로젝트 설정을 저장했습니다. 다음 분석부터 선택한 분석기를 사용합니다.')
      await reload()
    } catch (cause) {
      setSettingsState('error')
      setSettingsMessage(cause instanceof Error ? cause.message : '프로젝트 설정을 저장하지 못했습니다.')
    }
  }

  const testNewDatabase = async () => {
    if (!database.jdbcUrl.trim() || databaseState === 'loading') return
    setDatabaseState('loading')
    setDatabaseMessage(undefined)
    try {
      const result = await systemGraphApi.testConnection(database)
      if (!result.connected) throw new Error(result.message || '데이터베이스에 연결하지 못했습니다.')
      setTestedDatabase(databaseFingerprint)
      setDatabaseState('success')
      setDatabaseMessage(connectionSummary(result))
    } catch (cause) {
      setTestedDatabase(undefined)
      setDatabaseState('error')
      setDatabaseMessage(cause instanceof Error ? cause.message : '데이터베이스 연결을 확인하지 못했습니다.')
    }
  }

  const testSavedDatabase = async () => {
    if (!selectedProjectId || databaseState === 'loading') return
    setDatabaseState('loading')
    setDatabaseMessage(undefined)
    try {
      const result = await systemGraphApi.testProjectDatabase(selectedProjectId)
      setDatabaseState(result.connected ? 'success' : 'error')
      setDatabaseMessage(result.connected
        ? connectionSummary(result)
        : result.message || '저장된 데이터베이스에 연결하지 못했습니다.')
    } catch (cause) {
      setDatabaseState('error')
      setDatabaseMessage(cause instanceof Error ? cause.message : '저장된 연결을 확인하지 못했습니다.')
    }
  }

  const saveDatabase = async () => {
    if (
      !selectedProjectId
      || !database.jdbcUrl.trim()
      || testedDatabase !== databaseFingerprint
      || databaseState === 'loading'
    ) return
    setDatabaseState('loading')
    setDatabaseMessage(undefined)
    try {
      const result = await systemGraphApi.updateProjectSettings(selectedProjectId, { database })
      setSettings(result)
      setDatabase({ jdbcUrl: '' })
      setTestedDatabase(undefined)
      setDatabaseState('success')
      setDatabaseMessage('검증한 데이터베이스 연결로 교체했습니다. 비밀번호는 다시 표시되지 않습니다.')
      await reload()
      await loadOperations()
    } catch (cause) {
      setDatabaseState('error')
      setDatabaseMessage(cause instanceof Error ? cause.message : '데이터베이스 연결을 저장하지 못했습니다.')
    }
  }

  const removeDatabase = async () => {
    if (!selectedProjectId || databaseState === 'loading') return
    setDatabaseState('loading')
    setDatabaseMessage(undefined)
    try {
      const result = await systemGraphApi.updateProjectSettings(selectedProjectId, {
        removeDatabase: true,
      })
      setSettings(result)
      setConfirmRemoveDatabase(false)
      setDatabaseState('success')
      setDatabaseMessage('프로젝트의 데이터베이스 연결을 해제했습니다.')
      await reload()
    } catch (cause) {
      setDatabaseState('error')
      setDatabaseMessage(cause instanceof Error ? cause.message : '데이터베이스 연결을 해제하지 못했습니다.')
    }
  }

  if (dataSource !== 'api') {
    return (
      <Card className="operations-empty">
        <EmptyState
          icon={<ServerCog size={25} />}
          title="데모에서는 로컬 연결을 변경하지 않습니다."
          description="실제 API에 연결하면 서비스 상태, 소스 최신성과 데이터베이스 연결을 이 화면에서 진단할 수 있습니다."
        />
      </Card>
    )
  }

  return (
    <div className="operations-panel" aria-busy={loading}>
      {loadError && (
        <InlineNotice tone="warning">
          <strong>운영 정보 일부를 확인하지 못했습니다.</strong> {loadError}
          <Button onClick={() => void loadOperations()} disabled={loading}>
            <RefreshCw size={14} /> 다시 확인
          </Button>
        </InlineNotice>
      )}

      {isAnalyzing && (
        <Card className="analysis-live-card" aria-live="polite">
          <div className="analysis-live-card__heading">
            <span><LoaderCircle className="spin" size={20} /></span>
            <div>
              <strong>{analysisProgress?.message ?? '프로젝트 구조를 분석하고 있습니다.'}</strong>
              <small>{analysisProgress?.stage ? humanizeToken(analysisProgress.stage) : '분석 서버에 연결 중'}</small>
            </div>
            <Badge tone="teal">{analysisProgress?.progress ?? 0}%</Badge>
          </div>
          <progress max="100" value={analysisProgress?.progress ?? 0}>
            {analysisProgress?.progress ?? 0}%
          </progress>
          <Button variant="danger" onClick={() => void cancelAnalysis()}>
            <Square size={13} fill="currentColor" /> 분석 취소
          </Button>
        </Card>
      )}

      <div className="operations-grid">
        <Card className="operations-health-card">
          <div className="card-heading">
            <div><span className="eyebrow">Connection diagnostics</span><h2>환경 · 연결 상태</h2><p>각 구성 요소를 독립적으로 확인해 문제 범위를 좁힙니다.</p></div>
            <Button onClick={() => void loadOperations()} disabled={loading}>
              <RefreshCw className={loading ? 'spin' : undefined} size={14} /> 새로 확인
            </Button>
          </div>
          <div className="health-component-list">
            {healthComponents.map(([key, component]) => {
              const Icon = componentIcon(key)
              return (
                <article key={key}>
                  <span className={`health-component-list__icon health-component-list__icon--${healthTone(component.status)}`}>
                    <Icon size={17} />
                  </span>
                  <div>
                    <strong>{componentLabel(key)}</strong>
                    <small>{componentMessage(key, component)}</small>
                  </div>
                  <Badge tone={healthTone(component.status)}>{healthLabel(component.status)}</Badge>
                </article>
              )
            })}
            {!loading && !healthComponents.length && (
              <EmptyState
                icon={<CircleAlert size={22} />}
                title="상태 응답이 없습니다."
                description="API 서버가 최신 운영 상태 계약을 제공하는지 확인해 주세요."
              />
            )}
          </div>
          {health?.checkedAt && <p className="operations-checked-at">마지막 확인 {formatDateTime(health.checkedAt)}</p>}
        </Card>

        <Card className="freshness-card">
          <div className="card-heading">
            <div><span className="eyebrow">Source freshness</span><h2>분석 최신성</h2></div>
            <FreshnessBadge freshness={freshness} fallbackGeneratedAt={snapshot?.generatedAt} isAnalyzing={isAnalyzing} />
          </div>
          <div className={`freshness-card__state freshness-card__state--${freshnessPresentation.state}`}>
            {freshnessPresentation.state === 'fresh' ? <CheckCircle2 size={21} /> : <AlertTriangle size={21} />}
            <div><strong>{freshnessPresentation.label}</strong><p>{freshnessPresentation.description}</p></div>
          </div>
          <dl className="freshness-metrics">
            <div><dt>분석 파일</dt><dd>{freshness?.totalFiles?.toLocaleString() ?? '—'}</dd></div>
            <div><dt>변경 파일</dt><dd>{freshness?.changedCount?.toLocaleString() ?? '—'}</dd></div>
            <div><dt>마지막 분석</dt><dd>{formatDateTime(freshness?.lastAnalyzedAt ?? snapshot?.generatedAt)}</dd></div>
          </dl>
          <div className="freshness-paths">
            {[
              ['추가', freshness?.addedPaths],
              ['수정', freshness?.modifiedPaths],
              ['삭제', freshness?.deletedPaths],
            ].map(([label, paths]) => Array.isArray(paths) && paths.length > 0 && (
              <details key={label as string}>
                <summary>{label as string} <span>{paths.length}</span></summary>
                <ul>{paths.slice(0, 12).map((path) => <li key={path}><code>{path}</code></li>)}</ul>
              </details>
            ))}
          </div>
          <Button variant="primary" onClick={() => void startAnalysis()} disabled={isAnalyzing}>
            {isAnalyzing ? <LoaderCircle className="spin" size={14} /> : <RefreshCw size={14} />}
            {isAnalyzing ? '분석 진행 중' : '지금 다시 분석'}
          </Button>
        </Card>
      </div>

      <div className="operations-grid operations-grid--settings">
        <Card className="settings-card">
          <div className="card-heading">
            <div><span className="eyebrow">Project settings</span><h2>프로젝트 설정</h2><p>이름과 분석 범위를 다음 실행에 반영합니다.</p></div>
            <Settings2 size={20} />
          </div>
          <form className="operations-settings-form" onSubmit={(event) => void saveSettings(event)}>
            <label><span>프로젝트 이름</span><input required maxLength={120} value={name} onChange={(event) => setName(event.target.value)} /></label>
            <label><span>설명</span><textarea maxLength={500} value={description} onChange={(event) => setDescription(event.target.value)} /></label>
            <fieldset>
              <legend>사용할 분석기</legend>
              <div className="operations-analyzer-options">
                {settings?.analyzers.map((analyzer) => {
                  const enabled = enabledAnalyzers.includes(analyzer.id)
                  return (
                    <label key={analyzer.id} className={enabled ? 'is-selected' : ''}>
                      <input
                        type="checkbox"
                        checked={enabled}
                        onChange={() => setEnabledAnalyzers((current) => enabled
                          ? current.filter((id) => id !== analyzer.id)
                          : [...current, analyzer.id])}
                      />
                      <span><strong>{analyzer.name}</strong><small>{humanizeToken(analyzer.category)}</small></span>
                      {enabled && <CheckCircle2 size={15} />}
                    </label>
                  )
                })}
              </div>
            </fieldset>
            {settingsMessage && <InlineNotice tone={settingsState === 'error' ? 'danger' : 'success'}>{settingsMessage}</InlineNotice>}
            <div className="operations-form-actions">
              <Button variant="primary" type="submit" disabled={!name.trim() || settingsState === 'loading'}>
                {settingsState === 'loading' ? <LoaderCircle className="spin" size={14} /> : <Save size={14} />}
                설정 저장
              </Button>
            </div>
          </form>
        </Card>

        <Card className="database-settings-card">
          <div className="card-heading">
            <div><span className="eyebrow">Database connection</span><h2>데이터베이스 재연결</h2><p>새 연결은 읽기 전용 테스트를 통과한 뒤에만 저장할 수 있습니다.</p></div>
            <Badge tone={settings?.database.configured ? 'success' : 'muted'}>
              {settings?.database.configured ? '연결됨' : '미설정'}
            </Badge>
          </div>
          {settings?.database.configured && (
            <div className="saved-database">
              <Database size={18} />
              <div><strong>{settings.database.driver ?? '저장된 데이터베이스'}</strong><small>{settings.database.schema ? `스키마 ${settings.database.schema}` : '기본 스키마'}</small></div>
              <Button onClick={() => void testSavedDatabase()} disabled={databaseState === 'loading'}><PlugZap size={14} /> 연결 확인</Button>
            </div>
          )}
          <div className="database-security-note"><ShieldCheck size={16} /><p>저장된 URL·사용자명·비밀번호는 다시 표시하지 않습니다. 아래 값을 입력하면 기존 연결 전체를 교체합니다.</p></div>
          <div className="database-form-grid">
            <label className="database-form-grid__wide"><span>JDBC URL</span><input value={database.jdbcUrl} onChange={(event) => { setDatabase({ ...database, jdbcUrl: event.target.value }); setTestedDatabase(undefined) }} placeholder="jdbc:driver://127.0.0.1:port/database" /></label>
            <label><span>사용자명</span><input autoComplete="username" value={database.username ?? ''} onChange={(event) => { setDatabase({ ...database, username: event.target.value }); setTestedDatabase(undefined) }} /></label>
            <label><span>비밀번호</span><input type="password" autoComplete="new-password" value={database.password ?? ''} onChange={(event) => { setDatabase({ ...database, password: event.target.value }); setTestedDatabase(undefined) }} /></label>
            <label><span>스키마</span><input value={database.schema ?? ''} onChange={(event) => { setDatabase({ ...database, schema: event.target.value }); setTestedDatabase(undefined) }} /></label>
          </div>
          {databaseMessage && <InlineNotice tone={databaseState === 'error' ? 'danger' : 'success'}>{databaseMessage}</InlineNotice>}
          <div className="operations-form-actions operations-form-actions--split">
            {settings?.database.configured && (
              confirmRemoveDatabase ? (
                <span className="remove-database-confirm">
                  <span>연결을 해제할까요?</span>
                  <Button variant="danger" onClick={() => void removeDatabase()} disabled={databaseState === 'loading'}>해제</Button>
                  <Button onClick={() => setConfirmRemoveDatabase(false)}>취소</Button>
                </span>
              ) : (
                <Button variant="ghost" onClick={() => setConfirmRemoveDatabase(true)}><Trash2 size={14} /> 연결 해제</Button>
              )
            )}
            <span>
              <Button onClick={() => void testNewDatabase()} disabled={!database.jdbcUrl.trim() || databaseState === 'loading'}>
                {databaseState === 'loading' ? <LoaderCircle className="spin" size={14} /> : <PlugZap size={14} />} 테스트
              </Button>
              <Button variant="primary" onClick={() => void saveDatabase()} disabled={testedDatabase !== databaseFingerprint || databaseState === 'loading'}>
                <Save size={14} /> 연결 저장
              </Button>
            </span>
          </div>
        </Card>
      </div>

      <Card className="analysis-queue-card">
        <div className="card-heading">
          <div><span className="eyebrow">Analysis queue</span><h2>현재 프로젝트 실행 대기열</h2><p>진행 중인 실행과 서버 대기 위치를 확인합니다.</p></div>
          <Badge tone={currentQueueItems.length ? 'teal' : 'muted'}>{currentQueueItems.length}</Badge>
        </div>
        {currentQueueItems.length ? (
          <div className="analysis-queue-list">
            {currentQueueItems.map((item) => (
              <article key={item.runId}>
                <span className="analysis-queue-list__icon">{item.status === 'running' ? <LoaderCircle className="spin" size={16} /> : <Activity size={16} />}</span>
                <div><strong>{item.message ?? humanizeToken(item.stage ?? item.status)}</strong><small>{item.position ? `대기 ${item.position}번째 · ` : ''}{item.runId}</small></div>
                <Badge tone={item.status === 'running' ? 'teal' : 'muted'}>{item.progress ?? 0}%</Badge>
              </article>
            ))}
          </div>
        ) : (
          <div className="analysis-queue-empty"><CheckCircle2 size={18} /><span>이 프로젝트에서 실행 중이거나 대기 중인 분석이 없습니다.</span></div>
        )}
      </Card>

      <Card className="local-export-card">
        <div className="card-heading">
          <div>
            <span className="eyebrow">Portable evidence</span>
            <h2>로컬 분석 결과 내보내기</h2>
            <p>현재 스냅샷을 검토 문서나 후속 도구에서 쓸 수 있는 파일로 저장합니다.</p>
          </div>
          <Download size={20} />
        </div>
        <div className="local-export-options">
          {([
            ['markdown', 'Markdown 보고서', '사람이 읽기 좋은 요청 흐름·테이블·발견사항 요약'],
            ['json', 'JSON 스냅샷', '현재 분석 사실 전체를 보존하는 구조화 데이터'],
            ['graphml', 'GraphML 그래프', '그래프 분석 도구에서 여는 노드·관계 데이터'],
          ] as const).map(([format, label, description]) => (
            <a
              key={format}
              className="local-export-option"
              href={systemGraphApi.exportUrl(selectedProjectId!, format)}
              download
            >
              <span><strong>{label}</strong><small>{description}</small></span>
              <Download size={15} aria-hidden="true" />
            </a>
          ))}
        </div>
        <InlineNotice tone="info">
          파일은 이 로컬 API에서 바로 내려받으며 외부 서비스로 전송되지 않습니다.
        </InlineNotice>
      </Card>
    </div>
  )
}
