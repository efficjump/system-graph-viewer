import type { EntityId, Evidence } from './domain'

export type RuntimeRelationStatus = 'observed_static' | 'runtime_only' | 'static_only' | (string & {})

export interface RuntimeRelationInsight {
  edgeId: EntityId
  sourceNodeId: EntityId
  sourceLabel: string
  targetNodeId: EntityId
  targetLabel: string
  kind: string
  status: RuntimeRelationStatus
  observedCount?: number
  firstSeen?: string
  lastSeen?: string
  producerCount?: number
  confidence: number
  evidence: Evidence[]
}

export interface RuntimeDivergenceReport {
  projectId: EntityId
  snapshotId: EntityId
  generatedAt: string
  counts: Record<string, number>
  totalRelations: number
  returnedRelations: number
  truncated: boolean
  coverageNote?: string
  relations: RuntimeRelationInsight[]
}

export interface LandscapeProject {
  projectId: EntityId
  name: string
  status: string
  snapshotId?: EntityId
  generatedAt?: string
  nodeCount: number
  relationCount: number
}

export interface CrossProjectConnection {
  id: EntityId
  protocol: string
  contract: string
  sourceProjectId: EntityId
  sourceProjectName: string
  sourceNodeId: EntityId
  sourceLabel: string
  targetProjectId: EntityId
  targetProjectName: string
  targetNodeId: EntityId
  targetLabel: string
  status: string
  confidence: number
  evidence: Evidence[]
}

export interface SystemLandscape {
  projects: LandscapeProject[]
  connections: CrossProjectConnection[]
  exactConnections: number
  candidateConnections: number
  message?: string
}

export type FieldLineageBasis = 'column-evidence' | 'table-fallback' | (string & {})

export interface ColumnLineage {
  tableId: EntityId
  tableName: string
  columnName: string
  dataType: string
  sensitive: boolean
  basis: FieldLineageBasis
  endpointNodeIds: EntityId[]
  endpointLabels: string[]
  flowIds: EntityId[]
  flowNames: string[]
  operations: string[]
  evidence: Evidence[]
}

export interface FieldLineageReport {
  projectId: EntityId
  snapshotId: EntityId
  tableCount: number
  columnCount: number
  sensitiveColumnCount: number
  exactColumnEvidenceCount: number
  limitation?: string
  columns: ColumnLineage[]
}

export interface ReviewRoutingRequest {
  nodeIds: EntityId[]
}

export interface ReviewOwner {
  owner: string
  evidencePaths: string[]
}

export interface ReviewTestCandidate {
  path: string
  score: number
  matchedSymbols: string[]
  reason: string
}

export interface ReviewRoutingReport {
  projectId: EntityId
  requestedNodeIds: EntityId[]
  owners: ReviewOwner[]
  testCandidates: ReviewTestCandidate[]
  unmatchedEvidencePaths: string[]
  unknownNodeIds: EntityId[]
  message?: string
}

export interface SavedInvestigation {
  id: string
  title: string
  projectId: EntityId
  projectName: string
  selectedNodeIds: EntityId[]
  notes: string
  url: string
  savedAt: string
}
