export type EntityId = string
export type Derivation = 'DECLARED' | 'STATIC' | 'INFERRED' | (string & {})
export type Severity = 'critical' | 'high' | 'medium' | 'low' | 'info'
export type AnalysisStatus = 'queued' | 'running' | 'completed' | 'partial' | 'unsupported' | 'failed' | 'cancelled'
export type FindingReviewStatus = 'open' | 'acknowledged' | 'resolved' | 'suppressed'
export type RelationReviewDecision = 'default' | 'confirmed' | 'hidden' | 'on_hold'

export interface Evidence {
  id: EntityId
  path: string
  startLine?: number
  endLine?: number
  excerpt?: string
  detector?: string
}

export interface CoverageMetric {
  key: string
  label: string
  analyzed: number
  total: number
  unit: string
  note?: string
  ratio?: boolean
}

export interface Diagnostic {
  id: EntityId
  level: 'error' | 'warning' | 'info'
  code: string
  message: string
  analyzerId?: string
  path?: string
  line?: number
  suggestion?: string
}

export interface Project {
  id: EntityId
  name: string
  description: string
  sourcePath: string
  stack: string[]
  branch?: string
  lastAnalyzedAt?: string
  status: AnalysisStatus | 'not_analyzed'
  healthScore?: number
  nodeCount?: number
  relationCount?: number
  tags: string[]
}

export interface SystemNode {
  id: EntityId
  kind: string
  label: string
  qualifiedName?: string
  layer?: string
  packageName?: string
  description?: string
  risk?: Severity
  confidence?: number
  evidence?: Evidence[]
  metadata?: Record<string, string | number | boolean | null>
  presentation?: NodePresentation
}

export interface NodePresentation {
  displayName: string
  graphLabel: string
  role: string
  owner?: string
  signature?: string
  module?: string
  summary: string
  entrypoints: string[]
  dataAccesses: NodeDataAccess[]
  incomingCount: number
  outgoingCount: number
  featureCount: number
  features: NodeFeatureContext[]
}

export interface NodeDataAccess {
  nodeId: EntityId
  label: string
  qualifiedName?: string
  operations: string[]
}

export interface NodeFeatureContext {
  flowId: EntityId
  title: string
  entrypoint?: string
  summary: string
}

export interface SystemEdge {
  id: EntityId
  source: EntityId
  target: EntityId
  kind: string
  label?: string
  derivation: Derivation
  confidence: number
  evidence: Evidence[]
  metadata?: Record<string, string | number | boolean | null>
  reviewDecision?: RelationReviewDecision
  reviewStoredDecision?: RelationReviewDecision
  reviewNote?: string
  reviewedAt?: string
  reviewExpiresAt?: string
  reviewExpired?: boolean
}

export interface GraphBounds {
  displayedNodes: number
  totalNodes: number
  displayedEdges: number
  totalEdges: number
  maxDepth: number
  truncated: boolean
  reason?: string
}

export interface SystemGraph {
  nodes: SystemNode[]
  edges: SystemEdge[]
  bounds: GraphBounds
}

export interface GraphQueryResult {
  graph: SystemGraph
  matches: SystemNode[]
  totalMatches: number
  layerCounts: Record<string, number>
  derivationCounts: Record<string, number>
}

export interface Column {
  name: string
  dataType: string
  nullable: boolean
  primaryKey?: boolean
  foreignKey?: boolean
  defaultValue?: string | null
  comment?: string
  sensitive?: boolean
}

export interface TableInfo {
  id: EntityId
  schema: string
  name: string
  comment?: string
  columns: Column[]
  rowEstimate?: number
  readBy: number
  writtenBy: number
  changeRisk: Severity
  evidence: Evidence[]
  tags: string[]
}

export interface TableRelation {
  id: EntityId
  sourceTable: EntityId
  targetTable: EntityId
  sourceColumns: string[]
  targetColumns: string[]
  kind: 'FOREIGN_KEY' | 'SQL_JOIN' | (string & {})
  derivation: Derivation
  confidence: number
  evidence: Evidence[]
}

export interface FlowStep {
  id: EntityId
  order: number
  nodeId?: EntityId
  kind: string
  label: string
  detail?: string
  operation?: string
  depth?: number
  relation?: string
  latencyMs?: number
  confidence: number
  evidence: Evidence[]
}

export interface RequestFlow {
  id: EntityId
  name: string
  method?: string
  entrypoint: string
  description: string
  handler?: string
  module?: string
  clients?: string[]
  methods?: string[]
  services?: string[]
  persistence?: string[]
  resources?: string[]
  operations?: string[]
  semanticSource?: 'STRUCTURAL' | 'MODEL_ASSISTED' | (string & {})
  steps: FlowStep[]
  tags: string[]
  confidence: number
  executionObserved: boolean
}

export interface FlowSearchResult {
  flowId: EntityId
  title: string
  summary: string
  reason: string
  score: number
}

export interface FeatureMethodResult {
  name: string
  role: string
  module?: string
  flowIds: EntityId[]
}

export interface FeatureSearchResult {
  featureId: EntityId
  title: string
  summary: string
  reason: string
  score: number
  primaryFlowId: EntityId
  flowIds: EntityId[]
  methods: FeatureMethodResult[]
}

export interface FlowSearchResponse {
  query: string
  interpretedIntent: string
  mode: 'STRUCTURAL' | 'MODEL_ASSISTED' | (string & {})
  model?: string
  message?: string
  results: FlowSearchResult[]
  features: FeatureSearchResult[]
}

export interface FlowExplanation {
  flowId: EntityId
  title: string
  summary: string
  capabilities: string[]
  source: 'STRUCTURAL' | 'MODEL_ASSISTED' | (string & {})
  model?: string
  message?: string
}

export interface Finding {
  id: EntityId
  severity: Severity
  category: string
  title: string
  summary: string
  status: FindingReviewStatus
  affectedNodeIds: EntityId[]
  evidence: Evidence[]
  recommendation?: string
  reviewStatus?: FindingReviewStatus
  reviewNote?: string
  reviewedAt?: string
  reviewExpiresAt?: string
  reviewExpired?: boolean
}

export interface FindingReview {
  findingId: EntityId
  status: FindingReviewStatus
  effectiveStatus?: FindingReviewStatus
  note?: string
  updatedAt?: string
  expiresAt?: string
  expired?: boolean
}

export interface FindingReviewInput {
  status: FindingReviewStatus
  note?: string
  expiresAt?: string | null
}

export interface RelationReview {
  relationId: EntityId
  sourceNodeId: EntityId
  targetNodeId: EntityId
  kind: string
  derivation: Derivation
  confidence: number
  decision: RelationReviewDecision
  storedDecision?: RelationReviewDecision
  note?: string
  updatedAt?: string
  expiresAt?: string
  expired?: boolean
  evidence: Evidence[]
}

export interface RelationReviewResponse {
  projectId: EntityId
  relations: RelationReview[]
}

export interface RelationReviewInput {
  decision: RelationReviewDecision
  note?: string
  expiresAt?: string | null
}

export interface AnalysisRun {
  id: EntityId
  startedAt: string
  completedAt?: string
  status: AnalysisStatus
  trigger: 'manual' | 'schedule' | 'source_change' | (string & {})
  sourceRevision?: string
  durationSeconds?: number
  summary: string
  coverage: CoverageMetric[]
  analyzers?: AnalyzerExecution[]
  diagnostics: Diagnostic[]
  timingsMillis?: Record<string, number>
}

export type StructuralChangeType = 'ADDED' | 'REMOVED' | 'MODIFIED' | (string & {})

export interface AnalysisSnapshotReference {
  id: EntityId
  generatedAt: string
  status: AnalysisStatus | (string & {})
}

export interface StructuralChangeSummary {
  total: number
  added: number
  removed: number
  modified: number
  byEntityType: Record<string, StructuralChangeCounts>
}

export interface StructuralChangeCounts {
  total: number
  added: number
  removed: number
  modified: number
}

export interface StructuralChange {
  id: EntityId
  entityType: string
  entityId: EntityId
  changeType: StructuralChangeType
  title: string
  detail: string
  changedFields: string[]
  before?: Record<string, unknown> | null
  after?: Record<string, unknown> | null
  beforeEvidence: Evidence[]
  afterEvidence: Evidence[]
  affectedNodeIds: EntityId[]
}

export interface ChangeReviewResponse {
  projectId: EntityId
  comparable: boolean
  message?: string
  base?: AnalysisSnapshotReference | null
  target?: AnalysisSnapshotReference | null
  availableSnapshots: AnalysisSnapshotReference[]
  summary: StructuralChangeSummary
  changes: StructuralChange[]
}

export interface AnalyzerExecution {
  analyzerId: string
  status: 'completed' | 'reused' | 'skipped' | 'failed' | (string & {})
  detected: boolean
  confidence: number
  nodesProduced: number
  edgesProduced: number
  durationMillis: number
}

export interface RuntimeRelationInput {
  sourceNodeId?: EntityId
  sourceQualifiedName?: string
  targetNodeId?: EntityId
  targetQualifiedName?: string
  kind: string
  observedCount?: number
  firstSeen?: string
  lastSeen?: string
  traceReference?: string
}

export interface RuntimeEvidenceBatch {
  batchId: string
  producer: string
  relations: RuntimeRelationInput[]
}

export interface RuntimeIngestResult {
  batchId: string
  duplicate: boolean
  acceptedRelations: number
  storedRelations: number
  snapshotId: string
}

export interface AnalyzerPlugin {
  id: string
  name: string
  version: string
  category: 'source' | 'orm' | 'database' | 'runtime' | 'custom' | (string & {})
  capabilities: string[]
  detected: boolean
  confidence: number
  configurationSchema: Record<string, unknown>
}

export interface WorkspaceSnapshot {
  project: Project
  graph: SystemGraph
  tables: TableInfo[]
  tableRelations: TableRelation[]
  flows: RequestFlow[]
  findings: Finding[]
  analyses: AnalysisRun[]
  coverage: CoverageMetric[]
  diagnostics: Diagnostic[]
  generatedAt: string
  partial?: boolean
}

export type ConnectionHealthStatus = 'healthy' | 'degraded' | 'unavailable' | 'unknown' | (string & {})

export interface SystemHealthComponent {
  status: ConnectionHealthStatus
  message?: string
  details?: string | Record<string, unknown>
  latencyMillis?: number
  configured?: boolean
  available?: boolean
  [key: string]: unknown
}

export interface SystemHealth {
  status: ConnectionHealthStatus
  checkedAt?: string
  api?: SystemHealthComponent
  database?: SystemHealthComponent
  assistant?: SystemHealthComponent
  analysis?: SystemHealthComponent
  [key: string]: unknown
}

export interface DatabaseSettingsInput {
  jdbcUrl: string
  username?: string
  password?: string
  schema?: string
}

export interface ProjectSettingsInput {
  name?: string
  description?: string
  analyzers?: string[]
  database?: DatabaseSettingsInput | null
  removeDatabase?: boolean
}

export interface ProjectAnalyzerSetting {
  id: string
  name: string
  category: string
  enabled: boolean
}

export interface ProjectSettings {
  project: Project
  analyzers: ProjectAnalyzerSetting[]
  database: {
    configured: boolean
    driver?: string
    schema?: string
  }
}

export interface ConnectionTestResult {
  connected: boolean
  product?: string
  driver?: string
  version?: string
  readOnly?: boolean
  schema?: string
  message?: string
  latencyMillis?: number
}

export interface ProjectFreshness {
  projectId?: EntityId
  status: 'fresh' | 'stale' | 'unknown' | 'analyzing' | (string & {})
  checkedAt?: string
  lastAnalyzedAt?: string
  analyzedFingerprint?: string
  currentFingerprint?: string
  totalFiles?: number
  changedCount?: number
  addedPaths?: string[]
  modifiedPaths?: string[]
  deletedPaths?: string[]
  analysisRequired?: boolean
  [key: string]: unknown
}

export interface AnalysisQueueItem {
  runId: EntityId
  projectId: EntityId
  projectName?: string
  status: string
  progress?: number
  stage?: string
  startedAt?: string
  position?: number
  cancellable?: boolean
  message?: string
}

export interface AnalysisQueue {
  generatedAt?: string
  capacity?: number
  items: AnalysisQueueItem[]
  activeCount?: number
  queuedCount?: number
}

export interface ProjectCreateInput {
  name: string
  description?: string
  sourcePath?: string
  sourceRootId?: string
  sourceRelativePath?: string
  databaseUrl?: string
  databaseUsername?: string
  databasePassword?: string
  databaseSchema?: string
  stack: string[]
}

export interface SourceBrowserRoot {
  id: string
  name: string
}

export interface SourceDirectoryEntry {
  path: string
  name: string
}

export interface SourceDirectoryListing {
  rootId: string
  rootName: string
  path: string
  entries: SourceDirectoryEntry[]
  truncated: boolean
}

export type WorkspaceEntryType = 'DIRECTORY' | 'FILE'

export interface WorkspaceFileEntry {
  path: string
  name: string
  type: WorkspaceEntryType
  extension: string
  size: number
}

export interface WorkspaceFileContent {
  path: string
  name: string
  language: string
  content: string
  lineCount: number
  size: number
  truncated: boolean
}

export interface AssistantStatus {
  configured: boolean
  available: boolean
  provider?: string
  model?: string
  endpoint?: string
  message?: string
}

export interface AssistantHistoryItem {
  role: 'user' | 'assistant'
  content: string
}

export interface AssistantQuestionInput {
  question: string
  currentFile?: string
  selectedText?: string
  history?: AssistantHistoryItem[]
}

export interface AssistantSource {
  path: string
  startLine?: number
  endLine?: number
  label: string
  excerpt?: string
}

export interface AssistantAnswer {
  id: string
  answer: string
  model?: string
  configured: boolean
  grounded: boolean
  sources: AssistantSource[]
}

export type QueryGenerationMode = 'READ_ONLY' | 'ALLOW_MUTATION'

export interface QueryGenerationInput {
  request: string
  tableIds: EntityId[]
  mode: QueryGenerationMode
  language?: string
}

export interface QueryParameter {
  name: string
  dataType?: string
  description?: string
}

export interface QueryTableReference {
  tableId: EntityId
  schema?: string
  name: string
  alias?: string
  columns: string[]
}

export interface GeneratedQuery {
  id: string
  configured: boolean
  generated: boolean
  model?: string
  dialect?: string
  statementType?: string
  readOnly: boolean
  sql?: string
  summary?: string
  parameters: QueryParameter[]
  tables: QueryTableReference[]
  assumptions: string[]
  warnings: string[]
  message?: string
}

export interface DataEnvelope<T> {
  data: T
  generatedAt?: string
  partial?: boolean
  diagnostics?: Diagnostic[]
}
