import { describe, expect, it } from 'vitest'
import { workspaceEvidenceHref } from './ui'

describe('workspaceEvidenceHref', () => {
  it('encodes an evidence path and source line as workspace query parameters', () => {
    const href = workspaceEvidenceHref({
      path: 'src/main/java/주문 서비스.java',
      startLine: 42,
    })
    const url = new URL(href, 'http://127.0.0.1')

    expect(url.pathname).toBe('/workspace')
    expect(url.searchParams.get('file')).toBe('src/main/java/주문 서비스.java')
    expect(url.searchParams.get('line')).toBe('42')
  })
})
