import { describe, expect, it } from 'vitest'
import type { StructuralChange } from '../types/domain'
import {
  changeTypeLabel,
  filterStructuralChanges,
  formatChangePayload,
  normalizeChangeType,
} from './ChangeReviewPanel'

const changes: StructuralChange[] = [
  {
    id: 'change:service',
    entityType: 'NODE',
    entityId: 'service:order',
    changeType: 'MODIFIED',
    title: 'OrderService.createOrder',
    detail: '호출 관계가 달라졌습니다.',
    changedFields: ['outgoingEdges'],
    before: { outgoingEdges: 2 },
    after: { outgoingEdges: 3 },
    beforeEvidence: [],
    afterEvidence: [],
    affectedNodeIds: ['endpoint:create-order'],
  },
  {
    id: 'change:table',
    entityType: 'TABLE',
    entityId: 'table:audit_log',
    changeType: 'added',
    title: 'audit_log',
    detail: '테이블이 추가되었습니다.',
    changedFields: [],
    before: null,
    after: { columns: 4 },
    beforeEvidence: [],
    afterEvidence: [],
    affectedNodeIds: [],
  },
]

describe('ChangeReviewPanel helpers', () => {
  it('normalizes and labels backend change types without depending on casing', () => {
    expect(normalizeChangeType('added')).toBe('ADDED')
    expect(normalizeChangeType('runtime-only')).toBe('RUNTIME_ONLY')
    expect(changeTypeLabel('removed')).toBe('삭제')
  })

  it('filters changes by type, dynamic entity type, and searchable facts', () => {
    expect(filterStructuralChanges(changes, {
      changeType: 'MODIFIED',
      entityType: 'NODE',
      query: 'outgoingEdges',
    })).toEqual([changes[0]])

    expect(filterStructuralChanges(changes, {
      changeType: 'ALL',
      entityType: 'TABLE',
      query: 'AUDIT',
    })).toEqual([changes[1]])
  })

  it('formats absent and structured before/after payloads honestly', () => {
    expect(formatChangePayload(null)).toBe('해당 상태가 없습니다.')
    expect(formatChangePayload({ count: 2 })).toContain('"count": 2')
  })
})
