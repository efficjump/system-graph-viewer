import { describe, expect, it, vi } from 'vitest'
import type { ColumnLineage, RuntimeDivergenceReport, SavedInvestigation } from '../types/reviewHub'
import {
  filterLineageColumns,
  INVESTIGATION_STORAGE_KEY,
  isWorkspaceFileEvidence,
  readSavedInvestigations,
  runtimeStatusCount,
  runtimeStatusLabel,
  writeSavedInvestigations,
} from './reviewHubProjection'

const columns: ColumnLineage[] = [
  {
    tableId: 'orders',
    tableName: 'public.orders',
    columnName: 'customer_email',
    dataType: 'varchar',
    sensitive: true,
    basis: 'column-evidence',
    endpointNodeIds: ['endpoint:orders'],
    endpointLabels: ['주문 조회'],
    flowIds: [],
    flowNames: ['주문 상세'],
    operations: ['READ'],
    evidence: [],
  },
  {
    tableId: 'audit',
    tableName: 'public.audit_log',
    columnName: 'payload',
    dataType: 'jsonb',
    sensitive: false,
    basis: 'table-fallback',
    endpointNodeIds: [],
    endpointLabels: [],
    flowIds: [],
    flowNames: [],
    operations: ['WRITE'],
    evidence: [],
  },
]

describe('review hub projections', () => {
  it('labels and counts runtime statuses even when the backend uses a different separator', () => {
    const report = {
      counts: { 'runtime-only': 3 },
      relations: [],
    } as unknown as RuntimeDivergenceReport

    expect(runtimeStatusLabel('runtime_only')).toBe('실행에서만 관찰')
    expect(runtimeStatusCount(report, 'runtime_only')).toBe(3)
  })

  it('filters lineage by evidence precision, sensitivity, and related names', () => {
    expect(filterLineageColumns(columns, '', 'exact')).toEqual([columns[0]])
    expect(filterLineageColumns(columns, '', 'fallback')).toEqual([columns[1]])
    expect(filterLineageColumns(columns, '주문 상세', 'all')).toEqual([columns[0]])
    expect(filterLineageColumns(columns, 'AUDIT', 'sensitive')).toEqual([])
  })

  it('opens source evidence in the workspace but keeps runtime and JDBC provenance non-clickable', () => {
    expect(isWorkspaceFileEvidence({ path: 'src/OrderService.ts', detector: 'source' })).toBe(true)
    expect(isWorkspaceFileEvidence({ path: 'runtime/otel.java-agent', detector: 'runtime-evidence' })).toBe(false)
    expect(isWorkspaceFileEvidence({ path: 'database-metadata', detector: 'mariadb-jdbc' })).toBe(false)
  })

  it('round-trips valid saved investigations and ignores malformed local values', () => {
    const saved: SavedInvestigation[] = [{
      id: 'saved-1',
      title: '주문 변경 검토',
      projectId: 'project-1',
      projectName: 'Order API',
      selectedNodeIds: ['service:order'],
      notes: '실행 경로 확인',
      url: 'http://localhost/review',
      savedAt: '2026-08-09T00:00:00.000Z',
    }]
    const setItem = vi.fn()
    writeSavedInvestigations({ setItem }, saved)
    expect(setItem).toHaveBeenCalledWith(INVESTIGATION_STORAGE_KEY, JSON.stringify(saved))
    expect(readSavedInvestigations({ getItem: () => JSON.stringify(saved) })).toEqual(saved)
    expect(readSavedInvestigations({ getItem: () => '{broken' })).toEqual([])
  })
})
