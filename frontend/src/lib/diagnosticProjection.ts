import type { Diagnostic } from '../types/domain'

export type DiagnosticLevelFilter = 'all' | Diagnostic['level']

export interface DiagnosticProjection {
  items: Diagnostic[]
  analyzers: string[]
  groups: Array<{
    code: string
    analyzerId?: string
    level: Diagnostic['level']
    count: number
  }>
}

export function projectDiagnostics(
  diagnostics: readonly Diagnostic[],
  query: string,
  level: DiagnosticLevelFilter,
  analyzerId: string,
): DiagnosticProjection {
  const normalizedQuery = query.trim().toLocaleLowerCase()
  const analyzers = [...new Set(
    diagnostics
      .map((diagnostic) => diagnostic.analyzerId)
      .filter((value): value is string => Boolean(value)),
  )].sort((left, right) => left.localeCompare(right))
  const items = diagnostics
    .filter((diagnostic) => level === 'all' || diagnostic.level === level)
    .filter((diagnostic) => analyzerId === 'all' || diagnostic.analyzerId === analyzerId)
    .filter((diagnostic) => {
      if (!normalizedQuery) return true
      return [
        diagnostic.code,
        diagnostic.message,
        diagnostic.path,
        diagnostic.analyzerId,
      ].some((value) => value?.toLocaleLowerCase().includes(normalizedQuery))
    })
    .sort((left, right) => {
      const severity = severityRank(left.level) - severityRank(right.level)
      if (severity !== 0) return severity
      const code = left.code.localeCompare(right.code)
      if (code !== 0) return code
      return (left.path ?? '').localeCompare(right.path ?? '')
    })
  const grouped = new Map<string, DiagnosticProjection['groups'][number]>()
  items.forEach((diagnostic) => {
    const key = [diagnostic.level, diagnostic.code, diagnostic.analyzerId ?? ''].join('\u001f')
    const current = grouped.get(key)
    grouped.set(key, {
      code: diagnostic.code,
      analyzerId: diagnostic.analyzerId,
      level: diagnostic.level,
      count: (current?.count ?? 0) + 1,
    })
  })
  const groups = [...grouped.values()].sort((left, right) => {
    const count = right.count - left.count
    return count !== 0 ? count : left.code.localeCompare(right.code)
  })
  return { items, analyzers, groups }
}

function severityRank(level: Diagnostic['level']): number {
  if (level === 'error') return 0
  if (level === 'warning') return 1
  return 2
}
