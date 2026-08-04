import { describe, expect, it } from 'vitest'
import { projectErd } from './erdProjection'
import type { TableInfo, TableRelation } from '../types/domain'

describe('projectErd', () => {
  it('selects connected high-value tables instead of the first inserted rows', () => {
    const tables = [
      table('unrelated-a'),
      table('unrelated-b'),
      table('orders', 10, 5),
      table('customers', 8, 2),
      table('items', 7, 3),
    ]
    const relations = [
      relation('orders-customers', 'orders', 'customers'),
      relation('orders-items', 'orders', 'items'),
    ]

    const projection = projectErd({ tables, relations, maxTables: 3 })

    expect(projection.tables.map((item) => item.id)).toEqual(['orders', 'customers', 'items'])
    expect(projection.relations).toHaveLength(2)
    expect(projection.truncated).toBe(true)
  })

  it('keeps a directly selected table and its relationship context', () => {
    const tables = [table('orders'), table('customers'), table('audit')]
    const relations = [
      relation('orders-customers', 'orders', 'customers'),
      relation('customers-audit', 'customers', 'audit'),
    ]

    const projection = projectErd({
      tables,
      relations,
      prioritizedTableIds: ['audit'],
      maxTables: 2,
    })

    expect(projection.tables.map((item) => item.id)).toEqual(['customers', 'audit'])
    expect(projection.relations.map((item) => item.id)).toEqual(['customers-audit'])
  })

  it('does not expand a focused table through its entire connected component', () => {
    const tables = ['quotes', 'orders', 'customers', 'accounts', 'regions']
      .map((id) => table(id))
    const relations = [
      relation('quotes-orders', 'quotes', 'orders'),
      relation('orders-customers', 'orders', 'customers'),
      relation('customers-accounts', 'customers', 'accounts'),
      relation('accounts-regions', 'accounts', 'regions'),
    ]

    const projection = projectErd({
      tables,
      relations,
      prioritizedTableIds: ['quotes'],
      maxTables: 40,
    })

    expect(projection.tables.map((item) => item.id)).toEqual(['quotes', 'orders'])
    expect(projection.relations.map((item) => item.id)).toEqual(['quotes-orders'])
    expect(projection.truncated).toBe(true)
  })
})

function table(id: string, readBy = 0, writtenBy = 0): TableInfo {
  return {
    id,
    schema: 'fixture',
    name: id,
    columns: [],
    readBy,
    writtenBy,
    changeRisk: 'low',
    evidence: [],
    tags: [],
  }
}

function relation(id: string, sourceTable: string, targetTable: string): TableRelation {
  return {
    id,
    sourceTable,
    targetTable,
    sourceColumns: ['id'],
    targetColumns: ['id'],
    kind: 'FOREIGN_KEY',
    derivation: 'DECLARED',
    confidence: 1,
    evidence: [],
  }
}
