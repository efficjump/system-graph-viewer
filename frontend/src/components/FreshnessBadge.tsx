import { Clock3, LoaderCircle, RefreshCw } from 'lucide-react'
import { formatDateTime } from '../lib/format'
import type { ProjectFreshness } from '../types/domain'
import { Badge } from './ui'

export interface FreshnessPresentation {
  label: string
  description: string
  tone: string
  state: 'fresh' | 'stale' | 'analyzing' | 'unknown'
}

export function presentFreshness(
  freshness?: ProjectFreshness,
  fallbackGeneratedAt?: string,
  isAnalyzing = false,
): FreshnessPresentation {
  if (isAnalyzing || freshness?.status.toLowerCase() === 'analyzing') {
    return {
      label: '분석 중',
      description: '현재 소스를 기준으로 새 스냅샷을 만들고 있습니다.',
      tone: 'teal',
      state: 'analyzing',
    }
  }

  const changedCount = freshness?.changedCount ?? 0
  const stale = freshness?.analysisRequired === true
    || freshness?.status.toLowerCase() === 'stale'
    || changedCount > 0
  if (stale) {
    return {
      label: changedCount > 0 ? `소스 ${changedCount}개 변경` : '분석 필요',
      description: freshness?.checkedAt
        ? `${formatDateTime(freshness.checkedAt)}에 확인한 결과입니다.`
        : '마지막 분석 이후 소스가 달라졌습니다.',
      tone: 'warning',
      state: 'stale',
    }
  }

  if (freshness?.status.toLowerCase() === 'fresh' || freshness?.analysisRequired === false) {
    return {
      label: '최신',
      description: freshness.lastAnalyzedAt
        ? `${formatDateTime(freshness.lastAnalyzedAt)} 분석 결과와 소스가 일치합니다.`
        : '현재 소스와 분석 결과가 일치합니다.',
      tone: 'success',
      state: 'fresh',
    }
  }

  return {
    label: '최신성 확인 전',
    description: fallbackGeneratedAt
      ? `표시 중인 스냅샷은 ${formatDateTime(fallbackGeneratedAt)}에 생성되었습니다.`
      : '분석을 실행하면 소스와 스냅샷의 최신성을 확인할 수 있습니다.',
    tone: 'muted',
    state: 'unknown',
  }
}

export function FreshnessBadge({
  freshness,
  fallbackGeneratedAt,
  isAnalyzing = false,
}: {
  freshness?: ProjectFreshness
  fallbackGeneratedAt?: string
  isAnalyzing?: boolean
}) {
  const presentation = presentFreshness(freshness, fallbackGeneratedAt, isAnalyzing)
  const Icon = presentation.state === 'analyzing'
    ? LoaderCircle
    : presentation.state === 'stale'
      ? RefreshCw
      : Clock3

  return (
    <Badge tone={presentation.tone} className="freshness-badge">
      <Icon
        className={presentation.state === 'analyzing' ? 'spin' : undefined}
        size={12}
        aria-hidden="true"
      />
      <span>{presentation.label}</span>
      <span className="sr-only">. {presentation.description}</span>
    </Badge>
  )
}
