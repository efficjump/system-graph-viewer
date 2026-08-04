import type { TableInfo, TableRelation } from '../types/domain'

export interface ErdProjection {
  tables: TableInfo[]
  relations: TableRelation[]
  truncated: boolean
  totalTables: number
  totalRelations: number
}

export function projectErd({
  tables,
  relations,
  prioritizedTableIds = [],
  maxTables,
}: {
  tables: TableInfo[]
  relations: TableRelation[]
  prioritizedTableIds?: string[]
  maxTables: number
}): ErdProjection {
  const tableIndex = new Map(tables.map((table) => [table.id, table]))
  const eligibleRelations = relations.filter((relation) => (
    tableIndex.has(relation.sourceTable) && tableIndex.has(relation.targetTable)
  ))
  const adjacency = new Map<string, Set<string>>()
  eligibleRelations.forEach((relation) => {
    addNeighbor(adjacency, relation.sourceTable, relation.targetTable)
    addNeighbor(adjacency, relation.targetTable, relation.sourceTable)
  })
  const ranked = [...tables].sort((left, right) => (
    tableScore(right, adjacency) - tableScore(left, adjacency)
      || left.id.localeCompare(right.id)
  ))
  const validPriorities = prioritizedTableIds.filter((id) => tableIndex.has(id))
  const included = new Set<string>()
  const budget = Math.max(1, maxTables)

  if (validPriorities.length) {
    expandFocused([...(new Set(validPriorities))], included, budget, tableIndex, adjacency)
  } else for (const table of ranked) {
    if (included.size >= budget) break
    if (included.has(table.id)) continue
    expand([table.id], included, budget, tableIndex, adjacency)
  }

  const projectedTables = tables.filter((table) => included.has(table.id))
  const projectedRelations = eligibleRelations.filter((relation) => (
    included.has(relation.sourceTable) && included.has(relation.targetTable)
  ))
  return {
    tables: projectedTables,
    relations: projectedRelations,
    truncated: projectedTables.length < tables.length || projectedRelations.length < eligibleRelations.length,
    totalTables: tables.length,
    totalRelations: eligibleRelations.length,
  }
}

function expandFocused(
  seeds: string[],
  included: Set<string>,
  budget: number,
  tableIndex: Map<string, TableInfo>,
  adjacency: Map<string, Set<string>>,
) {
  const validSeeds = seeds.filter((id) => tableIndex.has(id))
  for (const seed of validSeeds) {
    if (included.size >= budget) return
    included.add(seed)
  }
  const directNeighbors = [...new Set(validSeeds.flatMap((seed) => [
    ...(adjacency.get(seed) ?? []),
  ]))]
    .filter((id) => !included.has(id))
    .map((id) => tableIndex.get(id)!)
    .sort((left, right) => (
      tableScore(right, adjacency) - tableScore(left, adjacency)
        || left.id.localeCompare(right.id)
    ))
  for (const neighbor of directNeighbors) {
    if (included.size >= budget) return
    included.add(neighbor.id)
  }
}

function expand(
  seeds: string[],
  included: Set<string>,
  budget: number,
  tableIndex: Map<string, TableInfo>,
  adjacency: Map<string, Set<string>>,
) {
  const queue = [...seeds]
  while (queue.length && included.size < budget) {
    const current = queue.shift()!
    if (included.has(current) || !tableIndex.has(current)) continue
    included.add(current)
    const neighbors = [...(adjacency.get(current) ?? [])]
      .map((id) => tableIndex.get(id)!)
      .sort((left, right) => (
        tableScore(right, adjacency) - tableScore(left, adjacency)
          || left.id.localeCompare(right.id)
      ))
    queue.push(...neighbors.map((table) => table.id))
  }
}

function tableScore(table: TableInfo, adjacency: Map<string, Set<string>>): number {
  const degree = adjacency.get(table.id)?.size ?? 0
  return degree * 1_000
    + (table.readBy + table.writtenBy) * 25
    + Math.min(table.columns.length, 100)
}

function addNeighbor(adjacency: Map<string, Set<string>>, source: string, target: string) {
  const neighbors = adjacency.get(source) ?? new Set<string>()
  neighbors.add(target)
  adjacency.set(source, neighbors)
}
