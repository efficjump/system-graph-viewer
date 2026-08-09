import { afterEach, describe, expect, it, vi } from 'vitest'
import { systemGraphApi } from './api'

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('systemGraphApi offline boundary', () => {
  it('creates an encoded local export URL', () => {
    expect(systemGraphApi.exportUrl('project one', 'graphml'))
      .toBe('/api/projects/project%20one/exports?format=graphml')
  })

  it('keeps read-only project discovery available through the demo snapshot', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('offline')))
    vi.stubGlobal('localStorage', {
      getItem: vi.fn().mockReturnValue(null),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    })

    const result = await systemGraphApi.listProjects()

    expect(result.source).toBe('demo')
    expect(result.data.length).toBeGreaterThan(0)
  })

  it('does not report project creation as successful when the live API is unreachable', async () => {
    const networkError = new TypeError('offline')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(networkError))

    await expect(systemGraphApi.createProject({
      name: 'Local project',
      sourceRootId: 'root',
      sourceRelativePath: 'project',
      stack: [],
    })).rejects.toBe(networkError)
  })

  it('does not hide failed live deletion or analysis mutations behind demo state', async () => {
    const networkError = new TypeError('offline')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(networkError))

    await expect(systemGraphApi.deleteProject('project-1')).rejects.toBe(networkError)
    await expect(systemGraphApi.startAnalysis('project-1')).rejects.toBe(networkError)
  })
})
