import { describe, expect, it } from 'vitest'
import { healthComponentEntries } from './OperationsPanel'

describe('healthComponentEntries', () => {
  it('keeps component records and ignores response metadata', () => {
    const entries = healthComponentEntries({
      status: 'degraded',
      checkedAt: '2026-08-09T12:00:00Z',
      api: { status: 'healthy', details: { localOnly: true } },
      database: { status: 'unavailable', message: '연결을 확인할 수 없습니다.' },
    })

    expect(entries.map(([key]) => key)).toEqual(['api', 'database'])
  })
})
