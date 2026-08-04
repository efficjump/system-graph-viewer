import { useCallback, useEffect, useMemo, useState } from 'react'

export type PaginationDensity = 'preview' | 'cards' | 'standard' | 'compact' | 'graph'

const pageSizeByDensity: Record<PaginationDensity, number> = {
  preview: 4,
  cards: 6,
  standard: 8,
  compact: 10,
  graph: 80,
}

export function pageSizeForDensity(density: PaginationDensity): number {
  return pageSizeByDensity[density]
}

interface PaginationOptions {
  density?: PaginationDensity
  resetKey?: string
  initialIndex?: number
}

export interface PaginationState<T> {
  items: T[]
  page: number
  pageSize: number
  totalItems: number
  totalPages: number
  rangeStart: number
  rangeEnd: number
  setPage: (page: number) => void
}

export function usePagination<T>(
  items: readonly T[],
  {
    density = 'standard',
    resetKey = '',
    initialIndex = 0,
  }: PaginationOptions = {},
): PaginationState<T> {
  const pageSize = pageSizeForDensity(density)
  const initialPage = Math.floor(Math.max(initialIndex, 0) / pageSize) + 1
  const [pageState, setPageState] = useState({ key: resetKey, page: initialPage })
  const totalPages = Math.max(1, Math.ceil(items.length / pageSize))
  const page = Math.min(
    Math.max(pageState.key === resetKey ? pageState.page : initialPage, 1),
    totalPages,
  )
  const rangeStart = items.length ? (page - 1) * pageSize + 1 : 0
  const rangeEnd = Math.min(page * pageSize, items.length)
  const visibleItems = useMemo(
    () => items.slice((page - 1) * pageSize, page * pageSize),
    [items, page, pageSize],
  )

  useEffect(() => {
    setPageState((current) => {
      if (current.key === resetKey && current.page <= totalPages) return current
      return {
        key: resetKey,
        page: current.key === resetKey ? totalPages : Math.min(initialPage, totalPages),
      }
    })
  }, [initialPage, resetKey, totalPages])

  const setPage = useCallback((nextPage: number) => {
    setPageState({
      key: resetKey,
      page: Math.min(Math.max(nextPage, 1), totalPages),
    })
  }, [resetKey, totalPages])

  return {
    items: visibleItems,
    page,
    pageSize,
    totalItems: items.length,
    totalPages,
    rangeStart,
    rangeEnd,
    setPage,
  }
}
