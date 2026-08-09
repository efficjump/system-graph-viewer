import type { Evidence } from '../types/domain'
import type { ColumnLineage, RuntimeDivergenceReport, SavedInvestigation } from '../types/reviewHub'

export type LineageFilter = 'all' | 'sensitive' | 'exact' | 'fallback'

export const INVESTIGATION_STORAGE_KEY = 'atlascope:review-investigations:v1'

export function runtimeStatusLabel(status: string): string {
  const normalized = status.toLowerCase().replaceAll('-', '_')
  if (normalized === 'observed_static') return '코드·실행 일치'
  if (normalized === 'runtime_only') return '실행에서만 관찰'
  if (normalized === 'static_only') return '코드에서만 확인'
  return status.replaceAll('_', ' ')
}

export function runtimeStatusCount(report: RuntimeDivergenceReport | undefined, status: string): number {
  if (!report) return 0
  const normalized = status.toLowerCase().replaceAll('-', '_')
  const direct = Object.entries(report.counts ?? {})
    .find(([key]) => key.toLowerCase().replaceAll('-', '_') === normalized)?.[1]
  if (typeof direct === 'number') return direct
  return report.relations.filter((relation) => (
    relation.status.toLowerCase().replaceAll('-', '_') === normalized
  )).length
}

export function isWorkspaceFileEvidence(evidence: Pick<Evidence, 'path' | 'detector'>): boolean {
  const normalizedDetector = evidence.detector?.toLowerCase() ?? ''
  const virtualEvidence = evidence.path.startsWith('runtime/')
    || evidence.path === 'database-metadata'
    || normalizedDetector.includes('runtime-evidence')
    || normalizedDetector.includes('jdbc')
  return !virtualEvidence
    && /(?:^|\/)[^/]+\.[a-z0-9][a-z0-9._-]*$/i.test(evidence.path)
    && !evidence.path.includes('://')
}

export function filterLineageColumns(
  columns: ColumnLineage[],
  query: string,
  filter: LineageFilter,
): ColumnLineage[] {
  const normalizedQuery = query.trim().toLocaleLowerCase()
  return columns.filter((column) => {
    const basis = column.basis.toLowerCase().replaceAll('_', '-')
    const matchesFilter = filter === 'all'
      || (filter === 'sensitive' && column.sensitive)
      || (filter === 'exact' && basis === 'column-evidence')
      || (filter === 'fallback' && basis === 'table-fallback')
    if (!matchesFilter) return false
    if (!normalizedQuery) return true
    return [
      column.tableName,
      column.columnName,
      column.dataType,
      ...column.endpointLabels,
      ...column.flowNames,
      ...column.operations,
    ].join(' ').toLocaleLowerCase().includes(normalizedQuery)
  })
}

export function readSavedInvestigations(storage: Pick<Storage, 'getItem'>): SavedInvestigation[] {
  try {
    const raw = storage.getItem(INVESTIGATION_STORAGE_KEY)
    if (!raw) return []
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter((item): item is SavedInvestigation => {
      if (!item || typeof item !== 'object') return false
      const value = item as Partial<SavedInvestigation>
      return typeof value.id === 'string'
        && typeof value.title === 'string'
        && typeof value.projectId === 'string'
        && typeof value.projectName === 'string'
        && Array.isArray(value.selectedNodeIds)
        && value.selectedNodeIds.every((nodeId) => typeof nodeId === 'string')
        && typeof value.notes === 'string'
        && typeof value.url === 'string'
        && typeof value.savedAt === 'string'
    })
  } catch {
    return []
  }
}

export function writeSavedInvestigations(
  storage: Pick<Storage, 'setItem'>,
  investigations: SavedInvestigation[],
): void {
  storage.setItem(INVESTIGATION_STORAGE_KEY, JSON.stringify(investigations))
}
