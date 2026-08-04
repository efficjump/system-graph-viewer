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
import { ApiError, systemGraphApi } from '../services/api'
import type {
  AnalyzerPlugin,
  Project,
  ProjectCreateInput,
  WorkspaceSnapshot,
} from '../types/domain'

interface WorkspaceContextValue {
  projects: Project[]
  plugins: AnalyzerPlugin[]
  selectedProjectId: string | null
  snapshot: WorkspaceSnapshot | null
  isLoading: boolean
  isAnalyzing: boolean
  dataSource: 'api' | 'demo'
  notice?: string
  error?: string
  selectProject: (projectId: string) => void
  createProject: (input: ProjectCreateInput) => Promise<Project>
  deleteProject: (projectId: string) => Promise<void>
  reload: () => Promise<void>
  startAnalysis: () => Promise<void>
  clearNotice: () => void
  clearError: () => void
}

const WorkspaceContext = createContext<WorkspaceContextValue | null>(null)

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
  const [dataSource, setDataSource] = useState<'api' | 'demo'>('api')
  const [notice, setNotice] = useState<string>()
  const [error, setError] = useState<string>()
  const snapshotRequestSequence = useRef(0)
  const selectedProjectRef = useRef(selectedProjectId)

  selectedProjectRef.current = selectedProjectId
  const snapshot = snapshotState?.projectId === selectedProjectId
    ? snapshotState.value
    : null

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

  const startAnalysis = useCallback(async () => {
    if (!selectedProjectId || isAnalyzing) return
    const analysisProjectId = selectedProjectId
    setIsAnalyzing(true)
    try {
      const result = await systemGraphApi.startAnalysis(analysisProjectId)
      setDataSource(result.source)
      setNotice(
        result.warning ??
          `분석 ${result.data.runId}을 시작했습니다. 완료되면 최신 스냅샷으로 갱신됩니다.`,
      )
      if (result.source === 'api') {
        let progress = await systemGraphApi.getAnalysisRun(result.data.runId)
        for (let attempt = 0; attempt < 90 && ['queued', 'running'].includes(progress.status); attempt += 1) {
          if (selectedProjectRef.current === analysisProjectId) {
            setNotice(`분석 중 · ${progress.progress}% · ${progress.message ?? progress.stage ?? '구조를 해석하고 있습니다.'}`)
          }
          await new Promise((resolve) => window.setTimeout(resolve, 750))
          progress = await systemGraphApi.getAnalysisRun(result.data.runId)
        }
        if (['completed', 'partial', 'unsupported'].includes(progress.status)) {
          await loadProjects()
          if (selectedProjectRef.current === analysisProjectId) {
            await loadSnapshot(analysisProjectId)
            setNotice(progress.status === 'completed'
              ? '최신 분석을 완료했습니다.'
              : progress.status === 'unsupported'
                ? '현재 프로젝트 언어를 지원하는 분석기를 찾지 못했습니다.'
                : '일부 진단과 함께 분석을 완료했습니다.')
          }
        } else if (progress.status === 'failed' && selectedProjectRef.current === analysisProjectId) {
          setError(progress.message ?? '분석을 완료하지 못했습니다.')
        }
      } else {
        await new Promise((resolve) => window.setTimeout(resolve, 700))
      }
    } catch (cause) {
      if (selectedProjectRef.current === analysisProjectId) {
        setError(cause instanceof Error ? cause.message : '분석을 시작하지 못했습니다.')
      }
    } finally {
      setIsAnalyzing(false)
    }
  }, [isAnalyzing, loadProjects, loadSnapshot, selectedProjectId])

  const value = useMemo<WorkspaceContextValue>(
    () => ({
      projects,
      plugins,
      selectedProjectId,
      snapshot,
      isLoading,
      isAnalyzing,
      dataSource,
      notice,
      error,
      selectProject: setSelectedProjectId,
      createProject,
      deleteProject,
      reload,
      startAnalysis,
      clearNotice: () => setNotice(undefined),
      clearError: () => setError(undefined),
    }),
    [
      createProject,
      dataSource,
      deleteProject,
      error,
      isAnalyzing,
      isLoading,
      notice,
      projects,
      plugins,
      reload,
      selectedProjectId,
      snapshot,
      startAnalysis,
    ],
  )

  return <WorkspaceContext.Provider value={value}>{children}</WorkspaceContext.Provider>
}

export function useWorkspace(): WorkspaceContextValue {
  const value = useContext(WorkspaceContext)
  if (!value) throw new Error('useWorkspace must be used within WorkspaceProvider')
  return value
}
