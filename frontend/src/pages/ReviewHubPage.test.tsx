// @vitest-environment jsdom

import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useWorkspace } from '../context/WorkspaceContext'
import { systemGraphApi } from '../services/api'
import type { WorkspaceSnapshot } from '../types/domain'
import type { FieldLineageReport, RuntimeDivergenceReport, SystemLandscape } from '../types/reviewHub'
import { ReviewHubPage } from './ReviewHubPage'

vi.mock('../context/WorkspaceContext', () => ({
  useWorkspace: vi.fn(),
}))

const snapshot: WorkspaceSnapshot = {
  project: {
    id: 'project-1',
    name: '주문 서비스',
    description: '주문 처리',
    sourcePath: '/local/order-service',
    stack: ['TypeScript'],
    status: 'completed',
    tags: [],
  },
  graph: {
    nodes: [{
      id: 'node-order',
      kind: 'SERVICE',
      label: 'OrderService',
      qualifiedName: 'app.OrderService',
      layer: 'Service',
      confidence: 0.95,
      evidence: [],
    }],
    edges: [],
    bounds: {
      displayedNodes: 1,
      totalNodes: 1,
      displayedEdges: 0,
      totalEdges: 0,
      maxDepth: 0,
      truncated: false,
    },
  },
  tables: [],
  tableRelations: [],
  flows: [],
  findings: [],
  analyses: [],
  coverage: [],
  diagnostics: [],
  generatedAt: '2026-08-09T00:00:00Z',
}

const billingSnapshot: WorkspaceSnapshot = {
  ...snapshot,
  project: {
    ...snapshot.project,
    id: 'project-2',
    name: '결제 서비스',
    description: '결제 처리',
    sourcePath: '/local/billing-service',
  },
  graph: {
    ...snapshot.graph,
    nodes: [{
      id: 'node-billing',
      kind: 'SERVICE',
      label: 'BillingService',
      qualifiedName: 'billing.BillingService',
      layer: 'Service',
      confidence: 0.94,
      evidence: [],
    }],
  },
  generatedAt: '2026-08-09T01:00:00Z',
}

const runtimeReport: RuntimeDivergenceReport = {
  projectId: 'project-1',
  snapshotId: 'snapshot-1',
  generatedAt: '2026-08-09T00:00:00Z',
  counts: { runtime_only: 1, static_only: 0, observed_static: 0 },
  totalRelations: 1,
  returnedRelations: 1,
  truncated: false,
  coverageNote: '최근 로컬 스냅샷을 기준으로 비교했습니다.',
  relations: [{
    edgeId: 'edge-order',
    sourceNodeId: 'node-order',
    sourceLabel: 'OrderService',
    targetNodeId: 'endpoint-order',
    targetLabel: 'OrderEndpoint',
    kind: 'CALLS_API',
    status: 'runtime_only',
    observedCount: 3,
    producerCount: 1,
    confidence: 0.92,
    evidence: [{ id: 'evidence-1', path: 'src/OrderService.ts', startLine: 24 }],
  }],
}

const lineageReport: FieldLineageReport = {
  projectId: 'project-1',
  snapshotId: 'snapshot-1',
  tableCount: 1,
  columnCount: 1,
  sensitiveColumnCount: 1,
  exactColumnEvidenceCount: 1,
  limitation: '컬럼 근거가 없으면 테이블 연결에서 확장한 후보를 표시합니다.',
  columns: [{
    tableId: 'orders',
    tableName: 'public.orders',
    columnName: 'customer_email',
    dataType: 'varchar',
    sensitive: true,
    basis: 'column-evidence',
    endpointNodeIds: ['endpoint-order'],
    endpointLabels: ['주문 조회'],
    flowIds: [],
    flowNames: ['주문 상세'],
    operations: ['READ'],
    evidence: [{ id: 'evidence-2', path: 'src/OrderRepository.ts', startLine: 18 }],
  }],
}

const emptyLandscape: SystemLandscape = {
  projects: [],
  connections: [],
  exactConnections: 0,
  candidateConnections: 0,
  message: '분석된 다른 프로젝트가 없습니다.',
}

function renderPage() {
  return render(<MemoryRouter initialEntries={['/review']}><ReviewHubPage /></MemoryRouter>)
}

function workspaceValue(
  activeSnapshot: WorkspaceSnapshot,
  selectProject = vi.fn(),
): ReturnType<typeof useWorkspace> {
  return {
    projects: [snapshot.project, billingSnapshot.project],
    snapshot: activeSnapshot,
    selectedProjectId: activeSnapshot.project.id,
    selectProject,
    dataSource: 'api',
    isLoading: false,
    error: undefined,
    reload: vi.fn(),
  } as unknown as ReturnType<typeof useWorkspace>
}

beforeEach(() => {
  window.localStorage.clear()
  window.sessionStorage.clear()
  vi.mocked(useWorkspace).mockReturnValue(workspaceValue(snapshot))
  vi.spyOn(systemGraphApi, 'getRuntimeDivergence').mockResolvedValue(runtimeReport)
  vi.spyOn(systemGraphApi, 'getSystemLandscape').mockResolvedValue(emptyLandscape)
  vi.spyOn(systemGraphApi, 'getFieldLineage').mockResolvedValue(lineageReport)
  vi.spyOn(systemGraphApi, 'getReviewRouting').mockResolvedValue({
    projectId: 'project-1',
    requestedNodeIds: ['node-order'],
    owners: [{ owner: '@orders-team', evidencePaths: ['src/OrderService.ts'] }],
    testCandidates: [],
    unmatchedEvidencePaths: [],
    unknownNodeIds: [],
    message: '로컬 소유 규칙에서 담당 후보를 찾았습니다.',
  })
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('ReviewHubPage workflows', () => {
  it('keeps successful reports visible when one intelligence request fails', async () => {
    vi.mocked(systemGraphApi.getSystemLandscape).mockRejectedValue(new Error('landscape unavailable'))

    renderPage()

    expect(await screen.findByText('public.orders.customer_email')).toBeTruthy()
    expect(screen.getAllByText('OrderService').length).toBeGreaterThan(0)
    expect(screen.getByText(/프로젝트 연결을 불러오지 못했습니다/)).toBeTruthy()
    expect(screen.getByRole('link', { name: /src\/OrderService.ts:24/ }).getAttribute('href'))
      .toBe('/workspace?file=src%2FOrderService.ts&line=24')
  })

  it('routes the selected graph node to owner and test discovery', async () => {
    const user = userEvent.setup()
    renderPage()

    const checkbox = await screen.findByRole('checkbox', { name: /OrderService/ })
    await user.click(checkbox)
    await user.click(screen.getByRole('button', { name: '담당자와 테스트 찾기' }))

    await waitFor(() => expect(systemGraphApi.getReviewRouting).toHaveBeenCalledWith(
      'project-1',
      { nodeIds: ['node-order'] },
    ))
    expect(await screen.findByText('@orders-team')).toBeTruthy()
  })

  it('clears the previous review scope on an ordinary project switch', async () => {
    const user = userEvent.setup()
    const view = renderPage()

    await user.click(await screen.findByRole('checkbox', { name: /OrderService/ }))
    await user.click(screen.getByRole('button', { name: '담당자와 테스트 찾기' }))
    expect(await screen.findByText('@orders-team')).toBeTruthy()
    await user.type(screen.getByLabelText('조사 이름'), '주문 검토')
    await user.type(screen.getByLabelText('메모'), '주문 노드 범위')

    vi.mocked(useWorkspace).mockReturnValue(workspaceValue(billingSnapshot))
    vi.mocked(systemGraphApi.getReviewRouting).mockResolvedValue({
      projectId: 'project-2',
      requestedNodeIds: ['node-billing'],
      owners: [{ owner: '@billing-team', evidencePaths: ['src/BillingService.ts'] }],
      testCandidates: [],
      unmatchedEvidencePaths: [],
      unknownNodeIds: [],
      message: '결제 담당 후보를 찾았습니다.',
    })
    view.rerender(<MemoryRouter initialEntries={['/review']}><ReviewHubPage /></MemoryRouter>)

    await waitFor(() => expect(screen.getByText('0개 선택')).toBeTruthy())
    expect((screen.getByLabelText('조사 이름') as HTMLInputElement).value).toBe('')
    expect((screen.getByLabelText('메모') as HTMLTextAreaElement).value).toBe('')
    expect(screen.queryByText('@orders-team')).toBeNull()
    expect((screen.getByRole('button', { name: '담당자와 테스트 찾기' }) as HTMLButtonElement).disabled).toBe(true)

    await user.click(await screen.findByRole('checkbox', { name: /BillingService/ }))
    await user.click(screen.getByRole('button', { name: '담당자와 테스트 찾기' }))
    await waitFor(() => expect(systemGraphApi.getReviewRouting).toHaveBeenLastCalledWith(
      'project-2',
      { nodeIds: ['node-billing'] },
    ))
    expect(await screen.findByText('@billing-team')).toBeTruthy()

    await user.type(screen.getByLabelText('조사 이름'), '결제 검토')
    await user.click(screen.getByRole('button', { name: '현재 조사 저장' }))
    const saved = JSON.parse(window.localStorage.getItem('atlascope:review-investigations:v1') ?? '[]') as Array<{
      projectId: string
      selectedNodeIds: string[]
    }>
    expect(saved[0]).toMatchObject({
      projectId: 'project-2',
      selectedNodeIds: ['node-billing'],
    })
    expect(saved[0].selectedNodeIds).not.toContain('node-order')
  })

  it('restores only node ids present in the target snapshot for a pending saved investigation', async () => {
    const user = userEvent.setup()
    const selectProject = vi.fn()
    window.localStorage.setItem('atlascope:review-investigations:v1', JSON.stringify([{
      id: 'billing-investigation',
      title: '결제 경로 재검토',
      projectId: 'project-2',
      projectName: '결제 서비스',
      selectedNodeIds: ['node-billing', 'node-removed'],
      notes: '현재 스냅샷 기준으로 다시 확인',
      url: 'http://localhost/review',
      savedAt: '2026-08-09T00:00:00.000Z',
    }]))
    vi.mocked(useWorkspace).mockReturnValue(workspaceValue(snapshot, selectProject))
    const view = renderPage()

    const savedInvestigationTitle = await screen.findByText('결제 경로 재검토')
    await user.click(savedInvestigationTitle.closest('button')!)
    await waitFor(() => expect(selectProject).toHaveBeenCalledWith('project-2'))

    vi.mocked(useWorkspace).mockReturnValue(workspaceValue(billingSnapshot, selectProject))
    vi.mocked(systemGraphApi.getReviewRouting).mockResolvedValue({
      projectId: 'project-2',
      requestedNodeIds: ['node-billing'],
      owners: [],
      testCandidates: [],
      unmatchedEvidencePaths: [],
      unknownNodeIds: [],
      message: '복원된 범위를 확인했습니다.',
    })
    view.rerender(<MemoryRouter initialEntries={['/review']}><ReviewHubPage /></MemoryRouter>)

    await waitFor(() => expect(screen.getByText('1개 선택')).toBeTruthy())
    expect(screen.getByRole('button', { name: 'BillingService 선택 해제' })).toBeTruthy()
    expect(screen.queryByText('node-removed')).toBeNull()
    expect((screen.getByLabelText('조사 이름') as HTMLInputElement).value).toBe('결제 경로 재검토')
    expect((screen.getByLabelText('메모') as HTMLTextAreaElement).value).toBe('현재 스냅샷 기준으로 다시 확인')
    expect(screen.getByText(/현재 분석에 없는 구성 요소 1개는 제외했습니다/)).toBeTruthy()
    expect(window.sessionStorage.getItem('atlascope:pending-review-investigation')).toBeNull()

    await user.click(screen.getByRole('button', { name: '담당자와 테스트 찾기' }))
    await waitFor(() => expect(systemGraphApi.getReviewRouting).toHaveBeenLastCalledWith(
      'project-2',
      { nodeIds: ['node-billing'] },
    ))
  })

  it('saves an investigation locally and can undo its deletion', async () => {
    const user = userEvent.setup()
    renderPage()

    await user.type(screen.getByLabelText('조사 이름'), '주문 배포 전 확인')
    await user.type(screen.getByLabelText('메모'), '실행 전용 관계를 확인합니다.')
    await user.click(screen.getByRole('button', { name: '현재 조사 저장' }))

    expect(await screen.findByText('주문 배포 전 확인')).toBeTruthy()
    expect(window.localStorage.getItem('atlascope:review-investigations:v1')).toContain('주문 배포 전 확인')

    await user.click(screen.getByRole('button', { name: '주문 배포 전 확인 삭제' }))
    expect(screen.queryByText('주문 배포 전 확인')).toBeNull()
    await user.click(screen.getByRole('button', { name: '되돌리기' }))

    expect(await screen.findByText('주문 배포 전 확인')).toBeTruthy()
  })
})
