import { describe, expect, it } from 'vitest'
import { analysisStatusLabel } from './format'

describe('analysisStatusLabel', () => {
  it('presents a cancelled run as a terminal state', () => {
    expect(analysisStatusLabel('cancelled')).toBe('취소됨')
  })
})
