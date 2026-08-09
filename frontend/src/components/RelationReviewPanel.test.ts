import { describe, expect, it } from 'vitest'
import {
  relationDecisionLabel,
  relationDecisionTone,
  reviewableRelationCount,
} from './RelationReviewPanel'

describe('relation review presentation', () => {
  it('presents every persisted review decision with a distinct user-facing meaning', () => {
    expect(relationDecisionLabel('default')).toBe('미검토')
    expect(relationDecisionLabel('confirmed')).toBe('확인됨')
    expect(relationDecisionLabel('hidden')).toBe('숨김')
    expect(relationDecisionLabel('on_hold')).toBe('보류')
  })

  it('does not style a hidden relation as a successful confirmation', () => {
    expect(relationDecisionTone('confirmed')).toBe('success')
    expect(relationDecisionTone('hidden')).toBe('muted')
    expect(relationDecisionTone('on_hold')).toBe('warning')
  })

  it('counts normalized and analyzer-native inference derivations as review candidates', () => {
    const edge = (id: string, derivation: 'DECLARED' | 'INFERRED' | 'sql-join-inference' | 'heuristic') => ({
      id,
      source: 'source',
      target: 'target',
      kind: 'depends-on',
      derivation,
      confidence: 1,
      evidence: [],
    })

    expect(reviewableRelationCount([
      edge('declared', 'DECLARED'),
      edge('inferred-a', 'INFERRED'),
      edge('inferred-a', 'sql-join-inference'),
      edge('inferred-b', 'sql-join-inference'),
      edge('inferred-c', 'heuristic'),
    ])).toBe(3)
  })
})
