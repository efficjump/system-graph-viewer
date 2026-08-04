import cytoscape, { type Core, type ElementDefinition, type StylesheetJson } from 'cytoscape'
import { Focus, Minus, Plus } from 'lucide-react'
import { useEffect, useMemo, useRef } from 'react'
import type { SystemEdge, SystemNode } from '../types/domain'
import { IconButton } from './ui'

const layerColors: Record<string, string> = {
  client: '#476a8a',
  api: '#294663',
  application: '#16756f',
  persistence: '#8d6c42',
  sql: '#bd654e',
  database: '#564b82',
  external: '#a34f58',
  messaging: '#47725f',
}
const EMPTY_NODE_IDS: string[] = []

function nodeColor(node: SystemNode): string {
  return layerColors[node.layer?.toLowerCase() ?? ''] ?? '#68717a'
}

export function GraphCanvas({
  nodes,
  edges,
  selectedNodeId,
  onSelectNode,
  className = '',
  variant = 'system',
  highlightedNodeIds = EMPTY_NODE_IDS,
}: {
  nodes: SystemNode[]
  edges: SystemEdge[]
  selectedNodeId?: string
  onSelectNode?: (nodeId: string) => void
  className?: string
  variant?: 'system' | 'erd'
  highlightedNodeIds?: string[]
}) {
  const containerRef = useRef<HTMLDivElement>(null)
  const cyRef = useRef<Core>()
  const previousSelectedNodeRef = useRef<string>()
  const elements = useMemo<ElementDefinition[]>(() => {
    const highlightedIds = new Set(highlightedNodeIds)
    const nodeIds = new Set(nodes.map((node) => node.id))
    return [
      ...nodes.map((node) => {
        const metadataLabel = node.metadata?.graphLabel
        const label = node.presentation?.graphLabel
          ?? (typeof metadataLabel === 'string' ? metadataLabel : node.label)
        const lineCount = label.split('\n').length
        return {
          classes: highlightedIds.has(node.id) ? 'is-search-match' : undefined,
          data: {
            id: node.id,
            label,
            kind: node.kind,
            layer: node.layer ?? 'Other',
            color: nodeColor(node),
            width: variant === 'erd' ? 230 : 54,
            height: variant === 'erd' ? Math.max(88, 42 + lineCount * 17) : 54,
          },
        }
      }),
      ...edges
        .filter((edge) => nodeIds.has(edge.source) && nodeIds.has(edge.target))
        .map((edge) => ({
        classes: edge.source === edge.target ? 'is-self-loop' : undefined,
        data: {
          id: edge.id,
          source: edge.source,
          target: edge.target,
          label: edge.label ?? edge.kind,
          derivation: edge.derivation,
          relationKind: edge.kind,
          confidence: edge.confidence,
        },
      })),
    ]
  }, [edges, highlightedNodeIds, nodes, variant])

  const styles = useMemo<StylesheetJson>(() => {
    const nodeStyle = variant === 'erd'
      ? {
          width: 'data(width)',
          height: 'data(height)',
          shape: 'roundrectangle' as const,
          'background-color': '#fffefb',
          'border-width': 2,
          'border-color': '#6f6395',
          label: 'data(label)',
          color: '#27313a',
          'font-size': 11,
          'font-family': 'Inter, Pretendard, sans-serif',
          'font-weight': 500,
          'text-valign': 'center' as const,
          'text-halign': 'center' as const,
          'text-justification': 'left' as const,
          'text-wrap': 'wrap' as const,
          'text-max-width': '198px',
          'line-height': 1.45,
          'overlay-opacity': 0,
        }
      : {
          width: 54,
          height: 54,
          'background-color': 'data(color)',
          'border-width': 4,
          'border-color': '#ffffff',
          'border-opacity': 0.9,
          label: 'data(label)',
          color: '#27313a',
          'font-size': 11,
          'font-family': 'Inter, Pretendard, sans-serif',
          'font-weight': 600,
          'text-valign': 'bottom' as const,
          'text-margin-y': 9,
          'text-wrap': 'wrap' as const,
          'text-max-width': '138px',
          'line-height': 1.25,
          'text-background-color': '#f8f7f3',
          'text-background-opacity': 0.82,
          'text-background-padding': '2px',
          'overlay-opacity': 0,
        }

    return [
      {
        selector: 'node',
        style: nodeStyle,
      },
      {
        selector: 'node.is-search-match',
        style: {
          'background-color': variant === 'erd' ? '#e4f3ef' : '#138078',
          'border-color': '#138078',
          'border-width': variant === 'erd' ? 4 : 6,
          color: variant === 'erd' ? '#163d3a' : '#27313a',
          'font-weight': 700,
          'underlay-color': '#54b9ae',
          'underlay-opacity': 0.22,
          'underlay-padding': variant === 'erd' ? 7 : 9,
        },
      },
      {
        selector: 'node:selected',
        style: {
          'border-color': '#ed745b',
          'border-width': variant === 'erd' ? 5 : 6,
          'background-blacken': -0.05,
        },
      },
      {
        selector: 'edge',
        style: {
          width: 1.7,
          'line-color': '#aeb8bc',
          'target-arrow-color': '#87959a',
          'target-arrow-shape': 'triangle',
          'curve-style': 'bezier',
          'arrow-scale': 0.75,
          label: 'data(label)',
          color: '#5f6c70',
          'font-size': variant === 'erd' ? 9 : 8,
          'font-family': 'Inter, Pretendard, sans-serif',
          'text-background-color': '#f8f7f3',
          'text-background-opacity': 0.88,
          'text-background-padding': '3px',
          'text-rotation': 'autorotate',
          'overlay-opacity': 0,
        },
      },
      {
        selector: 'edge[derivation = "INFERRED"]',
        style: {
          'line-style': 'dashed',
          'line-color': '#d58670',
          'target-arrow-color': '#d58670',
        },
      },
      {
        selector: 'edge[derivation = "OBSERVED"]',
        style: {
          width: 2.8,
          'line-color': '#2b8077',
          'target-arrow-color': '#2b8077',
        },
      },
      {
        selector: 'edge[relationKind = "FOREIGN_KEY"]',
        style: {
          'line-color': '#564b82',
          'target-arrow-color': '#564b82',
          width: 2.4,
        },
      },
      {
        selector: 'edge[relationKind = "SQL_JOIN"]',
        style: {
          'line-style': 'dashed',
          'line-color': '#c26c54',
          'target-arrow-color': '#c26c54',
        },
      },
      {
        selector: 'edge.is-self-loop',
        style: {
          'curve-style': 'bezier',
          'loop-direction': '0deg',
          'loop-sweep': '-100deg',
          'control-point-step-size': 72,
          'source-endpoint': '-45deg',
          'target-endpoint': '45deg',
          'text-rotation': 'none',
        },
      },
    ]
  }, [variant])

  useEffect(() => {
    const container = containerRef.current
    if (!container) return

    const layout = variant === 'erd' && nodes.length > 60
      ? {
          name: 'breadthfirst',
          animate: false,
          directed: true,
          circle: false,
          grid: true,
          avoidOverlap: true,
          spacingFactor: variant === 'erd' ? 1.35 : 1.15,
          padding: variant === 'erd' ? 70 : 42,
        }
      : {
          name: 'cose',
          animate: false,
          randomize: true,
          nodeRepulsion: () => variant === 'erd' ? 1100000 : 680000,
          idealEdgeLength: () => variant === 'erd' ? 220 : 150,
          edgeElasticity: () => variant === 'erd' ? 90 : 70,
          gravity: variant === 'erd' ? 0.08 : 0.12,
          numIter: variant === 'erd' ? 900 : 650,
          padding: variant === 'erd' ? 70 : 42,
        }

    const cy = cytoscape({
      container,
      elements,
      minZoom: variant === 'erd' ? 0.12 : 0.28,
      maxZoom: 2.3,
      selectionType: 'single',
      boxSelectionEnabled: true,
      style: styles,
      layout,
    })

    cy.on('tap', 'node', (event) => onSelectNode?.(event.target.id()))
    cyRef.current = cy
    const fitPadding = variant === 'erd' ? 58 : 42
    const resizeObserver = new ResizeObserver(() => {
      cy.resize()
      cy.fit(undefined, fitPadding)
    })
    resizeObserver.observe(container)
    requestAnimationFrame(() => {
      cy.resize()
      cy.fit(undefined, fitPadding)
    })

    return () => {
      resizeObserver.disconnect()
      cy.destroy()
      cyRef.current = undefined
    }
  }, [elements, nodes.length, onSelectNode, styles, variant])

  useEffect(() => {
    const cy = cyRef.current
    if (!cy) return
    cy.nodes().unselect()
    if (selectedNodeId) {
      const node = cy.getElementById(selectedNodeId)
      node.select()
      if (
        node.length
        && previousSelectedNodeRef.current !== undefined
        && previousSelectedNodeRef.current !== selectedNodeId
      ) {
        cy.animate({ center: { eles: node }, duration: 250 })
      }
    }
    previousSelectedNodeRef.current = selectedNodeId
  }, [elements, selectedNodeId])

  return (
    <div className={`graph-canvas-shell ${className}`}>
      <div
        className="graph-canvas"
        ref={containerRef}
        role="img"
        aria-label={variant === 'erd'
          ? `${nodes.length}개 테이블과 ${edges.length}개 관계의 ERD`
          : `${nodes.length}개 구성 요소와 ${edges.length}개 관계의 시스템 그래프`}
      />
      <div className="graph-controls">
        <IconButton label="확대" onClick={() => cyRef.current?.zoom(cyRef.current.zoom() * 1.18)}>
          <Plus size={16} />
        </IconButton>
        <IconButton label="축소" onClick={() => cyRef.current?.zoom(cyRef.current.zoom() / 1.18)}>
          <Minus size={16} />
        </IconButton>
        <IconButton label="전체 그래프 맞춤" onClick={() => cyRef.current?.fit(undefined, 42)}>
          <Focus size={16} />
        </IconButton>
      </div>
    </div>
  )
}
