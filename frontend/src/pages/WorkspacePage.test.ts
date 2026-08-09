import { describe, expect, it } from 'vitest'
import { parseWorkspaceLine } from './WorkspacePage'

describe('parseWorkspaceLine', () => {
  it('accepts only positive safe integer line numbers', () => {
    expect(parseWorkspaceLine('17')).toBe(17)
    expect(parseWorkspaceLine('0')).toBeUndefined()
    expect(parseWorkspaceLine('-2')).toBeUndefined()
    expect(parseWorkspaceLine('3.5')).toBeUndefined()
    expect(parseWorkspaceLine('line-3')).toBeUndefined()
    expect(parseWorkspaceLine(null)).toBeUndefined()
  })
})
