import { describe, expect, it } from 'vitest'
import { buildFocusedGraph, matchesGraphQuery } from './graphFocus'
import type { SystemEdge, SystemNode } from '../types/domain'

const nodes: SystemNode[] = [
  node('endpoint', 'GET /users', 'ENDPOINT', 'API'),
  node('controller', 'createUser', 'METHOD', 'Application'),
  node('service', 'createUser', 'METHOD', 'Application'),
  node('sql', 'insertUser', 'SQL_STATEMENT', 'SQL'),
  node('table', 'users', 'TABLE', 'Database'),
  node('unrelated', 'health', 'METHOD', 'Application'),
]

const edges: SystemEdge[] = [
  edge('endpoint-controller', 'endpoint', 'controller'),
  edge('controller-service', 'controller', 'service'),
  edge('service-sql', 'service', 'sql'),
  edge('sql-table', 'sql', 'table'),
]

describe('graphFocus', () => {
  it('matches qualified names, metadata, and evidence with normalized multi-term queries', () => {
    const candidate: SystemNode = {
      ...node('method', 'createUser', 'METHOD', 'Application'),
      qualifiedName: 'sample.UserService#createUser(CreateUserRequest)',
      metadata: { module: 'account-service', signature: 'createUser(CreateUserRequest)' },
      evidence: [{ id: 'evidence', path: 'src/UserService.java', excerpt: 'return mapper.insertUser(request);' }],
    }

    expect(matchesGraphQuery(candidate, 'CREATEUSER account-service')).toBe(true)
    expect(matchesGraphQuery(candidate, 'insertUser UserService')).toBe(true)
    expect(matchesGraphQuery(candidate, 'deleteUser')).toBe(false)
  })

  it('keeps a searched logic connected from its upstream endpoint to downstream table', () => {
    const focused = buildFocusedGraph({
      nodes,
      edges,
      matchedNodeIds: ['service'],
      maxDepth: 6,
      maxNodes: 20,
    })

    expect(focused.nodes.map((item) => item.id)).toEqual([
      'endpoint', 'controller', 'service', 'sql', 'table',
    ])
    expect(focused.edges).toHaveLength(4)
    expect(focused.truncated).toBe(false)
  })

  it('reports truncation instead of silently dropping connected nodes at the budget', () => {
    const focused = buildFocusedGraph({
      nodes,
      edges,
      matchedNodeIds: ['service'],
      maxDepth: 6,
      maxNodes: 3,
    })

    expect(focused.nodes).toHaveLength(3)
    expect(focused.truncated).toBe(true)
  })
})

function node(id: string, label: string, kind: string, layer: string): SystemNode {
  return { id, label, kind, layer, confidence: 1 }
}

function edge(id: string, source: string, target: string): SystemEdge {
  return {
    id,
    source,
    target,
    kind: 'CALLS',
    derivation: 'STATIC',
    confidence: 1,
    evidence: [],
  }
}
