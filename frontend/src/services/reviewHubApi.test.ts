import { afterEach, describe, expect, it, vi } from 'vitest'
import { systemGraphApi } from './api'

afterEach(() => {
  vi.unstubAllGlobals()
})

function jsonResponse(payload: unknown): Response {
  return new Response(JSON.stringify(payload), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('review hub API', () => {
  it('normalizes backend evidence paths in runtime intelligence responses', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({
      projectId: 'project-1',
      snapshotId: 'snapshot-1',
      generatedAt: '2026-08-09T00:00:00Z',
      counts: { runtime_only: 1 },
      totalRelations: 1,
      returnedRelations: 1,
      truncated: false,
      coverageNote: 'local snapshot',
      relations: [{
        edgeId: 'edge-1',
        sourceNodeId: 'source-1',
        sourceLabel: 'OrderClient',
        targetNodeId: 'target-1',
        targetLabel: 'OrderEndpoint',
        kind: 'CALLS_API',
        status: 'runtime_only',
        observedCount: 2,
        producerCount: 1,
        confidence: 0.9,
        evidence: [{ relativePath: 'src/OrderClient.ts', startLine: 12 }],
      }],
    }))
    vi.stubGlobal('fetch', fetchMock)

    const report = await systemGraphApi.getRuntimeDivergence('project one')

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/projects/project%20one/runtime-divergence',
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(report.relations[0].evidence[0]).toMatchObject({
      id: 'edge-1:evidence:0',
      path: 'src/OrderClient.ts',
      startLine: 12,
    })
  })

  it('requests review routing for the selected nodes without altering their ids', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({
      projectId: 'project-1',
      requestedNodeIds: ['node:a', 'node:b'],
      owners: [],
      testCandidates: [],
      unmatchedEvidencePaths: [],
      unknownNodeIds: [],
      message: 'No local rule matched.',
    }))
    vi.stubGlobal('fetch', fetchMock)

    await systemGraphApi.getReviewRouting('project-1', { nodeIds: ['node:a', 'node:b'] })

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/projects/project-1/review-routing',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ nodeIds: ['node:a', 'node:b'] }),
      }),
    )
  })
})
