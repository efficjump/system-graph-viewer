import type { ButtonHTMLAttributes, HTMLAttributes, PropsWithChildren, ReactNode } from 'react'
import {
  AlertCircle,
  ArrowUpRight,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  CircleHelp,
  FileCode2,
  Inbox,
  LoaderCircle,
  RefreshCw,
  X,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { formatConfidence, humanizeToken, severityLabel } from '../lib/format'
import type { Derivation, Evidence, Severity } from '../types/domain'

type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger'

export function Button({
  variant = 'secondary',
  className = '',
  children,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: ButtonVariant }) {
  return (
    <button className={`button button--${variant} ${className}`} {...props}>
      {children}
    </button>
  )
}

export function IconButton({
  label,
  className = '',
  children,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & { label: string }) {
  return (
    <button className={`icon-button ${className}`} aria-label={label} title={label} {...props}>
      {children}
    </button>
  )
}

export function PageHeader({
  eyebrow,
  title,
  description,
  actions,
}: {
  eyebrow?: string
  title: string
  description?: string
  actions?: ReactNode
}) {
  return (
    <header className="page-header">
      <div>
        {eyebrow && <div className="eyebrow">{eyebrow}</div>}
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className="page-header__actions">{actions}</div>}
    </header>
  )
}

export function Card({
  className = '',
  children,
  ...props
}: PropsWithChildren<HTMLAttributes<HTMLElement>>) {
  return (
    <section className={`card ${className}`} {...props}>
      {children}
    </section>
  )
}

export function Badge({
  children,
  tone = 'neutral',
  className = '',
}: PropsWithChildren<{ tone?: string; className?: string }>) {
  return <span className={`badge badge--${tone} ${className}`}>{children}</span>
}

export function SeverityBadge({ severity }: { severity: Severity }) {
  return <Badge tone={severity}>{severityLabel(severity)}</Badge>
}

export function ConfidenceBadge({ value, compact = false }: { value?: number; compact?: boolean }) {
  const tone = value === undefined ? 'muted' : value >= 0.9 ? 'success' : value >= 0.75 ? 'warning' : 'danger'
  return (
    <Badge tone={tone} className="confidence-badge" >
      {!compact && <span>신뢰도</span>} {formatConfidence(value)}
    </Badge>
  )
}

export function DerivationBadge({ value }: { value: Derivation }) {
  const tone = value === 'DECLARED' ? 'navy' : value === 'STATIC' ? 'teal' : value === 'INFERRED' ? 'coral' : value === 'OBSERVED' ? 'success' : 'neutral'
  return <Badge tone={tone}>{humanizeToken(value)}</Badge>
}

export function workspaceEvidenceHref(evidence: Pick<Evidence, 'path' | 'startLine'>): string {
  const parameters = new URLSearchParams({ file: evidence.path })
  if (evidence.startLine !== undefined) {
    parameters.set('line', String(evidence.startLine))
  }
  return `/workspace?${parameters.toString()}`
}

export function EvidenceList({ items, compact = false }: { items?: Evidence[]; compact?: boolean }) {
  if (!items?.length) {
    return <div className="evidence-empty"><CircleHelp size={14} /> 연결된 근거가 없습니다.</div>
  }
  return (
    <div className={`evidence-list ${compact ? 'evidence-list--compact' : ''}`}>
      {items.map((item) => (
        <Link
          className="evidence-item"
          key={item.id}
          to={workspaceEvidenceHref(item)}
          aria-label={`${item.path}${item.startLine ? ` ${item.startLine}행` : ''} 코드에서 열기`}
        >
          <div className="evidence-item__icon"><FileCode2 size={15} /></div>
          <div className="evidence-item__content">
            <div className="evidence-item__path" title={item.path}>
              {item.path}
              {item.startLine ? `:${item.startLine}` : ''}
            </div>
            {!compact && item.excerpt && <code>{item.excerpt}</code>}
            {!compact && item.detector && <span className="evidence-item__detector">{item.detector}</span>}
          </div>
          <ArrowUpRight className="evidence-item__open" size={13} aria-hidden="true" />
        </Link>
      ))}
    </div>
  )
}

export function EmptyState({
  icon = <Inbox size={24} />,
  title,
  description,
  action,
}: {
  icon?: ReactNode
  title: string
  description?: string
  action?: ReactNode
}) {
  return (
    <div className="empty-state">
      <div className="empty-state__icon">{icon}</div>
      <h3>{title}</h3>
      {description && <p>{description}</p>}
      {action}
    </div>
  )
}

export function LoadingState({ label = '분석 결과를 불러오는 중입니다.' }: { label?: string }) {
  return (
    <div className="loading-state" role="status">
      <LoaderCircle className="spin" size={24} />
      <span>{label}</span>
    </div>
  )
}

export function InlineNotice({
  tone = 'info',
  children,
  onClose,
}: PropsWithChildren<{ tone?: 'info' | 'warning' | 'danger' | 'success'; onClose?: () => void }>) {
  const Icon = tone === 'warning' ? CircleAlert : tone === 'danger' ? AlertCircle : tone === 'success' ? CheckCircle2 : CircleHelp
  return (
    <div className={`inline-notice inline-notice--${tone}`} role={tone === 'danger' ? 'alert' : 'status'}>
      <Icon size={17} />
      <div>{children}</div>
      {onClose && (
        <IconButton label="알림 닫기" onClick={onClose}>
          <X size={15} />
        </IconButton>
      )}
    </div>
  )
}

export function ErrorState({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <EmptyState
      icon={<AlertCircle size={25} />}
      title="화면을 준비하지 못했습니다."
      description={message}
      action={onRetry && (
        <Button onClick={onRetry}>
          <RefreshCw size={15} /> 다시 시도
        </Button>
      )}
    />
  )
}

export function ListRowButton({
  selected,
  children,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & { selected?: boolean }) {
  return (
    <button
      className={`list-row-button ${selected ? 'is-selected' : ''}`}
      aria-pressed={selected}
      {...props}
    >
      <div>{children}</div>
      <ChevronRight size={16} aria-hidden="true" />
    </button>
  )
}

export function SegmentedControl<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string
  value: T
  options: { value: T; label: string; count?: number }[]
  onChange: (value: T) => void
}) {
  return (
    <div className="segmented" role="group" aria-label={label}>
      {options.map((option) => (
        <button
          key={option.value}
          className={value === option.value ? 'is-selected' : ''}
          aria-pressed={value === option.value}
          onClick={() => onChange(option.value)}
        >
          {option.label}
          {option.count !== undefined && <span>{option.count}</span>}
        </button>
      ))}
    </div>
  )
}

export function Pagination({
  page,
  pageSize,
  totalItems,
  onPageChange,
  label = '목록',
}: {
  page: number
  pageSize: number
  totalItems: number
  onPageChange: (page: number) => void
  label?: string
}) {
  const totalPages = Math.max(1, Math.ceil(totalItems / pageSize))
  if (totalPages <= 1) return null

  const rangeStart = (page - 1) * pageSize + 1
  const rangeEnd = Math.min(page * pageSize, totalItems)
  const pageCandidates = [...new Set([1, page - 1, page, page + 1, totalPages])]
    .filter((item) => item >= 1 && item <= totalPages)
    .sort((left, right) => left - right)
  const pageItems: Array<number | 'ellipsis'> = []

  pageCandidates.forEach((item, index) => {
    const previous = pageCandidates[index - 1]
    if (previous !== undefined && item - previous > 1) pageItems.push('ellipsis')
    pageItems.push(item)
  })

  return (
    <nav className="pagination" aria-label={`${label} 페이지`}>
      <span className="pagination__summary">
        <strong>{rangeStart}–{rangeEnd}</strong>
        <span>/ {totalItems}</span>
      </span>
      <div className="pagination__controls">
        <button
          className="pagination__direction"
          aria-label="이전 페이지"
          disabled={page <= 1}
          onClick={() => onPageChange(page - 1)}
        >
          <ChevronLeft size={15} />
        </button>
        {pageItems.map((item, index) => item === 'ellipsis' ? (
          <span className="pagination__ellipsis" aria-hidden="true" key={`ellipsis-${index}`}>…</span>
        ) : (
          <button
            className={item === page ? 'is-current' : ''}
            aria-label={`${item}페이지`}
            aria-current={item === page ? 'page' : undefined}
            key={item}
            onClick={() => onPageChange(item)}
          >
            {item}
          </button>
        ))}
        <button
          className="pagination__direction"
          aria-label="다음 페이지"
          disabled={page >= totalPages}
          onClick={() => onPageChange(page + 1)}
        >
          <ChevronRight size={15} />
        </button>
      </div>
    </nav>
  )
}

export function KeyValueList({ items }: { items: { label: string; value: ReactNode }[] }) {
  return (
    <dl className="key-value-list">
      {items.map((item) => (
        <div key={item.label}>
          <dt>{item.label}</dt>
          <dd>{item.value}</dd>
        </div>
      ))}
    </dl>
  )
}
