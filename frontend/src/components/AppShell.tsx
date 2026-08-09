import {
  Activity,
  ChevronDown,
  ClipboardCheck,
  Database,
  FolderKanban,
  FolderTree,
  History,
  LayoutDashboard,
  Menu,
  Network,
  Play,
  Radar,
  Search,
  Settings,
  Sparkles,
  Square,
  SquareTerminal,
  Workflow,
  X,
} from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useWorkspace } from '../context/WorkspaceContext'
import { analysisStatusLabel, formatDateTime, humanizeToken } from '../lib/format'
import { systemGraphApi } from '../services/api'
import type { SystemNode } from '../types/domain'
import { AppErrorBoundary } from './AppErrorBoundary'
import { FreshnessBadge } from './FreshnessBadge'
import { Badge, Button, IconButton, InlineNotice } from './ui'

const navigation = [
  { to: '/projects', label: '프로젝트', icon: FolderKanban, exact: true },
  { to: '/workspace', label: '코드 워크스페이스', icon: FolderTree },
  { to: '/overview', label: '개요', icon: LayoutDashboard },
  { to: '/graph', label: '시스템 그래프', icon: Network },
  { to: '/catalog', label: '데이터 카탈로그', icon: Database },
  { to: '/queries', label: 'SQL 쿼리 스튜디오', icon: SquareTerminal },
  { to: '/flows', label: '요청 흐름', icon: Workflow },
  { to: '/insights', label: '영향도 · 발견사항', icon: Radar },
  { to: '/review', label: '검토 허브', icon: ClipboardCheck },
  { to: '/analyses', label: '분석 운영', icon: History },
]

export function AppShell() {
  const navigate = useNavigate()
  const location = useLocation()
  const isCodeWorkspace = location.pathname === '/workspace'
  const {
    projects,
    selectedProjectId,
    selectProject,
    snapshot,
    dataSource,
    notice,
    clearNotice,
    error,
    clearError,
    isAnalyzing,
    analysisProgress,
    freshness,
    startAnalysis,
    cancelAnalysis,
  } = useWorkspace()
  const [menuOpen, setMenuOpen] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [graphSearchNodes, setGraphSearchNodes] = useState<SystemNode[]>([])
  const searchRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    const handleShortcut = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        setSearchOpen(true)
      }
      if (event.key === 'Escape') {
        setSearchOpen(false)
        setMenuOpen(false)
      }
    }
    window.addEventListener('keydown', handleShortcut)
    return () => window.removeEventListener('keydown', handleShortcut)
  }, [])

  useEffect(() => {
    if (searchOpen) window.setTimeout(() => searchRef.current?.focus(), 20)
  }, [searchOpen])

  useEffect(() => {
    const normalized = query.trim()
    if (!normalized || !selectedProjectId || dataSource !== 'api') {
      setGraphSearchNodes([])
      return
    }
    const controller = new AbortController()
    const timeout = window.setTimeout(() => {
      void systemGraphApi.getGraph(selectedProjectId, {
        query: normalized,
        limit: 48,
        depth: 3,
      }, controller.signal).then((result) => {
        setGraphSearchNodes(result.matches.slice(0, 9))
      }).catch((cause: unknown) => {
        if (!(cause instanceof DOMException && cause.name === 'AbortError')) {
          setGraphSearchNodes([])
        }
      })
    }, 250)
    return () => {
      window.clearTimeout(timeout)
      controller.abort()
    }
  }, [dataSource, query, selectedProjectId])

  const searchResults = useMemo(() => {
    const normalized = query.trim().toLowerCase()
    if (!normalized || !snapshot) return []
    const values = [
      ...(dataSource === 'api' ? graphSearchNodes : snapshot.graph.nodes).map((node) => ({
        id: node.id,
        label: node.label,
        meta: `${node.layer ?? 'Other'} · ${humanizeToken(node.kind)}`,
        href: `/graph?node=${encodeURIComponent(node.id)}`,
        icon: Network,
      })),
      ...snapshot.tables.map((table) => ({
        id: table.id,
        label: `${table.schema}.${table.name}`,
        meta: `${table.columns.length}개 컬럼 · ${table.comment ?? '테이블'}`,
        href: `/catalog?table=${encodeURIComponent(table.id)}`,
        icon: Database,
      })),
      ...snapshot.flows.map((flow) => ({
        id: flow.id,
        label: flow.name,
        meta: `${flow.method ?? 'EVENT'} ${flow.entrypoint}`,
        href: `/flows?flow=${encodeURIComponent(flow.id)}`,
        icon: Workflow,
      })),
    ]
    return values
      .filter((item) => `${item.label} ${item.meta}`.toLowerCase().includes(normalized))
      .slice(0, 9)
  }, [dataSource, graphSearchNodes, query, snapshot])

  const openResult = (href: string) => {
    navigate(href)
    setSearchOpen(false)
    setQuery('')
  }

  const switchProject = (projectId: string) => {
    navigate({ pathname: location.pathname, search: '' }, { replace: true })
    setSearchOpen(false)
    setQuery('')
    setGraphSearchNodes([])
    selectProject(projectId)
  }

  return (
    <div className={`app-shell ${isCodeWorkspace ? 'app-shell--workspace' : ''}`}>
      <a className="skip-link" href="#main-content">본문으로 건너뛰기</a>
      <aside className={`sidebar ${menuOpen ? 'is-open' : ''}`} aria-label="주 탐색">
        <div className="brand">
          <div className="brand__mark"><Activity size={20} /></div>
          <div>
            <strong>Atlascope</strong>
            <span>System Intelligence</span>
          </div>
          <IconButton className="sidebar__close" label="메뉴 닫기" onClick={() => setMenuOpen(false)}>
            <X size={18} />
          </IconButton>
        </div>

        <nav className="primary-nav">
          <span className="nav-label">Workspace</span>
          {navigation.map((item) => {
            const Icon = item.icon
            return (
              <NavLink
                end={item.exact}
                key={item.to}
                to={item.to}
                aria-label={item.label}
                title={item.label}
                onClick={() => setMenuOpen(false)}
                className={({ isActive }) => (isActive ? 'is-active' : '')}
              >
                <Icon size={18} />
                <span>{item.label}</span>
              </NavLink>
            )
          })}
        </nav>

        <div className="sidebar__status">
          <div className="sidebar__status-top">
            <span>분석 상태</span>
            <Badge tone={snapshot?.project.status === 'completed' ? 'success' : snapshot?.project.status === 'failed' ? 'danger' : 'warning'}>
              {analysisStatusLabel(snapshot?.project.status)}
            </Badge>
          </div>
          <strong>{snapshot?.graph.bounds.totalNodes ?? 0}개 구성 요소 탐색 중</strong>
          <span>{snapshot ? formatDateTime(snapshot.generatedAt) : '스냅샷 준비 중'}</span>
        </div>
      </aside>

      {menuOpen && <button className="sidebar-scrim" aria-label="메뉴 닫기" onClick={() => setMenuOpen(false)} />}

      <div className="app-main">
        <header className="topbar">
          <div className="topbar__start">
            <IconButton className="menu-trigger" label="메뉴 열기" onClick={() => setMenuOpen(true)}>
              <Menu size={19} />
            </IconButton>
            <label className="project-switcher">
              <span className="sr-only">프로젝트 선택</span>
              <select
                value={selectedProjectId ?? ''}
                onChange={(event) => switchProject(event.target.value)}
              >
                {projects.map((project) => <option value={project.id} key={project.id}>{project.name}</option>)}
              </select>
              <ChevronDown size={15} aria-hidden="true" />
            </label>
            <Badge tone={dataSource === 'api' ? 'success' : 'demo'}>
              {dataSource === 'api' ? 'LIVE' : 'DEMO'}
            </Badge>
            <FreshnessBadge
              freshness={freshness}
              fallbackGeneratedAt={snapshot?.generatedAt}
              isAnalyzing={isAnalyzing}
            />
          </div>

          <div className="topbar__actions">
            <button className="global-search" onClick={() => setSearchOpen(true)} aria-label="전체 검색 열기">
              <Search size={16} />
              <span>구성 요소, 테이블, 흐름 검색</span>
              <kbd>⌘ K</kbd>
            </button>
            <IconButton label="분석 운영" onClick={() => navigate('/analyses')}>
              <Settings size={17} />
            </IconButton>
            <Button
              variant={isAnalyzing ? 'danger' : 'primary'}
              onClick={() => void (isAnalyzing ? cancelAnalysis() : startAnalysis())}
              disabled={!selectedProjectId}
            >
              {isAnalyzing ? <Square size={14} fill="currentColor" /> : <Play size={15} fill="currentColor" />}
              {isAnalyzing
                ? analysisProgress
                  ? `분석 취소 · ${analysisProgress.progress}%`
                  : '분석 취소'
                : '분석 실행'}
            </Button>
          </div>
        </header>

        {notice && (
          <div className="notice-slot">
            <InlineNotice tone={dataSource === 'demo' ? 'warning' : 'success'} onClose={clearNotice}>
              {notice}
            </InlineNotice>
          </div>
        )}
        {error && (
          <div className="notice-slot">
            <InlineNotice tone="danger" onClose={clearError}>
              {error}
            </InlineNotice>
          </div>
        )}

        <main className={`page-content ${isCodeWorkspace ? 'page-content--workspace' : ''}`} id="main-content">
          <AppErrorBoundary resetKey={`${location.key}:${selectedProjectId ?? ''}`}>
            <Outlet />
          </AppErrorBoundary>
        </main>
      </div>

      {searchOpen && (
        <div className="command-overlay" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) setSearchOpen(false)
        }}>
          <section className="command-palette" role="dialog" aria-modal="true" aria-label="전체 검색">
            <div className="command-palette__input">
              <Search size={19} />
              <input
                ref={searchRef}
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                placeholder="예: OrderService, orders, 주문 생성"
                aria-label="검색어"
                onKeyDown={(event) => {
                  if (event.key === 'Enter' && query.trim()) {
                    event.preventDefault()
                    openResult(`/flows?q=${encodeURIComponent(query.trim())}`)
                  }
                }}
              />
              <kbd>ESC</kbd>
            </div>
            <div className="command-palette__results">
              {!query && (
                <div className="command-hint">
                  <Search size={24} />
                  <p>코드에서 발견한 모든 구성 요소를 한 번에 찾아보세요.</p>
                </div>
              )}
              {query && (
                <button
                  className="command-result--feature-search"
                  onClick={() => openResult(`/flows?q=${encodeURIComponent(query.trim())}`)}
                >
                  <span className="command-result__icon"><Sparkles size={17} /></span>
                  <span>
                    <strong>“{query}” 기능을 자연어로 찾기</strong>
                    <small>요청 흐름의 핸들러·서비스·SQL·테이블 근거에서 검색</small>
                  </span>
                  <span className="command-result__open">Enter</span>
                </button>
              )}
              {searchResults.map((item) => {
                const Icon = item.icon
                return (
                  <button key={`${item.href}-${item.id}`} onClick={() => openResult(item.href)}>
                    <span className="command-result__icon"><Icon size={17} /></span>
                    <span>
                      <strong>{item.label}</strong>
                      <small>{item.meta}</small>
                    </span>
                    <span className="command-result__open">열기</span>
                  </button>
                )
              })}
            </div>
          </section>
        </div>
      )}
    </div>
  )
}
