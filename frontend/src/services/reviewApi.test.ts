import { afterEach, describe, expect, it, vi } from 'vitest'
import { systemGraphApi } from './api'

afterEach(() => {
  vi.unstubAllGlobals()
})

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('review API contracts', () => {
  it('normalizes backend relation evidence into workspace evidence links', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({
      projectId: 'project-1',
      relations: [{
        relationId: 'relation-1',
        sourceNodeId: 'source',
        targetNodeId: 'target',
        kind: 'calls',
        derivation: 'INFERRED',
        confidence: 0.8,
        decision: 'default',
        storedDecision: 'default',
        evidence: [{
          relativePath: 'src/OrderService.java',
          startLine: 42,
          detector: 'java-source',
        }],
      }],
    })))

    const response = await systemGraphApi.getRelationReviews('project-1')

    expect(response.relations[0]?.evidence[0]).toMatchObject({
      id: 'relation-1:evidence:0',
      path: 'src/OrderService.java',
      startLine: 42,
    })
  })

  it('sends finding expiry and suppression as an explicit patch', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({
      findingId: 'finding/1',
      status: 'suppressed',
      effectiveStatus: 'suppressed',
      expiresAt: '2026-08-16T12:00:00.000Z',
    }))
    vi.stubGlobal('fetch', fetchMock)

    await systemGraphApi.updateFindingReview('project 1', 'finding/1', {
      status: 'suppressed',
      note: '합의된 예외',
      expiresAt: '2026-08-16T12:00:00.000Z',
    })

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/projects/project%201/findings/finding%2F1',
      expect.objectContaining({
        method: 'PATCH',
        body: JSON.stringify({
          status: 'suppressed',
          note: '합의된 예외',
          expiresAt: '2026-08-16T12:00:00.000Z',
        }),
      }),
    )
  })
})
