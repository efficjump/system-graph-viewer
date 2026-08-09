import type { AnalysisStatus, Severity } from '../types/domain'

export const numberFormatter = new Intl.NumberFormat('ko-KR', { notation: 'compact', maximumFractionDigits: 1 })
export const fullNumberFormatter = new Intl.NumberFormat('ko-KR')

export function formatNumber(value?: number): string {
  return value === undefined ? '—' : numberFormatter.format(value)
}

export function formatDateTime(value?: string): string {
  if (!value) return '아직 분석하지 않음'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('ko-KR', {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}

export function formatDuration(seconds?: number): string {
  if (seconds === undefined) return '—'
  const roundedSeconds = Math.max(0, Math.round(seconds))
  const minutes = Math.floor(roundedSeconds / 60)
  const remain = roundedSeconds % 60
  return minutes ? `${minutes}분 ${remain}초` : `${remain}초`
}

export function formatConfidence(value?: number): string {
  return value === undefined ? '근거 없음' : `${Math.round(value * 100)}%`
}

export function severityLabel(severity: Severity): string {
  return {
    critical: '치명적',
    high: '높음',
    medium: '보통',
    low: '낮음',
    info: '정보',
  }[severity]
}

export function analysisStatusLabel(status?: AnalysisStatus | 'not_analyzed'): string {
  if (!status) return '준비 중'
  return {
    queued: '대기 중',
    running: '분석 중',
    completed: '완료',
    partial: '부분 완료',
    unsupported: '미지원',
    failed: '실패',
    cancelled: '취소됨',
    not_analyzed: '분석 전',
  }[status]
}

export function humanizeToken(value: string): string {
  return value
    .replace(/[_-]+/g, ' ')
    .toLowerCase()
    .replace(/^\w/, (letter) => letter.toUpperCase())
}

export function pluralizeKorean(value: number, label: string): string {
  return `${fullNumberFormatter.format(value)}${label}`
}
