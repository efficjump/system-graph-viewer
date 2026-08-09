import { describe, expect, it } from 'vitest'
import { presentFreshness } from './FreshnessBadge'

describe('presentFreshness', () => {
  it('prioritizes an active analysis over an older stale response', () => {
    const result = presentFreshness({
      status: 'stale',
      changedCount: 8,
      analysisRequired: true,
    }, undefined, true)

    expect(result.state).toBe('analyzing')
    expect(result.label).toBe('분석 중')
  })

  it('shows the backend change count instead of claiming an old snapshot is current', () => {
    const result = presentFreshness({
      status: 'stale',
      changedCount: 3,
      analysisRequired: true,
    })

    expect(result.state).toBe('stale')
    expect(result.label).toBe('소스 3개 변경')
  })

  it('uses an honest fallback when the freshness endpoint has no result', () => {
    const result = presentFreshness(undefined, '2026-08-09T10:00:00Z')

    expect(result.state).toBe('unknown')
    expect(result.description).toContain('스냅샷')
  })
})
