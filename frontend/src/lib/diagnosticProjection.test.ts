import { describe, expect, it } from 'vitest'
import { projectDiagnostics } from './diagnosticProjection'
import type { Diagnostic } from '../types/domain'

const diagnostics: Diagnostic[] = [
  {
    id: '1',
    level: 'warning',
    code: 'DYNAMIC_SQL',
    message: 'Dynamic table identifier',
    analyzerId: 'mybatis-source',
    path: 'mapper/User.xml',
  },
  {
    id: '2',
    level: 'info',
    code: 'SQL_DDL_PARTIAL',
    message: 'Partial DDL',
    analyzerId: 'sql-schema-source',
    path: 'db/schema.sql',
  },
  {
    id: '3',
    level: 'warning',
    code: 'DYNAMIC_SQL',
    message: 'Dynamic table identifier',
    analyzerId: 'mybatis-source',
    path: 'mapper/Role.xml',
  },
]

describe('projectDiagnostics', () => {
  it('filters by severity analyzer and searchable evidence fields', () => {
    const result = projectDiagnostics(diagnostics, 'role.xml', 'warning', 'mybatis-source')

    expect(result.items.map((item) => item.id)).toEqual(['3'])
    expect(result.analyzers).toEqual(['mybatis-source', 'sql-schema-source'])
  })

  it('groups repeated diagnostics by code and analyzer', () => {
    const result = projectDiagnostics(diagnostics, '', 'all', 'all')

    expect(result.groups[0]).toMatchObject({
      code: 'DYNAMIC_SQL',
      analyzerId: 'mybatis-source',
      count: 2,
    })
  })
})
