import { demoProjects, demoSnapshot } from '../data/demo'
import type {
  AssistantAnswer,
  AssistantQuestionInput,
  AssistantStatus,
  AnalyzerPlugin,
  DataEnvelope,
  Derivation,
  FlowExplanation,
  FlowSearchResponse,
  GeneratedQuery,
  GraphQueryResult,
  Project,
  ProjectCreateInput,
  QueryGenerationInput,
  RuntimeEvidenceBatch,
  RuntimeIngestResult,
  SourceBrowserRoot,
  SourceDirectoryListing,
  WorkspaceFileContent,
  WorkspaceFileEntry,
  WorkspaceSnapshot,
} from '../types/domain'

const API_BASE = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.replace(/\/$/, '') || '/api'
const DEFAULT_REQUEST_TIMEOUT_MS = 8_000
const ASSISTANT_STATUS_TIMEOUT_MS = configuredTimeout(
  import.meta.env.VITE_ASSISTANT_STATUS_TIMEOUT_MS as string | undefined,
  35_000,
)

function configuredTimeout(value: string | undefined, fallback: number): number {
  if (!value) return fallback
  const parsed = Number(value)
  return Number.isFinite(parsed) && parsed >= 1_000 && parsed <= 300_000
    ? Math.trunc(parsed)
    : fallback
}

export interface ApiResult<T> {
  data: T
  source: 'api' | 'demo'
  warning?: string
}

export interface AnalysisProgress {
  id: string
  status: string
  progress: number
  stage?: string
  message?: string
  snapshotId?: string
}

export interface GraphQueryOptions {
  query?: string
  layers?: string[]
  derivation?: Derivation | 'ALL'
  minimumConfidence?: number
  depth?: number
  limit?: number
  rootId?: string
  direction?: 'AUTO' | 'BOTH' | 'UPSTREAM' | 'DOWNSTREAM'
  relationScope?: 'FLOW' | 'STRUCTURE' | 'ALL'
}

export class ApiError extends Error {
  constructor(
    message: string,
    readonly status?: number,
  ) {
    super(message)
  }
}

async function request<T>(
  path: string,
  init?: RequestInit,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
): Promise<T> {
  const timeoutSignal = AbortSignal.timeout(timeoutMs)
  const response = await fetch(`${API_BASE}${path}`, {
    ...init,
    headers: {
      Accept: 'application/json',
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...init?.headers,
    },
    signal: init?.signal
      ? AbortSignal.any([init.signal, timeoutSignal])
      : timeoutSignal,
  })

  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { detail?: unknown } | null
    const detail = typeof problem?.detail === 'string'
      ? problem.detail
      : 'API 요청에 실패했습니다.'
    throw new ApiError(`${detail} (${response.status})`, response.status)
  }

  if (response.status === 204) return undefined as T
  return response.json() as Promise<T>
}

function unwrap<T>(payload: T | DataEnvelope<T>): T {
  return typeof payload === 'object' && payload !== null && 'data' in payload
    ? (payload as DataEnvelope<T>).data
    : (payload as T)
}

function loadLocalProjects(): Project[] {
  try {
    const value = localStorage.getItem('atlascope:demo-projects')
    return value ? (JSON.parse(value) as Project[]) : []
  } catch {
    return []
  }
}

function fallbackReason(error: unknown): string {
  if (error instanceof DOMException && error.name === 'TimeoutError') {
    return 'API 응답 시간이 초과되어 데모 스냅샷을 표시합니다.'
  }
  if (error instanceof ApiError) {
    return `${error.message} 데모 스냅샷을 표시합니다.`
  }
  return '분석 API에 연결할 수 없어 데모 스냅샷을 표시합니다.'
}

function canUseOfflineDemo(error: unknown): boolean {
  return error instanceof TypeError
    || (error instanceof DOMException && error.name === 'TimeoutError')
}

export const systemGraphApi = {
  async listPlugins(): Promise<AnalyzerPlugin[]> {
    const payload = await request<AnalyzerPlugin[] | DataEnvelope<AnalyzerPlugin[]>>('/plugins')
    return unwrap(payload)
  },

  async listProjects(): Promise<ApiResult<Project[]>> {
    try {
      const payload = await request<Project[] | DataEnvelope<Project[]>>('/projects')
      return { data: unwrap(payload), source: 'api' }
    } catch (error) {
      if (!canUseOfflineDemo(error)) throw error
      return {
        data: [...loadLocalProjects(), ...demoProjects],
        source: 'demo',
        warning: fallbackReason(error),
      }
    }
  },

  async getProject(projectId: string): Promise<Project> {
    const payload = await request<Project | DataEnvelope<Project>>(
      `/projects/${encodeURIComponent(projectId)}`,
    )
    return unwrap(payload)
  },

  async getSnapshot(projectId: string): Promise<ApiResult<WorkspaceSnapshot>> {
    try {
      const payload = await request<WorkspaceSnapshot | DataEnvelope<WorkspaceSnapshot>>(
        `/projects/${encodeURIComponent(projectId)}/snapshot`,
      )
      return { data: unwrap(payload), source: 'api' }
    } catch (error) {
      if (!canUseOfflineDemo(error)) throw error
      const project = [...loadLocalProjects(), ...demoProjects].find((item) => item.id === projectId)
      return {
        data: {
          ...demoSnapshot,
          project: project ?? demoSnapshot.project,
        },
        source: 'demo',
        warning: fallbackReason(error),
      }
    }
  },

  async getGraph(
    projectId: string,
    options: GraphQueryOptions = {},
    signal?: AbortSignal,
  ): Promise<GraphQueryResult> {
    const parameters = new URLSearchParams()
    if (options.query?.trim()) parameters.set('query', options.query.trim())
    if (options.layers?.length) parameters.set('layers', options.layers.join(','))
    if (options.derivation && options.derivation !== 'ALL') {
      parameters.set('derivation', options.derivation)
    }
    if (options.minimumConfidence) {
      parameters.set('minimumConfidence', String(options.minimumConfidence))
    }
    if (options.depth) parameters.set('depth', String(options.depth))
    if (options.limit) parameters.set('limit', String(options.limit))
    if (options.rootId) parameters.set('rootId', options.rootId)
    if (options.direction) parameters.set('direction', options.direction)
    if (options.relationScope) parameters.set('relationScope', options.relationScope)
    const suffix = parameters.size ? `?${parameters.toString()}` : ''
    const payload = await request<GraphQueryResult | DataEnvelope<GraphQueryResult>>(
      `/projects/${encodeURIComponent(projectId)}/graph${suffix}`,
      { signal },
      20_000,
    )
    return unwrap(payload)
  },

  async createProject(input: ProjectCreateInput): Promise<ApiResult<Project>> {
    try {
      const payload = await request<Project | DataEnvelope<Project>>('/projects', {
        method: 'POST',
        body: JSON.stringify(input),
      })
      return { data: unwrap(payload), source: 'api' }
    } catch (error) {
      if (!canUseOfflineDemo(error)) throw error
      const project: Project = {
        id: `local-${crypto.randomUUID()}`,
        name: input.name,
        description: input.description || '로컬 분석 프로젝트',
        sourcePath: input.sourcePath || input.sourceRelativePath || 'selected-source',
        stack: input.stack,
        status: 'not_analyzed',
        tags: ['local'],
      }
      const current = loadLocalProjects()
      localStorage.setItem('atlascope:demo-projects', JSON.stringify([project, ...current]))
      return { data: project, source: 'demo', warning: fallbackReason(error) }
    }
  },

  async deleteProject(projectId: string): Promise<ApiResult<void>> {
    try {
      await request<void>(`/projects/${encodeURIComponent(projectId)}`, {
        method: 'DELETE',
      })
      return { data: undefined, source: 'api' }
    } catch (error) {
      if (!canUseOfflineDemo(error)) throw error
      const remaining = loadLocalProjects().filter((project) => project.id !== projectId)
      localStorage.setItem('atlascope:demo-projects', JSON.stringify(remaining))
      return {
        data: undefined,
        source: 'demo',
        warning: fallbackReason(error),
      }
    }
  },

  async listSourceRoots(): Promise<SourceBrowserRoot[]> {
    const payload = await request<SourceBrowserRoot[] | DataEnvelope<SourceBrowserRoot[]>>(
      '/source-browser/roots',
    )
    return unwrap(payload)
  },

  async browseSourceDirectory(rootId: string, path = ''): Promise<SourceDirectoryListing> {
    const payload = await request<SourceDirectoryListing | DataEnvelope<SourceDirectoryListing>>(
      `/source-browser/directories?rootId=${encodeURIComponent(rootId)}&path=${encodeURIComponent(path)}`,
    )
    return unwrap(payload)
  },

  async startAnalysis(projectId: string): Promise<ApiResult<{ runId: string; status: string }>> {
    try {
      const payload = await request<{ runId: string; status: string }>(
        `/projects/${encodeURIComponent(projectId)}/analyses`,
        { method: 'POST', body: JSON.stringify({ mode: 'incremental' }) },
      )
      return { data: payload, source: 'api' }
    } catch (error) {
      if (!canUseOfflineDemo(error)) throw error
      return {
        data: { runId: `demo-${crypto.randomUUID()}`, status: 'queued' },
        source: 'demo',
        warning: fallbackReason(error),
      }
    }
  },

  async getAnalysisRun(runId: string): Promise<AnalysisProgress> {
    return request<AnalysisProgress>(`/analysis-runs/${encodeURIComponent(runId)}`)
  },

  async ingestRuntimeEvidence(
    projectId: string,
    batch: RuntimeEvidenceBatch,
  ): Promise<RuntimeIngestResult> {
    return request<RuntimeIngestResult>(
      `/projects/${encodeURIComponent(projectId)}/runtime-evidence`,
      { method: 'POST', body: JSON.stringify(batch) },
      20_000,
    )
  },

  async listWorkspaceFiles(projectId: string, path = ''): Promise<WorkspaceFileEntry[]> {
    const payload = await request<WorkspaceFileEntry[] | DataEnvelope<WorkspaceFileEntry[]>>(
      `/projects/${encodeURIComponent(projectId)}/workspace/files?path=${encodeURIComponent(path)}`,
    )
    return unwrap(payload)
  },

  async getWorkspaceFile(
    projectId: string,
    path: string,
    signal?: AbortSignal,
  ): Promise<WorkspaceFileContent> {
    const payload = await request<WorkspaceFileContent | DataEnvelope<WorkspaceFileContent>>(
      `/projects/${encodeURIComponent(projectId)}/workspace/content?path=${encodeURIComponent(path)}`,
      { signal },
      20_000,
    )
    return unwrap(payload)
  },

  async getAssistantStatus(signal?: AbortSignal): Promise<AssistantStatus> {
    const payload = await request<AssistantStatus | DataEnvelope<AssistantStatus>>(
      '/assistant/status',
      { signal },
      ASSISTANT_STATUS_TIMEOUT_MS,
    )
    return unwrap(payload)
  },

  async askAssistant(
    projectId: string,
    input: AssistantQuestionInput,
    signal?: AbortSignal,
  ): Promise<AssistantAnswer> {
    const payload = await request<AssistantAnswer | DataEnvelope<AssistantAnswer>>(
      `/projects/${encodeURIComponent(projectId)}/assistant/questions`,
      {
        method: 'POST',
        body: JSON.stringify(input),
        signal,
      },
      120_000,
    )
    return unwrap(payload)
  },

  async generateQuery(
    projectId: string,
    input: QueryGenerationInput,
    signal?: AbortSignal,
  ): Promise<GeneratedQuery> {
    const payload = await request<GeneratedQuery | DataEnvelope<GeneratedQuery>>(
      `/projects/${encodeURIComponent(projectId)}/queries/generate`,
      {
        method: 'POST',
        body: JSON.stringify(input),
        signal,
      },
      150_000,
    )
    return unwrap(payload)
  },

  async searchFlows(
    projectId: string,
    query: string,
    signal?: AbortSignal,
  ): Promise<FlowSearchResponse> {
    const payload = await request<FlowSearchResponse | DataEnvelope<FlowSearchResponse>>(
      `/projects/${encodeURIComponent(projectId)}/flows/search`,
      {
        method: 'POST',
        body: JSON.stringify({ query, language: 'ko' }),
        signal,
      },
      150_000,
    )
    return unwrap(payload)
  },

  async explainFlow(
    projectId: string,
    flowId: string,
    signal?: AbortSignal,
  ): Promise<FlowExplanation> {
    const payload = await request<FlowExplanation | DataEnvelope<FlowExplanation>>(
      `/projects/${encodeURIComponent(projectId)}/flows/explanation`,
      {
        method: 'POST',
        body: JSON.stringify({ flowId, language: 'ko' }),
        signal,
      },
      150_000,
    )
    return unwrap(payload)
  },
}
