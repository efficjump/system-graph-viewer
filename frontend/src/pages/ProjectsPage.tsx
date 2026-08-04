import {
  ArrowLeft,
  ArrowRight,
  Check,
  ChevronRight,
  CircleAlert,
  Database,
  Folder,
  FolderCode,
  FolderOpen,
  GitBranch,
  Layers3,
  LoaderCircle,
  Plus,
  ShieldCheck,
  Sparkles,
  Trash2,
  X,
} from 'lucide-react'
import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { useWorkspace } from '../context/WorkspaceContext'
import {
  analysisStatusLabel,
  formatDateTime,
  formatNumber,
  humanizeToken,
} from '../lib/format'
import type {
  ProjectCreateInput,
  Project,
  SourceBrowserRoot,
  SourceDirectoryListing,
} from '../types/domain'
import { Badge, Button, Card, IconButton, PageHeader, Pagination } from '../components/ui'
import { usePagination } from '../hooks/usePagination'
import { systemGraphApi } from '../services/api'

export function ProjectsPage() {
  const navigate = useNavigate()
  const {
    projects,
    plugins,
    selectedProjectId,
    selectProject,
    createProject,
    deleteProject,
  } = useWorkspace()
  const [dialogOpen, setDialogOpen] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState<string>()
  const submitErrorRef = useRef<HTMLDivElement>(null)
  const [sourceBrowserOpen, setSourceBrowserOpen] = useState(false)
  const [sourceBrowserLoading, setSourceBrowserLoading] = useState(false)
  const [sourceBrowserError, setSourceBrowserError] = useState<string>()
  const [sourceRoots, setSourceRoots] = useState<SourceBrowserRoot[]>([])
  const [sourceDirectory, setSourceDirectory] = useState<SourceDirectoryListing>()
  const [selectedSource, setSelectedSource] = useState<{
    rootId: string
    rootName: string
    path: string
  }>()
  const [deleteTarget, setDeleteTarget] = useState<Project>()
  const [deleting, setDeleting] = useState(false)
  const [deleteError, setDeleteError] = useState<string>()
  const [form, setForm] = useState<ProjectCreateInput>({
    name: '',
    description: '',
    databaseUrl: '',
    databaseUsername: '',
    databasePassword: '',
    databaseSchema: '',
    stack: [],
  })
  const pluginNameById = useMemo(
    () => new Map(plugins.map((plugin) => [plugin.id, plugin.name])),
    [plugins],
  )
  const pluginCategories = [...new Set(plugins.map((plugin) => plugin.category))]
  const projectPagination = usePagination(projects, {
    density: 'cards',
    resetKey: selectedProjectId ?? '',
    initialIndex: projects.findIndex((project) => project.id === selectedProjectId),
  })
  const sourceBreadcrumbs = useMemo(() => {
    if (!sourceDirectory) return []
    const segments = sourceDirectory.path.split('/').filter(Boolean)
    return [
      { label: sourceDirectory.rootName, path: '' },
      ...segments.map((segment, index) => ({
        label: segment,
        path: segments.slice(0, index + 1).join('/'),
      })),
    ]
  }, [sourceDirectory])

  useEffect(() => {
    if (!plugins.length) return
    setForm((current) => current.stack.length
      ? current
      : { ...current, stack: plugins.map((plugin) => plugin.id) })
  }, [plugins])

  const openProject = (projectId: string) => {
    selectProject(projectId)
    navigate('/workspace')
  }

  const openCreateDialog = () => {
    setSubmitError(undefined)
    setSourceBrowserOpen(false)
    setDialogOpen(true)
  }

  const closeCreateDialog = () => {
    if (submitting) return
    setSubmitError(undefined)
    setSourceBrowserOpen(false)
    setDialogOpen(false)
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (submitting) return
    if (!form.sourceRootId) {
      setSubmitError('분석할 소스 프로젝트 폴더를 탐색기에서 선택해 주세요.')
      window.requestAnimationFrame(() => submitErrorRef.current?.focus())
      return
    }
    setSubmitting(true)
    setSubmitError(undefined)
    try {
      const project = await createProject(form)
      setDialogOpen(false)
      openProject(project.id)
    } catch (cause) {
      const detail = cause instanceof Error
        ? cause.message
        : '서버가 프로젝트 등록 요청을 처리하지 못했습니다.'
      setSubmitError(
        `${detail} 소스 경로가 서버에서 읽을 수 있는 디렉터리이고 분석 허용 루트 안에 있는지 확인해 주세요.`,
      )
      window.requestAnimationFrame(() => submitErrorRef.current?.focus())
    } finally {
      setSubmitting(false)
    }
  }

  const browseSourceDirectory = async (rootId: string, path = '') => {
    setSourceBrowserLoading(true)
    setSourceBrowserError(undefined)
    try {
      setSourceDirectory(await systemGraphApi.browseSourceDirectory(rootId, path))
    } catch (cause) {
      setSourceBrowserError(
        cause instanceof Error ? cause.message : '소스 폴더를 탐색하지 못했습니다.',
      )
    } finally {
      setSourceBrowserLoading(false)
    }
  }

  const openSourceBrowser = async () => {
    setSourceBrowserOpen(true)
    setSourceBrowserLoading(true)
    setSourceBrowserError(undefined)
    try {
      const roots = sourceRoots.length ? sourceRoots : await systemGraphApi.listSourceRoots()
      setSourceRoots(roots)
      if (!roots.length) {
        setSourceBrowserError('서버에 읽을 수 있는 분석 루트가 설정되지 않았습니다.')
        setSourceDirectory(undefined)
        return
      }
      const selectedRoot = roots.find((root) => root.id === selectedSource?.rootId) ?? roots[0]
      setSourceDirectory(
        await systemGraphApi.browseSourceDirectory(
          selectedRoot.id,
          selectedRoot.id === selectedSource?.rootId ? selectedSource.path : '',
        ),
      )
    } catch (cause) {
      setSourceBrowserError(
        cause instanceof Error ? cause.message : '분석 루트 목록을 불러오지 못했습니다.',
      )
    } finally {
      setSourceBrowserLoading(false)
    }
  }

  const chooseSourceDirectory = () => {
    if (!sourceDirectory) return
    setSelectedSource({
      rootId: sourceDirectory.rootId,
      rootName: sourceDirectory.rootName,
      path: sourceDirectory.path,
    })
    setForm((current) => ({
      ...current,
      sourcePath: undefined,
      sourceRootId: sourceDirectory.rootId,
      sourceRelativePath: sourceDirectory.path,
    }))
    setSubmitError(undefined)
    setSourceBrowserOpen(false)
  }

  const toggleStack = (stack: string) => {
    setForm((current) => ({
      ...current,
      stack: current.stack.includes(stack)
        ? current.stack.filter((value) => value !== stack)
        : [...current.stack, stack],
    }))
  }

  const openDeleteDialog = (project: Project) => {
    setDeleteError(undefined)
    setDeleteTarget(project)
  }

  const closeDeleteDialog = () => {
    if (deleting) return
    setDeleteError(undefined)
    setDeleteTarget(undefined)
  }

  const confirmDelete = async () => {
    if (!deleteTarget || deleting) return
    setDeleting(true)
    setDeleteError(undefined)
    try {
      await deleteProject(deleteTarget.id)
      setDeleteTarget(undefined)
    } catch (cause) {
      setDeleteError(cause instanceof Error ? cause.message : '프로젝트를 삭제하지 못했습니다.')
    } finally {
      setDeleting(false)
    }
  }

  return (
    <>
      <PageHeader
        eyebrow="Local workspace"
        title="분석 프로젝트"
        description="소스와 데이터베이스를 연결해 시스템 구조, 요청 흐름과 변경 영향도를 한곳에서 탐색합니다."
        actions={<Button variant="primary" onClick={openCreateDialog}><Plus size={16} /> 새 프로젝트</Button>}
      />

      <section className="project-summary-strip" aria-label="워크스페이스 요약">
        <div><FolderCode size={18} /><span>프로젝트</span><strong>{projects.length}</strong></div>
        <div><Layers3 size={18} /><span>구성 요소</span><strong>{formatNumber(projects.reduce((sum, item) => sum + (item.nodeCount ?? 0), 0))}</strong></div>
        <div><ShieldCheck size={18} /><span>평균 상태 점수</span><strong>{Math.round(projects.reduce((sum, item) => sum + (item.healthScore ?? 0), 0) / Math.max(projects.length, 1))}</strong></div>
      </section>

      <div className="project-grid">
        {projectPagination.items.map((project) => (
          <Card className={`project-card ${selectedProjectId === project.id ? 'is-current' : ''}`} key={project.id}>
            <div className="project-card__head">
              <div className="project-card__icon"><FolderCode size={21} /></div>
              <div className="project-card__head-actions">
                <div className="project-card__badges">
                  {selectedProjectId === project.id && <Badge tone="navy">현재 프로젝트</Badge>}
                  <Badge tone={project.status === 'completed' ? 'success' : ['partial', 'unsupported'].includes(project.status) ? 'warning' : project.status === 'failed' ? 'danger' : 'muted'}>
                    {analysisStatusLabel(project.status)}
                  </Badge>
                </div>
                <IconButton
                  className="project-card__delete"
                  label={`${project.name} 삭제`}
                  onClick={() => openDeleteDialog(project)}
                >
                  <Trash2 size={16} />
                </IconButton>
              </div>
            </div>
            <h2>{project.name}</h2>
            <p>{project.description}</p>
            <div className="project-card__stack">
              {project.stack.map((stack) => <Badge key={stack}>{pluginNameById.get(stack) ?? stack}</Badge>)}
            </div>
            <dl className="project-card__metrics">
              <div><dt>상태 점수</dt><dd>{project.healthScore ?? '—'}</dd></div>
              <div><dt>구성 요소</dt><dd>{formatNumber(project.nodeCount)}</dd></div>
              <div><dt>관계</dt><dd>{formatNumber(project.relationCount)}</dd></div>
            </dl>
            <div className="project-card__meta">
              <span><GitBranch size={14} />{project.branch ?? 'local'}</span>
              <span>{formatDateTime(project.lastAnalyzedAt)}</span>
            </div>
            <Button className="project-card__open" onClick={() => openProject(project.id)}>
              프로젝트 열기 <ArrowRight size={15} />
            </Button>
          </Card>
        ))}
        <button className="project-create-card" onClick={openCreateDialog}>
          <span><Plus size={22} /></span>
          <strong>새 시스템 연결</strong>
          <small>로컬 소스와 데이터베이스를 등록하세요.</small>
        </button>
      </div>
      <Pagination
        page={projectPagination.page}
        pageSize={projectPagination.pageSize}
        totalItems={projectPagination.totalItems}
        onPageChange={projectPagination.setPage}
        label="프로젝트"
      />

      <Card className="roadmap-card">
        <div className="roadmap-card__icon"><Sparkles size={20} /></div>
        <div>
          <Badge tone="teal">Extensible analyzers</Badge>
          <h2>프레임워크가 달라도 같은 방식으로 탐색</h2>
          <p>분석기 계약을 구현해 서버에 등록하면 프로젝트 선택 항목과 그래프 탐색 화면에 자동으로 반영됩니다.</p>
        </div>
        <div className="roadmap-pills">
          {pluginCategories.map((category) => <span key={category}>{humanizeToken(category)}<small>등록됨</small></span>)}
        </div>
      </Card>

      {dialogOpen && (
        <div className="modal-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) closeCreateDialog()
        }}>
          <section className="modal project-create-modal" role="dialog" aria-modal="true" aria-labelledby="create-project-title">
            <div className="modal__header">
              <div>
                <span className="eyebrow">
                  {sourceBrowserOpen ? 'Source explorer' : 'Analyzer setup'}
                </span>
                <h2 id="create-project-title">
                  {sourceBrowserOpen ? '분석할 폴더 선택' : '새 프로젝트 등록'}
                </h2>
                <p>
                  {sourceBrowserOpen
                    ? '서버에 설정된 읽기 전용 분석 루트만 안전하게 탐색합니다.'
                    : '프로젝트 정보와 분석할 소스 폴더를 선택해 주세요.'}
                </p>
              </div>
              <IconButton label="닫기" onClick={closeCreateDialog}><X size={18} /></IconButton>
            </div>
            {sourceBrowserOpen ? (
              <>
                <div className="source-browser" aria-busy={sourceBrowserLoading}>
                  <div className="source-browser__roots" aria-label="분석 허용 루트">
                    {sourceRoots.map((root) => (
                      <button
                        type="button"
                        key={root.id}
                        aria-pressed={sourceDirectory?.rootId === root.id}
                        className={sourceDirectory?.rootId === root.id ? 'is-selected' : ''}
                        onClick={() => void browseSourceDirectory(root.id)}
                      >
                        <FolderOpen size={15} />
                        {root.name}
                      </button>
                    ))}
                  </div>

                  {sourceDirectory && (
                    <nav className="source-browser__breadcrumbs" aria-label="현재 폴더 경로">
                      {sourceBreadcrumbs.map((breadcrumb, index) => (
                        <span key={`${breadcrumb.path}:${breadcrumb.label}`}>
                          {index > 0 && <ChevronRight size={12} aria-hidden="true" />}
                          <button
                            type="button"
                            aria-current={index === sourceBreadcrumbs.length - 1 ? 'location' : undefined}
                            onClick={() => void browseSourceDirectory(
                              sourceDirectory.rootId,
                              breadcrumb.path,
                            )}
                          >
                            {breadcrumb.label}
                          </button>
                        </span>
                      ))}
                    </nav>
                  )}

                  <div className="source-browser__list" aria-label="하위 폴더">
                    {sourceBrowserLoading && (
                      <div className="source-browser__state" role="status">
                        <LoaderCircle className="spin" size={20} />
                        폴더를 불러오는 중입니다.
                      </div>
                    )}
                    {!sourceBrowserLoading && sourceBrowserError && (
                      <div className="source-browser__state is-error" role="alert">
                        <CircleAlert size={20} />
                        <strong>폴더를 불러오지 못했습니다.</strong>
                        <span>{sourceBrowserError}</span>
                      </div>
                    )}
                    {!sourceBrowserLoading && !sourceBrowserError && sourceDirectory?.entries.map((entry) => (
                      <button
                        type="button"
                        key={entry.path}
                        onClick={() => void browseSourceDirectory(sourceDirectory.rootId, entry.path)}
                      >
                        <span><Folder size={17} /></span>
                        <strong>{entry.name}</strong>
                        <ChevronRight size={15} />
                      </button>
                    ))}
                    {!sourceBrowserLoading
                      && !sourceBrowserError
                      && sourceDirectory
                      && !sourceDirectory.entries.length && (
                      <div className="source-browser__state">
                        <FolderOpen size={22} />
                        <strong>하위 폴더가 없습니다.</strong>
                        <span>현재 폴더를 선택하거나 상위 경로로 이동해 주세요.</span>
                      </div>
                    )}
                  </div>

                  {sourceDirectory?.truncated && (
                    <p className="source-browser__notice">
                      폴더가 많아 설정된 탐색 개수까지만 표시합니다.
                    </p>
                  )}
                </div>
                <div className="modal__footer source-browser__actions">
                  <Button type="button" variant="ghost" onClick={() => setSourceBrowserOpen(false)}>
                    <ArrowLeft size={15} /> 등록 정보로 돌아가기
                  </Button>
                  <Button
                    type="button"
                    variant="primary"
                    disabled={!sourceDirectory || sourceBrowserLoading}
                    onClick={chooseSourceDirectory}
                  >
                    이 폴더 선택 <Check size={15} />
                  </Button>
                </div>
              </>
            ) : (
              <>
                <form id="project-create-form" onSubmit={submit} aria-busy={submitting}>
                  <div className="form-grid">
                  <label>
                    <span>프로젝트 이름</span>
                    <input required autoFocus value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} placeholder="예: Commerce Core" />
                  </label>
                  <div className="form-field">
                    <span>소스 프로젝트 폴더</span>
                    <button
                      type="button"
                      className={`source-folder-picker ${selectedSource ? 'has-selection' : ''}`}
                      aria-describedby="source-folder-help"
                      onClick={() => void openSourceBrowser()}
                    >
                      <span className="source-folder-picker__icon">
                        {selectedSource ? <FolderOpen size={19} /> : <Folder size={19} />}
                      </span>
                      <span className="source-folder-picker__copy">
                        <strong>
                          {selectedSource
                            ? selectedSource.path.split('/').filter(Boolean).at(-1)
                              ?? selectedSource.rootName
                            : '분석할 폴더를 선택하세요'}
                        </strong>
                        <small>
                          {selectedSource
                            ? [selectedSource.rootName, selectedSource.path].filter(Boolean).join(' / ')
                            : '서버 탐색기에서 허용된 폴더를 찾습니다.'}
                        </small>
                      </span>
                      <span className="source-folder-picker__action">탐색기 열기</span>
                    </button>
                    <small className="field-help" id="source-folder-help">
                      소스는 업로드하지 않으며 서버에 연결된 읽기 전용 폴더만 표시합니다.
                    </small>
                  </div>
                  <label className="form-grid__wide">
                    <span>설명 <small>선택</small></span>
                    <input value={form.description} onChange={(event) => setForm({ ...form, description: event.target.value })} placeholder="이 시스템이 담당하는 업무를 간단히 적어 주세요." />
                  </label>
                  <details className="optional-settings form-grid__wide">
                    <summary>
                      <span><Database size={15} /> 데이터베이스 연결</span>
                      <small>선택 사항</small>
                    </summary>
                    <div className="form-grid optional-settings__grid">
                      <label className="form-grid__wide">
                        <span>JDBC URL</span>
                        <div className="input-with-icon"><Database size={16} /><input value={form.databaseUrl} onChange={(event) => setForm({ ...form, databaseUrl: event.target.value })} placeholder="jdbc:&lt;driver&gt;://127.0.0.1:port/database" /></div>
                      </label>
                      <label>
                        <span>DB 사용자</span>
                        <input
                          autoComplete="username"
                          value={form.databaseUsername}
                          onChange={(event) => setForm({ ...form, databaseUsername: event.target.value })}
                          placeholder="metadata_reader"
                        />
                      </label>
                      <label>
                        <span>DB 비밀번호</span>
                        <input
                          type="password"
                          autoComplete="new-password"
                          value={form.databasePassword}
                          onChange={(event) => setForm({ ...form, databasePassword: event.target.value })}
                          placeholder="연결에 사용할 비밀번호"
                        />
                      </label>
                      <label className="form-grid__wide">
                        <span>DB 스키마</span>
                        <input value={form.databaseSchema} onChange={(event) => setForm({ ...form, databaseSchema: event.target.value })} placeholder="commerce" />
                        <small className="field-help">자격 증명은 연결과 분석에만 사용하며 API 응답이나 브라우저 저장소에 반환하지 않습니다.</small>
                      </label>
                    </div>
                  </details>
                  </div>
                  <fieldset className="stack-picker">
                  <legend>실행할 분석기</legend>
                  <div>
                    {plugins.map((plugin) => {
                      const checked = form.stack.includes(plugin.id)
                      return (
                        <button
                          type="button"
                          key={plugin.id}
                          className={checked ? 'is-selected' : ''}
                          aria-pressed={checked}
                          onClick={() => toggleStack(plugin.id)}
                        >
                          {checked ? <Check size={16} /> : <span className="stack-picker__empty" />}
                          <span>{plugin.name}</span>
                          <small>{humanizeToken(plugin.category)}</small>
                        </button>
                      )
                    })}
                  </div>
                  {!plugins.length && <small className="field-help">분석기 레지스트리에 연결되지 않으면 서버가 사용 가능한 분석기를 자동 감지합니다.</small>}
                  </fieldset>
                  {submitError && (
                    <div
                      className="form-submit-error"
                      role="alert"
                      tabIndex={-1}
                      ref={submitErrorRef}
                    >
                      <CircleAlert size={18} aria-hidden="true" />
                      <div>
                        <strong>프로젝트를 등록하지 못했습니다.</strong>
                        <span>{submitError}</span>
                      </div>
                    </div>
                  )}
                </form>
                <div className="modal__footer">
                  <Button type="button" variant="ghost" onClick={closeCreateDialog}>취소</Button>
                  <Button type="submit" form="project-create-form" variant="primary" disabled={submitting}>
                    {submitting ? '등록 중' : '프로젝트 등록'} <ArrowRight size={15} />
                  </Button>
                </div>
              </>
            )}
          </section>
        </div>
      )}

      {deleteTarget && (
        <div className="modal-backdrop" role="presentation" onMouseDown={(event) => {
          if (event.target === event.currentTarget) closeDeleteDialog()
        }}>
          <section
            className="modal project-delete-modal"
            role="dialog"
            aria-modal="true"
            aria-labelledby="delete-project-title"
          >
            <div className="modal__header">
              <div>
                <span className="eyebrow">Project management</span>
                <h2 id="delete-project-title">프로젝트 삭제</h2>
                <p>등록 정보와 이 프로젝트의 분석 결과를 함께 정리합니다.</p>
              </div>
              <IconButton label="닫기" onClick={closeDeleteDialog}><X size={18} /></IconButton>
            </div>
            <div className="project-delete-modal__body">
              <span className="project-delete-modal__icon"><Trash2 size={22} /></span>
              <div>
                <strong>“{deleteTarget.name}” 프로젝트를 삭제할까요?</strong>
                <p>소스 파일과 데이터베이스 원본은 변경하지 않습니다. 이 화면에 등록된 프로젝트, 분석 스냅샷과 실행 이력만 삭제합니다.</p>
              </div>
              {deleteError && (
                <div className="form-submit-error" role="alert">
                  <CircleAlert size={18} aria-hidden="true" />
                  <div>
                    <strong>프로젝트를 삭제하지 못했습니다.</strong>
                    <span>{deleteError}</span>
                  </div>
                </div>
              )}
            </div>
            <div className="modal__footer">
              <Button type="button" variant="ghost" onClick={closeDeleteDialog}>취소</Button>
              <Button type="button" variant="danger" disabled={deleting} onClick={() => void confirmDelete()}>
                <Trash2 size={15} /> {deleting ? '삭제 중' : '프로젝트 삭제'}
              </Button>
            </div>
          </section>
        </div>
      )}
    </>
  )
}
