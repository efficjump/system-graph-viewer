import {
  createContext,
  type PropsWithChildren,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react'
import { ApiError, systemGraphApi, type AnalysisProgress } from '../services/api'
import type {
  AnalyzerPlugin,
  Project,
  ProjectCreateInput,
  ProjectFreshness,
  WorkspaceSnapshot,
} from '../types/domain'

interface WorkspaceContextValue {
  projects: Project[]
  plugins: AnalyzerPlugin[]
  selectedProjectId: string | null
  snapshot: WorkspaceSnapshot | null
  isLoading: boolean
  isAnalyzing: boolean
  analysisProgress?: AnalysisProgress
  freshness?: ProjectFreshness
  dataSource: 'api' | 'demo'
  notice?: string
  error?: string
  selectProject: (projectId: string) => void
  createProject: (input: ProjectCreateInput) => Promise<Project>
  deleteProject: (projectId: string) => Promise<void>
  reload: () => Promise<void>
  startAnalysis: () => Promise<void>
  cancelAnalysis: () => Promise<void>
  retryAnalysis: (runId: string) => Promise<void>
  clearNotice: () => void
  clearError: () => void
}

const WorkspaceContext = createContext<WorkspaceContextValue | null>(null)
const ANALYSIS_RUN_STORAGE_PREFIX = 'atlascope:active-analysis:'

function analysisRunStorageKey(projectId: string): string {
  return `${ANALYSIS_RUN_STORAGE_PREFIX}${projectId}`
}

function analysisPollDelay(progress: AnalysisProgress): number {
  if (progress.status === 'queued') return 1_500
  if (progress.progress < 20) return 1_000
  return 750
}

export function WorkspaceProvider({ children }: PropsWithChildren) {
  const [projects, setProjects] = useState<Project[]>([])
  const [plugins, setPlugins] = useState<AnalyzerPlugin[]>([])
  const [selectedProjectId, setSelectedProjectId] = useState<string | null>(
    () => localStorage.getItem('atlascope:selected-project') || null,
  )
  const [snapshotState, setSnapshotState] = useState<{
    projectId: string
    value: WorkspaceSnapshot
  } | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [isAnalyzing, setIsAnalyzing] = useState(false)
  const [analysisProgress, setAnalysisProgress] = useState<AnalysisProgress>()
  const [freshness, setFreshness] = useState<ProjectFreshness>()
  const [dataSource, setDataSource] = useState<'api' | 'demo'>('api')
  const [notice, setNotice] = useState<string>()
  const [error, setError] = useState<string>()
  const snapshotRequestSequence = useRef(0)
  const selectedProjectRef = useRef(selectedProjectId)
  const mountedRef = useRef(true)
  const monitoredRunsRef = useRef(new Map<string, string>())

  selectedProjectRef.current = selectedProjectId
  const snapshot = snapshotState?.projectId === selectedProjectId
    ? snapshotState.value
    : null

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
    }
  }, [])

  const loadProjects = useCallback(async () => {
    try {
      const result = await systemGraphApi.listProjects()
      setProjects(result.data)
      setDataSource(result.source)
      setNotice(result.warning)
      setError(undefined)
      setSelectedProjectId((current) => (
        current && result.data.some((project) => project.id === current)
          ? current
          : result.data[0]?.id ?? null
      ))
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '프로젝트를 불러오지 못했습니다.')
    }
  }, [])

  const loadSnapshot = useCallback(async (projectId: string) => {
    const requestSequence = ++snapshotRequestSequence.current
    setIsLoading(true)
    try {
      let result
      for (let attempt = 0; ; attempt += 1) {
        try {
          result = await systemGraphApi.getSnapshot(projectId)
          break
        } catch (cause) {
          if (!(cause instanceof ApiError) || cause.status !== 409 || attempt >= 240) {
            throw cause
          }
          const project = await systemGraphApi.getProject(projectId)
          if (
            requestSequence !== snapshotRequestSequence.current
            || selectedProjectRef.current !== projectId
          ) return
          setProjects((current) => current.map((item) => (
            item.id === project.id ? project : item
          )))
          if (project.status === 'failed') {
            throw new Error('소스 분석에 실패했습니다. 프로젝트 카드에서 다시 분석해 주세요.')
          }
          setNotice('프로젝트를 분석하고 있습니다. 완료되면 화면이 자동으로 갱신됩니다.')
          await new Promise((resolve) => window.setTimeout(resolve, 750))
        }
      }
      if (
        requestSequence !== snapshotRequestSequence.current
        || selectedProjectRef.current !== projectId
      ) return
      setSnapshotState({ projectId, value: result.data })
      setDataSource(result.source)
      setNotice(result.warning)
      setError(undefined)
      if (result.source === 'api') {
        void systemGraphApi.getProjectFreshness(projectId)
          .then((nextFreshness) => {
            if (
              requestSequence === snapshotRequestSequence.current
              && selectedProjectRef.current === projectId
            ) setFreshness(nextFreshness)
          })
          .catch(() => setFreshness(undefined))
      } else {
        setFreshness(undefined)
      }
    } catch (cause) {
      if (
        requestSequence !== snapshotRequestSequence.current
        || selectedProjectRef.current !== projectId
      ) return
      setError(cause instanceof Error ? cause.message : '분석 스냅샷을 불러오지 못했습니다.')
    } finally {
      if (requestSequence === snapshotRequestSequence.current) setIsLoading(false)
    }
  }, [])

  useEffect(() => {
    void loadProjects()
  }, [loadProjects])

  useEffect(() => {
    void systemGraphApi.listPlugins()
      .then(setPlugins)
      .catch(() => setPlugins([]))
  }, [])

  useEffect(() => {
    if (!selectedProjectId) {
      snapshotRequestSequence.current += 1
      setIsLoading(false)
      setSnapshotState(null)
      setFreshness(undefined)
      return
    }
    localStorage.setItem('atlascope:selected-project', selectedProjectId)
    void loadSnapshot(selectedProjectId)
  }, [loadSnapshot, selectedProjectId])

  const createProject = useCallback(async (input: ProjectCreateInput) => {
    const result = await systemGraphApi.createProject(input)
    setProjects((current) => [result.data, ...current.filter((item) => item.id !== result.data.id)])
    setSelectedProjectId(result.data.id)
    setDataSource(result.source)
    setNotice(result.warning ?? '프로젝트를 등록했습니다.')
    return result.data
  }, [])

  const deleteProject = useCallback(async (projectId: string) => {
    const result = await systemGraphApi.deleteProject(projectId)
    localStorage.removeItem(analysisRunStorageKey(projectId))
    monitoredRunsRef.current.delete(projectId)
    const remaining = projects.filter((project) => project.id !== projectId)
    setProjects(remaining)
    if (selectedProjectRef.current === projectId) {
      snapshotRequestSequence.current += 1
      setSnapshotState(null)
      const nextProjectId = remaining[0]?.id ?? null
      selectedProjectRef.current = nextProjectId
      setSelectedProjectId(nextProjectId)
      if (nextProjectId) {
        localStorage.setItem('atlascope:selected-project', nextProjectId)
      } else {
        localStorage.removeItem('atlascope:selected-project')
      }
    }
    setDataSource(result.source)
    setNotice(result.warning ?? '프로젝트와 연결된 분석 기록을 삭제했습니다.')
    setError(undefined)
  }, [projects])

  const reload = useCallback(async () => {
    await loadProjects()
    const currentProjectId = selectedProjectRef.current
    if (currentProjectId) await loadSnapshot(currentProjectId)
  }, [loadProjects, loadSnapshot])

  const monitorAnalysis = useCallback(async (projectId: string, runId: string) => {
    if (monitoredRunsRef.current.get(projectId) === runId) return
    monitoredRunsRef.current.set(projectId, runId)
    if (selectedProjectRef.current === projectId) {
      setIsAnalyzing(true)
      setError(undefined)
    }

    let terminal = false
    let connectionFailures = 0
    try {
      while (mountedRef.current && monitoredRunsRef.current.get(projectId) === runId) {
        let progress: AnalysisProgress
        try {
          progress = await systemGraphApi.getAnalysisRun(runId)
          connectionFailures = 0
        } catch (cause) {
          if (cause instanceof ApiError && cause.status && cause.status < 500) {
            localStorage.removeItem(analysisRunStorageKey(projectId))
            if (selectedProjectRef.current === projectId) {
              setError('이어 보려던 분석 실행을 서버에서 찾지 못했습니다. 새 분석을 실행해 주세요.')
            }
            return
          }
          connectionFailures += 1
          if (selectedProjectRef.current === projectId) {
            setNotice('분석은 서버에서 계속 진행 중입니다. 연결이 복구되면 진행 상태를 자동으로 이어 봅니다.')
          }
          const reconnectDelay = Math.min(15_000, 1_000 * (2 ** Math.min(connectionFailures - 1, 4)))
          await new Promise((resolve) => window.setTimeout(resolve, reconnectDelay))
          continue
        }

        if (monitoredRunsRef.current.get(projectId) !== runId) break

        if (selectedProjectRef.current === projectId) {
          setAnalysisProgress(progress)
          setNotice(`분석 중 · ${progress.progress}% · ${progress.message ?? progress.stage ?? '구조를 해석하고 있습니다.'}`)
        }
        if (!['queued', 'running'].includes(progress.status)) {
          terminal = true
          localStorage.removeItem(analysisRunStorageKey(projectId))
          await loadProjects()
          if (selectedProjectRef.current === projectId) {
            if (['completed', 'partial', 'unsupported'].includes(progress.status)) {
              await loadSnapshot(projectId)
              setNotice(progress.status === 'completed'
                ? '최신 분석을 완료했습니다.'
                : progress.status === 'unsupported'
                  ? '현재 프로젝트 언어를 지원하는 분석기를 찾지 못했습니다.'
                  : '일부 진단과 함께 분석을 완료했습니다.')
            } else if (progress.status === 'cancelled') {
              setNotice('분석 실행을 취소했습니다. 이전 스냅샷은 그대로 사용할 수 있습니다.')
            } else {
              setError(progress.message ?? '분석을 완료하지 못했습니다.')
            }
          }
          break
        }
        await new Promise((resolve) => window.setTimeout(resolve, analysisPollDelay(progress)))
      }
    } finally {
      if (monitoredRunsRef.current.get(projectId) === runId) {
        monitoredRunsRef.current.delete(projectId)
      }
      if (mountedRef.current && selectedProjectRef.current === projectId) {
        setIsAnalyzing(false)
        if (terminal) setAnalysisProgress(undefined)
      }
    }
  }, [loadProjects, loadSnapshot])

  useEffect(() => {
    if (!selectedProjectId) {
      setIsAnalyzing(false)
      setAnalysisProgress(undefined)
      return
    }
    const runId = localStorage.getItem(analysisRunStorageKey(selectedProjectId))
    setIsAnalyzing(Boolean(runId))
    setAnalysisProgress(undefined)
    if (runId) void monitorAnalysis(selectedProjectId, runId)
  }, [monitorAnalysis, selectedProjectId])

  const startAnalysis = useCallback(async () => {
    if (!selectedProjectId || isAnalyzing) return
    const analysisProjectId = selectedProjectId
    setIsAnalyzing(true)
    setAnalysisProgress(undefined)
    setError(undefined)
    try {
      const result = await systemGraphApi.startAnalysis(analysisProjectId)
      setDataSource(result.source)
      setNotice(
        result.warning ??
          `분석 ${result.data.runId}을 시작했습니다. 완료되면 최신 스냅샷으로 갱신됩니다.`,
      )
      localStorage.setItem(analysisRunStorageKey(analysisProjectId), result.data.runId)
      void monitorAnalysis(analysisProjectId, result.data.runId)
    } catch (cause) {
      if (selectedProjectRef.current === analysisProjectId) {
        setError(cause instanceof Error ? cause.message : '분석을 시작하지 못했습니다.')
        setIsAnalyzing(false)
      }
    }
  }, [isAnalyzing, monitorAnalysis, selectedProjectId])

  const cancelAnalysis = useCallback(async () => {
    const projectId = selectedProjectRef.current
    if (!projectId) return
    const runId = analysisProgress?.id ?? localStorage.getItem(analysisRunStorageKey(projectId))
    if (!runId) return
    setError(undefined)
    try {
      const result = await systemGraphApi.cancelAnalysisRun(runId)
      monitoredRunsRef.current.delete(projectId)
      localStorage.removeItem(analysisRunStorageKey(projectId))
      setAnalysisProgress({
        id: result.runId,
        status: result.status,
        progress: analysisProgress?.progress ?? 0,
        message: '사용자 요청으로 분석을 중단했습니다.',
      })
      setIsAnalyzing(false)
      setNotice('분석 실행을 취소했습니다. 이전 스냅샷은 그대로 유지됩니다.')
      await loadProjects()
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '분석 실행을 취소하지 못했습니다.')
    }
  }, [analysisProgress, loadProjects])

  const retryAnalysis = useCallback(async (runId: string) => {
    const projectId = selectedProjectRef.current
    if (!projectId || isAnalyzing) return
    setIsAnalyzing(true)
    setAnalysisProgress(undefined)
    setError(undefined)
    try {
      const result = await systemGraphApi.retryAnalysisRun(runId)
      localStorage.setItem(analysisRunStorageKey(projectId), result.runId)
      setNotice(`분석 ${result.runId}을 다시 실행합니다.`)
      void monitorAnalysis(projectId, result.runId)
    } catch (cause) {
      setIsAnalyzing(false)
      setError(cause instanceof Error ? cause.message : '분석을 다시 실행하지 못했습니다.')
    }
  }, [isAnalyzing, monitorAnalysis])

  const value = useMemo<WorkspaceContextValue>(
    () => ({
      projects,
      plugins,
      selectedProjectId,
      snapshot,
      isLoading,
      isAnalyzing,
      analysisProgress,
      freshness,
      dataSource,
      notice,
      error,
      selectProject: setSelectedProjectId,
      createProject,
      deleteProject,
      reload,
      startAnalysis,
      cancelAnalysis,
      retryAnalysis,
      clearNotice: () => setNotice(undefined),
      clearError: () => setError(undefined),
    }),
    [
      analysisProgress,
      createProject,
      dataSource,
      deleteProject,
      error,
      freshness,
      isAnalyzing,
      isLoading,
      notice,
      projects,
      plugins,
      reload,
      selectedProjectId,
      snapshot,
      startAnalysis,
      cancelAnalysis,
      retryAnalysis,
    ],
  )

  return <WorkspaceContext.Provider value={value}>{children}</WorkspaceContext.Provider>
}

export function useWorkspace(): WorkspaceContextValue {
  const value = useContext(WorkspaceContext)
  if (!value) throw new Error('useWorkspace must be used within WorkspaceProvider')
  return value
}
