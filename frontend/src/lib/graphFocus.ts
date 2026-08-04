import type { SystemEdge, SystemNode } from '../types/domain'

export interface FocusedGraph {
  nodes: SystemNode[]
  edges: SystemEdge[]
  matchedNodeIds: string[]
  truncated: boolean
}

export function matchesGraphQuery(node: SystemNode, query: string): boolean {
  const terms = normalize(query).split(/\s+/).filter(Boolean)
  if (!terms.length) return true
  const metadata = node.metadata
    ? Object.entries(node.metadata).flatMap(([key, value]) => [key, String(value ?? '')])
    : []
  const evidence = (node.evidence ?? []).flatMap((item) => [
    item.path,
    item.excerpt ?? '',
    item.detector ?? '',
  ])
  const searchable = normalize([
    node.label,
    node.qualifiedName ?? '',
    node.kind,
    node.layer ?? '',
    node.packageName ?? '',
    node.description ?? '',
    ...metadata,
    ...evidence,
  ].join(' '))
  return terms.every((term) => searchable.includes(term))
}

export function buildFocusedGraph({
  nodes,
  edges,
  matchedNodeIds,
  maxDepth,
  maxNodes,
}: {
  nodes: SystemNode[]
  edges: SystemEdge[]
  matchedNodeIds: string[]
  maxDepth: number
  maxNodes: number
}): FocusedGraph {
  const nodeIndex = new Map(nodes.map((node) => [node.id, node]))
  const validMatches = matchedNodeIds.filter((id) => nodeIndex.has(id))
  const boundedMatches = validMatches.slice(0, Math.max(1, maxNodes))
  const included = new Set(boundedMatches)
  const incoming = new Map<string, SystemEdge[]>()
  const outgoing = new Map<string, SystemEdge[]>()

  edges.forEach((edge) => {
    if (!nodeIndex.has(edge.source) || !nodeIndex.has(edge.target)) return
    const incomingEdges = incoming.get(edge.target) ?? []
    incomingEdges.push(edge)
    incoming.set(edge.target, incomingEdges)
    const outgoingEdges = outgoing.get(edge.source) ?? []
    outgoingEdges.push(edge)
    outgoing.set(edge.source, outgoingEdges)
  })

  type Direction = 'upstream' | 'downstream'
  const queue: Array<{ id: string; depth: number; direction: Direction }> = []
  boundedMatches.forEach((id) => {
    queue.push({ id, depth: 0, direction: 'upstream' })
    queue.push({ id, depth: 0, direction: 'downstream' })
  })
  const visited = new Set<string>()
  let truncated = validMatches.length > boundedMatches.length

  while (queue.length) {
    const current = queue.shift()!
    const visitKey = `${current.direction}:${current.id}`
    if (visited.has(visitKey)) continue
    visited.add(visitKey)
    if (current.depth >= Math.max(1, maxDepth)) {
      const remaining = current.direction === 'upstream'
        ? incoming.get(current.id)
        : outgoing.get(current.id)
      if (remaining?.length) truncated = true
      continue
    }

    const currentNode = nodeIndex.get(current.id)
    if (current.direction === 'downstream' && currentNode && isDownstreamBoundary(currentNode)) {
      continue
    }
    const connectedEdges = current.direction === 'upstream'
      ? incoming.get(current.id) ?? []
      : outgoing.get(current.id) ?? []
    for (const edge of connectedEdges) {
      const nextId = current.direction === 'upstream' ? edge.source : edge.target
      if (!included.has(nextId)) {
        if (included.size >= Math.max(1, maxNodes)) {
          truncated = true
          continue
        }
        included.add(nextId)
      }
      queue.push({
        id: nextId,
        depth: current.depth + 1,
        direction: current.direction,
      })
    }
  }

  return {
    nodes: nodes.filter((node) => included.has(node.id)),
    edges: edges.filter((edge) => included.has(edge.source) && included.has(edge.target)),
    matchedNodeIds: boundedMatches,
    truncated,
  }
}

function isDownstreamBoundary(node: SystemNode): boolean {
  const layer = normalize(node.layer ?? '')
  const kind = normalize(node.kind)
  return ['database', 'external', 'messaging'].includes(layer)
    || kind.includes('table')
    || kind.includes('column')
    || kind.includes('external')
    || kind.includes('topic')
}

function normalize(value: string): string {
  return value.normalize('NFKC').toLocaleLowerCase()
}
