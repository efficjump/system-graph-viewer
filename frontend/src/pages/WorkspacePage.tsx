import {
  Bot,
  BotMessageSquare,
  ChevronDown,
  ChevronRight,
  CircleAlert,
  Code2,
  FileCode2,
  FileText,
  Folder,
  FolderOpen,
  LoaderCircle,
  MessageSquareText,
  PanelLeftClose,
  PanelLeftOpen,
  PanelRightClose,
  PanelRightOpen,
  RefreshCw,
  Send,
  X,
} from 'lucide-react'
import {
  type FormEvent,
  type KeyboardEvent,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { EmptyState, IconButton } from '../components/ui'
import { useWorkspace } from '../context/WorkspaceContext'
import { systemGraphApi } from '../services/api'
import type {
  AssistantSource,
  AssistantStatus,
  WorkspaceFileContent,
  WorkspaceFileEntry,
} from '../types/domain'

interface DirectoryState {
  children?: WorkspaceFileEntry[]
  expanded: boolean
  loading: boolean
  error?: string
}

interface EditorTab {
  path: string
  name: string
  content?: WorkspaceFileContent
  loading: boolean
  error?: string
}

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  model?: string
  grounded?: boolean
  sources?: AssistantSource[]
}

type MobilePanel = 'explorer' | 'editor' | 'assistant'
const CODE_LINE_HEIGHT = 17.5
const CODE_LINE_BUFFER = 24
const CODE_VERTICAL_PADDING = 73
const CODE_LINE_RENDER_LIMIT = 4096

function errorMessage(cause: unknown, fallback: string): string {
  if (cause instanceof DOMException && cause.name === 'TimeoutError') {
    return '응답 제한 시간이 초과되었습니다. 서버 상태를 확인한 뒤 다시 시도해 주세요.'
  }
  return cause instanceof Error ? cause.message : fallback
}

function fileSize(size?: number): string {
  if (size === undefined || Number.isNaN(size)) return '크기 정보 없음'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(size < 10240 ? 1 : 0)} KB`
  return `${(size / (1024 * 1024)).toFixed(1)} MB`
}

function tabDomId(path: string): string {
  return `workspace-tab-${encodeURIComponent(path)}`
}

function panelDomId(path: string): string {
  return `workspace-panel-${encodeURIComponent(path)}`
}

export function parseWorkspaceLine(value: string | null): number | undefined {
  if (!value || !/^\d+$/.test(value)) return undefined
  const parsed = Number(value)
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : undefined
}

function FileTree({
  entries,
  directories,
  activePath,
  depth = 0,
  focusedPath,
  onToggleDirectory,
  onFocusPath,
  onOpenFile,
}: {
  entries: WorkspaceFileEntry[]
  directories: Record<string, DirectoryState>
  activePath: string | null
  depth?: number
  focusedPath: string | null
  onToggleDirectory: (path: string) => void
  onFocusPath: (path: string) => void
  onOpenFile: (path: string) => void
}) {
  const orderedEntries = useMemo(
    () => [...entries].sort((left, right) => {
      if (left.type !== right.type) return left.type === 'DIRECTORY' ? -1 : 1
      return left.name.localeCompare(right.name, 'ko')
    }),
    [entries],
  )

  const handleKeyDown = (
    event: KeyboardEvent<HTMLButtonElement>,
    entry: WorkspaceFileEntry,
  ) => {
    const tree = event.currentTarget.closest('[role="tree"]')
    const rows = tree ? [...tree.querySelectorAll<HTMLButtonElement>('[role="treeitem"]')] : []
    const currentIndex = rows.indexOf(event.currentTarget)
    const currentLevel = Number(event.currentTarget.getAttribute('aria-level') ?? 1)
    const focusRow = (row?: HTMLButtonElement) => row?.focus()

    if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Home' || event.key === 'End') {
      event.preventDefault()
      const nextIndex = event.key === 'Home'
        ? 0
        : event.key === 'End'
          ? rows.length - 1
          : Math.min(Math.max(currentIndex + (event.key === 'ArrowDown' ? 1 : -1), 0), rows.length - 1)
      focusRow(rows[nextIndex])
      return
    }

    if (entry.type === 'DIRECTORY') {
      const state = directories[entry.path]
      if (event.key === 'ArrowRight' && !state?.expanded) {
        event.preventDefault()
        onToggleDirectory(entry.path)
      } else if (event.key === 'ArrowRight' && state?.expanded) {
        event.preventDefault()
        const firstChild = rows[currentIndex + 1]
        if (Number(firstChild?.getAttribute('aria-level') ?? 0) > currentLevel) {
          focusRow(firstChild)
        }
      } else if (event.key === 'ArrowLeft' && state?.expanded) {
        event.preventDefault()
        onToggleDirectory(entry.path)
      } else if (event.key === 'ArrowLeft') {
        event.preventDefault()
        const parent = rows
          .slice(0, currentIndex)
          .reverse()
          .find((row) => Number(row.getAttribute('aria-level') ?? 0) === currentLevel - 1)
        focusRow(parent)
      } else if (event.key === 'Enter' || event.key === ' ') {
        event.preventDefault()
        onToggleDirectory(entry.path)
      }
    } else {
      if (event.key === 'ArrowLeft') {
        event.preventDefault()
        const parent = rows
          .slice(0, currentIndex)
          .reverse()
          .find((row) => Number(row.getAttribute('aria-level') ?? 0) === currentLevel - 1)
        focusRow(parent)
      } else if (event.key === 'Enter' || event.key === ' ') {
        event.preventDefault()
        onOpenFile(entry.path)
      }
    }
  }

  return (
    <>
      {orderedEntries.map((entry) => {
        const isDirectory = entry.type === 'DIRECTORY'
        const directory = directories[entry.path]
        const expanded = Boolean(directory?.expanded)
        const FolderIcon = expanded ? FolderOpen : Folder
        return (
          <div className="workspace-tree__item" key={entry.path}>
            <button
              type="button"
              role="treeitem"
              aria-level={depth + 1}
              aria-expanded={isDirectory ? expanded : undefined}
              aria-selected={!isDirectory && activePath === entry.path}
              className={`workspace-tree__row ${activePath === entry.path ? 'is-selected' : ''}`}
              tabIndex={focusedPath === entry.path ? 0 : -1}
              style={{ paddingInlineStart: `${8 + depth * 14}px` }}
              title={entry.path}
              onClick={() => isDirectory ? onToggleDirectory(entry.path) : onOpenFile(entry.path)}
              onFocus={() => onFocusPath(entry.path)}
              onKeyDown={(event) => handleKeyDown(event, entry)}
            >
              <span className="workspace-tree__chevron" aria-hidden="true">
                {isDirectory && (expanded ? <ChevronDown size={13} /> : <ChevronRight size={13} />)}
              </span>
              {isDirectory
                ? <FolderIcon className="workspace-tree__folder" size={15} />
                : <FileCode2 className="workspace-tree__file" size={14} />}
              <span>{entry.name}</span>
            </button>
            {isDirectory && expanded && (
              <div className="workspace-tree__group" role="group">
                {directory?.loading && (
                  <div className="workspace-tree__state" style={{ paddingInlineStart: `${34 + depth * 14}px` }}>
                    <LoaderCircle className="spin" size={13} /> 불러오는 중
                  </div>
                )}
                {directory?.error && (
                  <div className="workspace-tree__state workspace-tree__state--error" style={{ paddingInlineStart: `${34 + depth * 14}px` }}>
                    <CircleAlert size={13} /> {directory.error}
                  </div>
                )}
                {!directory?.loading && !directory?.error && directory?.children?.length === 0 && (
                  <div className="workspace-tree__state" style={{ paddingInlineStart: `${34 + depth * 14}px` }}>
                    빈 폴더
                  </div>
                )}
                {directory?.children && (
                  <FileTree
                    entries={directory.children}
                    directories={directories}
                    activePath={activePath}
                    depth={depth + 1}
                    focusedPath={focusedPath}
                    onToggleDirectory={onToggleDirectory}
                    onFocusPath={onFocusPath}
                    onOpenFile={onOpenFile}
                  />
                )}
              </div>
            )}
          </div>
        )
      })}
    </>
  )
}

export function WorkspacePage() {
  const { projects, selectedProjectId } = useWorkspace()
  const [searchParams] = useSearchParams()
  const project = projects.find((item) => item.id === selectedProjectId)
  const [directories, setDirectories] = useState<Record<string, DirectoryState>>({})
  const [rootProjectId, setRootProjectId] = useState<string>()
  const [tabs, setTabs] = useState<EditorTab[]>([])
  const [activePath, setActivePath] = useState<string | null>(null)
  const [focusedTreePath, setFocusedTreePath] = useState<string | null>(null)
  const [focusLine, setFocusLine] = useState<number>()
  const [selectedText, setSelectedText] = useState('')
  const [treeVisible, setTreeVisible] = useState(true)
  const [assistantVisible, setAssistantVisible] = useState(true)
  const [mobilePanel, setMobilePanel] = useState<MobilePanel>('editor')
  const [assistantStatus, setAssistantStatus] = useState<AssistantStatus>()
  const [assistantStatusError, setAssistantStatusError] = useState<string>()
  const [messagesByProject, setMessagesByProject] = useState<Record<string, ChatMessage[]>>({})
  const [question, setQuestion] = useState('')
  const [assistantError, setAssistantError] = useState<string>()
  const [isAsking, setIsAsking] = useState(false)
  const [codeViewport, setCodeViewport] = useState({ scrollTop: 0, height: 600 })
  const activeProjectRef = useRef(selectedProjectId)
  const contentSequence = useRef(0)
  const contentRequestByPath = useRef(new Map<string, number>())
  const contentControllers = useRef(new Map<string, AbortController>())
  const assistantController = useRef<AbortController>()
  const codeRef = useRef<HTMLDivElement>(null)
  const codeScrollFrame = useRef<number>()
  const conversationEndRef = useRef<HTMLDivElement>(null)
  const openedDeepLinkRef = useRef<string>()

  activeProjectRef.current = selectedProjectId
  const requestedFile = searchParams.get('file')?.trim() ?? ''
  const requestedLine = parseWorkspaceLine(searchParams.get('line'))
  const activeTab = tabs.find((tab) => tab.path === activePath)
  const messages = selectedProjectId ? messagesByProject[selectedProjectId] ?? [] : []
  const codeLines = useMemo(
    () => activeTab?.content?.content.split('\n') ?? [],
    [activeTab?.content?.content],
  )
  const hasCappedCodeLines = useMemo(
    () => codeLines.some((line) => line.length > CODE_LINE_RENDER_LIMIT),
    [codeLines],
  )
  const maximumCodeColumns = useMemo(
    () => codeLines.reduce((maximum, line) => {
      const expanded = line.slice(0, CODE_LINE_RENDER_LIMIT).replace(/\t/g, '    ')
      const wideCharacters = [...expanded].reduce(
        (count, character) => count + ((character.codePointAt(0) ?? 0) > 255 ? 1 : 0),
        0,
      )
      return Math.max(maximum, expanded.length + wideCharacters)
    }, 0),
    [codeLines],
  )
  const visibleCodeWindow = useMemo(() => {
    const lineCount = codeLines.length
    const start = Math.max(
      0,
      Math.floor(codeViewport.scrollTop / CODE_LINE_HEIGHT) - CODE_LINE_BUFFER,
    )
    const count = Math.ceil(codeViewport.height / CODE_LINE_HEIGHT) + CODE_LINE_BUFFER * 2
    const end = Math.min(lineCount, start + count)
    return {
      start,
      lines: codeLines.slice(start, end),
    }
  }, [codeLines, codeViewport])

  const loadAssistantStatus = useCallback(async () => {
    setAssistantStatusError(undefined)
    try {
      setAssistantStatus(await systemGraphApi.getAssistantStatus())
    } catch (cause) {
      setAssistantStatus(undefined)
      setAssistantStatusError(errorMessage(cause, 'AI 연결 상태를 확인하지 못했습니다.'))
    }
  }, [])

  useEffect(() => {
    void loadAssistantStatus()
  }, [loadAssistantStatus])

  const loadDirectory = useCallback(async (path: string) => {
    const projectId = selectedProjectId
    if (!projectId) return
    setDirectories((current) => ({
      ...current,
      [path]: {
        ...current[path],
        expanded: path === '' || current[path]?.expanded === true,
        loading: true,
        error: undefined,
      },
    }))
    try {
      const children = await systemGraphApi.listWorkspaceFiles(projectId, path)
      if (activeProjectRef.current !== projectId) return
      if (path === '') {
        setRootProjectId(projectId)
        setFocusedTreePath(children[0]?.path ?? null)
      }
      setDirectories((current) => ({
        ...current,
        [path]: {
          ...current[path],
          children,
          expanded: path === '' || current[path]?.expanded === true,
          loading: false,
          error: undefined,
        },
      }))
    } catch (cause) {
      if (activeProjectRef.current !== projectId) return
      if (path === '') setRootProjectId(projectId)
      setDirectories((current) => ({
        ...current,
        [path]: {
          ...current[path],
          expanded: path === '' || current[path]?.expanded === true,
          loading: false,
          error: errorMessage(cause, '폴더를 읽지 못했습니다.'),
        },
      }))
    }
  }, [selectedProjectId])

  useEffect(() => {
    contentControllers.current.forEach((controller) => controller.abort())
    contentControllers.current.clear()
    contentRequestByPath.current.clear()
    assistantController.current?.abort()
    setDirectories({})
    setRootProjectId(undefined)
    setTabs([])
    setActivePath(null)
    setFocusedTreePath(null)
    setFocusLine(undefined)
    setSelectedText('')
    setQuestion('')
    setAssistantError(undefined)
    setIsAsking(false)
    if (selectedProjectId) void loadDirectory('')
  }, [loadDirectory, selectedProjectId])

  useEffect(() => () => {
    contentControllers.current.forEach((controller) => controller.abort())
    assistantController.current?.abort()
    if (codeScrollFrame.current !== undefined) cancelAnimationFrame(codeScrollFrame.current)
  }, [])

  useEffect(() => {
    if (!focusLine || !activeTab?.content) return
    const timer = window.setTimeout(() => {
      const viewer = codeRef.current
      if (!viewer) return
      const targetLine = Math.min(Math.max(focusLine, 1), Math.max(codeLines.length, 1))
      viewer.scrollTo({
        top: Math.max(
          0,
          (targetLine - 1) * CODE_LINE_HEIGHT - viewer.clientHeight / 2,
        ),
        behavior: 'smooth',
      })
    }, 20)
    return () => window.clearTimeout(timer)
  }, [activeTab?.content, activePath, codeLines.length, focusLine])

  const updateCodeViewport = useCallback((viewer: HTMLDivElement) => {
    if (codeScrollFrame.current !== undefined) cancelAnimationFrame(codeScrollFrame.current)
    const scrollTop = viewer.scrollTop
    const height = viewer.clientHeight
    codeScrollFrame.current = requestAnimationFrame(() => {
      setCodeViewport({
        scrollTop,
        height,
      })
      codeScrollFrame.current = undefined
    })
  }, [])

  useEffect(() => {
    const viewer = codeRef.current
    if (!viewer) {
      setCodeViewport((current) => ({ ...current, scrollTop: 0 }))
      return
    }
    viewer.scrollTo({
      top: 0,
      left: 0,
      behavior: 'auto',
    })
    const syncViewport = () => {
      setCodeViewport({
        scrollTop: viewer.scrollTop,
        height: viewer.clientHeight || 600,
      })
    }
    syncViewport()
    const observer = new ResizeObserver(syncViewport)
    observer.observe(viewer)
    return () => observer.disconnect()
  }, [activePath, activeTab?.content])

  useEffect(() => {
    conversationEndRef.current?.scrollIntoView({ block: 'nearest' })
  }, [isAsking, messages.length])

  useEffect(() => {
    const firstRootEntry = directories['']?.children?.[0]
    if (!focusedTreePath && firstRootEntry) {
      setFocusedTreePath(firstRootEntry.path)
    }
  }, [directories, focusedTreePath])

  const toggleDirectory = (path: string) => {
    const current = directories[path]
    if (current?.expanded) {
      setDirectories((values) => ({
        ...values,
        [path]: { ...values[path], expanded: false },
      }))
      return
    }
    setDirectories((values) => ({
      ...values,
      [path]: {
        ...values[path],
        expanded: true,
        loading: values[path]?.loading ?? false,
      },
    }))
    if (!current?.children || current.error) void loadDirectory(path)
  }

  const openFile = useCallback(async (path: string, line?: number) => {
    const projectId = selectedProjectId
    if (!projectId) return
    setActivePath(path)
    setFocusLine(line)
    setSelectedText('')
    setMobilePanel('editor')
    const existing = tabs.find((tab) => tab.path === path)
    if (existing?.content || (existing?.loading && !existing.error)) return

    const name = path.split('/').at(-1) || path
    setTabs((current) => current.some((tab) => tab.path === path)
      ? current.map((tab) => tab.path === path ? { ...tab, loading: true, error: undefined } : tab)
      : [...current, { path, name, loading: true }])

    const requestSequence = ++contentSequence.current
    contentRequestByPath.current.set(path, requestSequence)
    contentControllers.current.get(path)?.abort()
    const controller = new AbortController()
    contentControllers.current.set(path, controller)

    try {
      const content = await systemGraphApi.getWorkspaceFile(projectId, path, controller.signal)
      if (
        activeProjectRef.current !== projectId
        || contentRequestByPath.current.get(path) !== requestSequence
      ) return
      setTabs((current) => current.map((tab) => tab.path === path
        ? { ...tab, name: content.name, content, loading: false, error: undefined }
        : tab))
    } catch (cause) {
      if (controller.signal.aborted || contentRequestByPath.current.get(path) !== requestSequence) return
      setTabs((current) => current.map((tab) => tab.path === path
        ? { ...tab, loading: false, error: errorMessage(cause, '파일을 읽지 못했습니다.') }
        : tab))
    } finally {
      if (contentRequestByPath.current.get(path) === requestSequence) {
        contentControllers.current.delete(path)
      }
    }
  }, [selectedProjectId, tabs])

  useEffect(() => {
    if (!selectedProjectId || rootProjectId !== selectedProjectId || !requestedFile) return
    const deepLinkKey = `${selectedProjectId}\u0000${requestedFile}\u0000${requestedLine ?? ''}`
    if (openedDeepLinkRef.current === deepLinkKey) return
    openedDeepLinkRef.current = deepLinkKey
    void openFile(requestedFile, requestedLine)
  }, [openFile, requestedFile, requestedLine, rootProjectId, selectedProjectId])

  const activateTab = (path: string) => {
    setActivePath(path)
    setFocusLine(undefined)
    setSelectedText('')
    setMobilePanel('editor')
  }

  const closeTab = (path: string, restoreFocus = false) => {
    contentControllers.current.get(path)?.abort()
    contentControllers.current.delete(path)
    contentRequestByPath.current.delete(path)
    const index = tabs.findIndex((tab) => tab.path === path)
    const remaining = tabs.filter((tab) => tab.path !== path)
    const nextActivePath = activePath === path
      ? remaining[Math.min(index, remaining.length - 1)]?.path ?? null
      : activePath

    setTabs(remaining)
    if (activePath === path) {
      setActivePath(nextActivePath)
      setFocusLine(undefined)
      setSelectedText('')
    }
    if (restoreFocus && nextActivePath) {
      window.requestAnimationFrame(() => document.getElementById(tabDomId(nextActivePath))?.focus())
    }
  }

  const handleTabKeyDown = (event: KeyboardEvent<HTMLButtonElement>, path: string) => {
    const index = tabs.findIndex((tab) => tab.path === path)
    if (
      event.key === 'ArrowRight'
      || event.key === 'ArrowLeft'
      || event.key === 'Home'
      || event.key === 'End'
      || (event.key === 'Tab' && event.ctrlKey)
    ) {
      event.preventDefault()
      const offset = event.key === 'ArrowLeft' || (event.key === 'Tab' && event.shiftKey) ? -1 : 1
      const next = event.key === 'Home'
        ? tabs[0]
        : event.key === 'End'
          ? tabs.at(-1)
          : tabs[(index + offset + tabs.length) % tabs.length]
      if (next) {
        activateTab(next.path)
        document.getElementById(tabDomId(next.path))?.focus()
      }
    } else if (
      event.key === 'Delete'
      || ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'w')
    ) {
      event.preventDefault()
      closeTab(path, true)
    }
  }

  const captureSelection = () => {
    const selection = window.getSelection()
    if (
      !selection
      || selection.isCollapsed
      || !codeRef.current?.contains(selection.anchorNode)
      || !codeRef.current?.contains(selection.focusNode)
    ) {
      setSelectedText('')
      return
    }
    setSelectedText(selection.toString().trim())
  }

  const appendMessages = (projectId: string, ...nextMessages: ChatMessage[]) => {
    setMessagesByProject((current) => ({
      ...current,
      [projectId]: [...(current[projectId] ?? []), ...nextMessages].slice(-30),
    }))
  }

  const submitQuestion = async (event: FormEvent) => {
    event.preventDefault()
    const projectId = selectedProjectId
    const normalizedQuestion = question.trim()
    if (!projectId || !normalizedQuestion || isAsking || !assistantStatus?.configured || !assistantStatus.available) return

    const userMessage: ChatMessage = {
      id: crypto.randomUUID(),
      role: 'user',
      content: normalizedQuestion,
    }
    const history = messages.slice(-8).map((message) => ({
      role: message.role,
      content: message.content,
    }))
    appendMessages(projectId, userMessage)
    setQuestion('')
    setAssistantError(undefined)
    setIsAsking(true)
    assistantController.current?.abort()
    const controller = new AbortController()
    assistantController.current = controller

    try {
      const response = await systemGraphApi.askAssistant(projectId, {
        question: normalizedQuestion,
        currentFile: activeTab?.path,
        selectedText: selectedText || undefined,
        history,
      }, controller.signal)
      if (controller.signal.aborted || activeProjectRef.current !== projectId) return
      if (!response.configured) {
        setAssistantStatus((current) => current ? { ...current, configured: false } : current)
      }
      if (!response.answer) {
        setAssistantError('AI가 답변을 반환하지 않았습니다. 서버 설정과 로그를 확인해 주세요.')
        return
      }
      appendMessages(projectId, {
        id: response.id || crypto.randomUUID(),
        role: 'assistant',
        content: response.answer,
        model: response.model,
        grounded: response.grounded,
        sources: response.sources,
      })
    } catch (cause) {
      if (!controller.signal.aborted) {
        setAssistantError(errorMessage(cause, 'AI 질문을 처리하지 못했습니다.'))
      }
    } finally {
      if (assistantController.current === controller) {
        assistantController.current = undefined
        setIsAsking(false)
      }
    }
  }

  const cancelQuestion = () => {
    assistantController.current?.abort()
    assistantController.current = undefined
    setIsAsking(false)
    setAssistantError('질문 요청을 중지했습니다.')
  }

  if (!project) {
    return (
      <div className="workspace-no-project">
        <EmptyState
          icon={<FolderOpen size={25} />}
          title="열 프로젝트가 없습니다."
          description="분석 프로젝트를 먼저 등록하거나 상단에서 프로젝트를 선택해 주세요."
          action={<Link className="button button--primary" to="/projects">프로젝트 선택</Link>}
        />
      </div>
    )
  }

  const root = directories['']
  const breadcrumbParts = activePath?.split('/') ?? []
  const canAsk = Boolean(assistantStatus?.configured && assistantStatus.available)

  return (
    <section
      className={`workspace-shell ${treeVisible ? '' : 'is-tree-collapsed'} ${assistantVisible ? '' : 'is-assistant-collapsed'}`}
      data-mobile-panel={mobilePanel}
      aria-label={`${project.name} 코드 워크스페이스`}
    >
      <header className="workspace-toolbar">
        <div className="workspace-toolbar__section">
          <IconButton
            className="workspace-toolbar__desktop-action"
            label={treeVisible ? '파일 탐색기 접기' : '파일 탐색기 열기'}
            aria-pressed={treeVisible}
            onClick={() => setTreeVisible((current) => !current)}
          >
            {treeVisible ? <PanelLeftClose size={16} /> : <PanelLeftOpen size={16} />}
          </IconButton>
          <div className="workspace-breadcrumb" title={activePath ?? project.sourcePath}>
            <strong>{project.name}</strong>
            {breadcrumbParts.map((part, index) => (
              <span key={`${part}-${index}`}>
                <ChevronRight size={12} aria-hidden="true" /> {part}
              </span>
            ))}
          </div>
        </div>

        <div className="workspace-mobile-switcher" role="group" aria-label="워크스페이스 패널">
          {([
            ['explorer', '탐색기'],
            ['editor', '편집기'],
            ['assistant', 'AI'],
          ] as const).map(([value, label]) => (
            <button
              type="button"
              key={value}
              className={mobilePanel === value ? 'is-selected' : ''}
              aria-pressed={mobilePanel === value}
              onClick={() => {
                setMobilePanel(value)
                if (value === 'explorer') setTreeVisible(true)
                if (value === 'assistant') setAssistantVisible(true)
              }}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="workspace-toolbar__section workspace-toolbar__section--end">
          {activeTab?.content && (
            <span className="workspace-file-summary">
              {activeTab.content.language || 'text'} · {fileSize(activeTab.content.size)}
            </span>
          )}
          <IconButton
            className="workspace-toolbar__desktop-action"
            label={assistantVisible ? 'AI 패널 접기' : 'AI 패널 열기'}
            aria-pressed={assistantVisible}
            onClick={() => setAssistantVisible((current) => !current)}
          >
            {assistantVisible ? <PanelRightClose size={16} /> : <PanelRightOpen size={16} />}
          </IconButton>
        </div>
      </header>

      <div className="workspace-workbench">
        <aside className="workspace-pane workspace-explorer" aria-label="프로젝트 파일 탐색기">
          <div className="workspace-pane__header">
            <span><FolderOpen size={14} /> EXPLORER</span>
            <IconButton label="파일 트리 새로고침" onClick={() => void loadDirectory('')}>
              <RefreshCw size={13} />
            </IconButton>
          </div>
          <div className="workspace-explorer__root" title={project.sourcePath}>
            <Folder size={14} />
            <strong>{project.name}</strong>
          </div>
          <div className="workspace-tree" role="tree" aria-label={`${project.name} 파일`}>
            {root?.loading && !root.children && (
              <div className="workspace-tree__root-state"><LoaderCircle className="spin" size={15} /> 파일 목록을 불러오는 중입니다.</div>
            )}
            {root?.error && !root.children && (
              <div className="workspace-tree__root-error">
                <CircleAlert size={17} />
                <span>{root.error}</span>
                <button type="button" onClick={() => void loadDirectory('')}>다시 시도</button>
              </div>
            )}
            {root?.children && (
              <FileTree
                entries={root.children}
                directories={directories}
                activePath={activePath}
                focusedPath={focusedTreePath}
                onToggleDirectory={toggleDirectory}
                onFocusPath={setFocusedTreePath}
                onOpenFile={(path) => void openFile(path)}
              />
            )}
            {root?.children?.length === 0 && (
              <div className="workspace-tree__root-state">표시할 파일이 없습니다.</div>
            )}
          </div>
        </aside>

        <section className="workspace-pane workspace-editor" aria-label="소스 코드 뷰어">
          {tabs.length > 0 && (
            <div className="workspace-tabs" role="tablist" aria-label="열린 파일">
              {tabs.map((tab) => {
                const selected = tab.path === activePath
                return (
                  <div className={`workspace-tab ${selected ? 'is-selected' : ''}`} role="presentation" key={tab.path}>
                    <button
                      type="button"
                      id={tabDomId(tab.path)}
                      role="tab"
                      aria-selected={selected}
                      aria-controls={panelDomId(tab.path)}
                      tabIndex={selected ? 0 : -1}
                      title={tab.path}
                      onClick={() => activateTab(tab.path)}
                      onKeyDown={(event) => handleTabKeyDown(event, tab.path)}
                    >
                      <FileCode2 size={13} />
                      <span>{tab.name}</span>
                      {tab.loading && <LoaderCircle className="spin" size={12} />}
                    </button>
                    <button
                      type="button"
                      className="workspace-tab__close"
                      aria-label={`${tab.name} 닫기`}
                      title={`${tab.name} 닫기`}
                      onClick={() => closeTab(tab.path, true)}
                    >
                      <X size={12} />
                    </button>
                  </div>
                )
              })}
            </div>
          )}

          {!activeTab && (
            <div className="workspace-editor__empty">
              <Code2 size={34} />
              <strong>소스 파일을 열어 보세요.</strong>
              <span>왼쪽 탐색기에서 파일을 선택하면 읽기 전용 탭으로 표시됩니다.</span>
            </div>
          )}

          {activeTab && (
            <div
              className="workspace-editor__panel"
              id={panelDomId(activeTab.path)}
              role="tabpanel"
              aria-labelledby={tabDomId(activeTab.path)}
            >
              {activeTab.loading && (
                <div className="workspace-editor__state" role="status">
                  <LoaderCircle className="spin" size={20} /> 파일을 읽는 중입니다.
                </div>
              )}
              {activeTab.error && (
                <div className="workspace-editor__state workspace-editor__state--error" role="alert">
                  <CircleAlert size={21} />
                  <strong>파일을 열지 못했습니다.</strong>
                  <span>{activeTab.error}</span>
                  <button type="button" onClick={() => void openFile(activeTab.path)}>다시 시도</button>
                </div>
              )}
              {activeTab.content && (
                <>
                  {activeTab.content.truncated && (
                    <div className="workspace-truncated-notice">
                      <CircleAlert size={14} />
                      안전한 표시 범위를 초과해 파일 앞부분만 보여 줍니다.
                    </div>
                  )}
                  {hasCappedCodeLines && (
                    <div className="workspace-truncated-notice">
                      <CircleAlert size={14} />
                      매우 긴 줄은 브라우저 보호를 위해 줄당 {CODE_LINE_RENDER_LIMIT.toLocaleString()}자까지만 표시합니다. 파일 원문은 변경되지 않습니다.
                    </div>
                  )}
                  <div
                    ref={codeRef}
                    className="workspace-code"
                    tabIndex={0}
                    role="region"
                    aria-roledescription="읽기 전용 코드 뷰어"
                    aria-label={`${activeTab.name} 소스 코드, 총 ${codeLines.length.toLocaleString()}줄${hasCappedCodeLines ? ', 매우 긴 줄은 일부만 표시' : ''}`}
                    onScroll={(event) => updateCodeViewport(event.currentTarget)}
                    onMouseUp={captureSelection}
                    onKeyUp={captureSelection}
                  >
                    <div
                      className="workspace-code__surface"
                      style={{
                        height: `${codeLines.length * CODE_LINE_HEIGHT + CODE_VERTICAL_PADDING}px`,
                        width: `max(100%, calc(${Math.max(maximumCodeColumns, 1)}ch + 104px))`,
                      }}
                    >
                      <ol
                        className="workspace-code__window"
                        start={visibleCodeWindow.start + 1}
                        aria-label="현재 화면 주변의 소스 코드 줄"
                        style={{
                          transform: `translateY(${13 + visibleCodeWindow.start * CODE_LINE_HEIGHT}px)`,
                        }}
                      >
                        {visibleCodeWindow.lines.map((line, offset) => {
                          const lineNumber = visibleCodeWindow.start + offset + 1
                          const lineCapped = line.length > CODE_LINE_RENDER_LIMIT
                          const renderedLine = lineCapped
                            ? `${line.slice(0, CODE_LINE_RENDER_LIMIT)} …`
                            : line
                          return (
                            <li
                              className={focusLine === lineNumber ? 'is-focused' : ''}
                              data-line={lineNumber}
                              aria-posinset={lineNumber}
                              aria-setsize={codeLines.length}
                              key={lineNumber}
                            >
                              <code>{renderedLine || ' '}</code>
                            </li>
                          )
                        })}
                      </ol>
                    </div>
                  </div>
                  <footer className="workspace-statusbar">
                    <span>{activeTab.content.language || 'text'}</span>
                    <span>{activeTab.content.lineCount.toLocaleString()} lines</span>
                    <span>{fileSize(activeTab.content.size)}</span>
                    <span>읽기 전용</span>
                  </footer>
                </>
              )}
            </div>
          )}
        </section>

        <aside className="workspace-pane workspace-assistant" aria-label="AI 코드 질문">
          <div className="workspace-pane__header workspace-assistant__header">
            <span><BotMessageSquare size={15} /> ASK AI</span>
            <span className={`assistant-connection ${canAsk ? 'is-connected' : ''}`}>
              <span aria-hidden="true" />
              {assistantStatusError
                ? '확인 실패'
                : !assistantStatus
                  ? '확인 중'
                  : canAsk
                    ? '연결됨'
                    : assistantStatus.configured
                      ? '응답 불가'
                      : '미설정'}
            </span>
          </div>

          <div className="assistant-context" aria-label="질문 컨텍스트">
            {activeTab ? (
              <span className="assistant-context__chip" title={activeTab.path}>
                <FileText size={12} /> {activeTab.name}
              </span>
            ) : (
              <span className="assistant-context__empty">열린 파일 없음</span>
            )}
            {selectedText && (
              <span className="assistant-context__chip assistant-context__chip--selection">
                선택 {selectedText.length.toLocaleString()}자
                <button type="button" aria-label="코드 선택 해제" onClick={() => setSelectedText('')}><X size={11} /></button>
              </span>
            )}
          </div>

          <div
            className="assistant-conversation"
            role="log"
            aria-live="polite"
            aria-relevant="additions"
          >
            {assistantStatusError && (
              <div className="assistant-setup-state assistant-setup-state--error">
                <CircleAlert size={21} />
                <strong>AI 상태를 확인하지 못했습니다.</strong>
                <p>{assistantStatusError}</p>
                <button type="button" onClick={() => void loadAssistantStatus()}>상태 다시 확인</button>
              </div>
            )}
            {!assistantStatusError && assistantStatus && !canAsk && (
              <div className="assistant-setup-state">
                <Bot size={24} />
                <strong>{assistantStatus.configured ? 'AI가 현재 응답할 수 없습니다.' : 'AI 연결이 설정되지 않았습니다.'}</strong>
                <p>{assistantStatus.message || '서버의 AI 제공자 설정을 확인해 주세요.'}</p>
                {(assistantStatus.provider || assistantStatus.model) && (
                  <small>{[assistantStatus.provider, assistantStatus.model].filter(Boolean).join(' · ')}</small>
                )}
              </div>
            )}
            {!assistantStatusError && !assistantStatus && (
              <div className="assistant-setup-state"><LoaderCircle className="spin" size={21} /> AI 연결 상태를 확인하고 있습니다.</div>
            )}
            {canAsk && messages.length === 0 && (
              <div className="assistant-empty">
                <MessageSquareText size={25} />
                <strong>프로젝트에 대해 질문하세요.</strong>
                <p>현재 연 파일과 선택한 코드는 질문 컨텍스트로만 전달됩니다.</p>
              </div>
            )}
            {messages.map((message) => (
              <article className={`assistant-message assistant-message--${message.role}`} key={message.id}>
                <div className="assistant-message__meta">
                  <span>{message.role === 'user' ? '나' : 'AI'}</span>
                  {message.role === 'assistant' && (
                    <span>{message.grounded ? '소스 근거 포함' : '근거 없음'}{message.model ? ` · ${message.model}` : ''}</span>
                  )}
                </div>
                <p>{message.content}</p>
                {message.sources && message.sources.length > 0 && (
                  <div className="assistant-sources" aria-label="답변 소스">
                    <strong>Sources</strong>
                    {message.sources.map((source, index) => (
                      <button
                        type="button"
                        key={`${source.path}-${source.startLine ?? 0}-${index}`}
                        title={source.path}
                        onClick={() => void openFile(source.path, source.startLine)}
                      >
                        <FileCode2 size={12} />
                        <span>
                          <strong>{source.label || source.path.split('/').at(-1)}</strong>
                          <small>{source.path}{source.startLine ? `:${source.startLine}` : ''}</small>
                        </span>
                      </button>
                    ))}
                  </div>
                )}
              </article>
            ))}
            {isAsking && (
              <div className="assistant-thinking" role="status">
                <LoaderCircle className="spin" size={15} />
                <span>프로젝트 근거를 확인하며 답변하고 있습니다.</span>
              </div>
            )}
            {assistantError && (
              <div className="assistant-error" role="alert"><CircleAlert size={14} /> {assistantError}</div>
            )}
            <div ref={conversationEndRef} />
          </div>

          <form className="assistant-composer" onSubmit={submitQuestion}>
            <label className="sr-only" htmlFor="assistant-question">AI에게 질문</label>
            <textarea
              id="assistant-question"
              value={question}
              rows={3}
              disabled={!canAsk || isAsking}
              placeholder={canAsk ? '이 코드의 역할이나 변경 영향을 질문하세요.' : 'AI 연결 설정이 필요합니다.'}
              onChange={(event) => setQuestion(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter' && !event.shiftKey) {
                  event.preventDefault()
                  event.currentTarget.form?.requestSubmit()
                }
              }}
            />
            <div>
              <span>{activeTab ? '파일 컨텍스트 포함' : '프로젝트 컨텍스트'}</span>
              <button
                className="assistant-composer__action"
                type={isAsking ? 'button' : 'submit'}
                disabled={!isAsking && (!canAsk || !question.trim())}
                aria-label={isAsking ? '질문 중지' : '질문 보내기'}
                title={isAsking ? '질문 중지' : '질문 보내기'}
                onClick={isAsking ? cancelQuestion : undefined}
              >
                {isAsking ? <X size={15} /> : <Send size={15} />}
              </button>
            </div>
          </form>
        </aside>
      </div>
    </section>
  )
}
