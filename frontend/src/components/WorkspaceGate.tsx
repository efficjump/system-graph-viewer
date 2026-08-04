import type { PropsWithChildren } from 'react'
import { useWorkspace } from '../context/WorkspaceContext'
import { ErrorState, LoadingState } from './ui'

export function WorkspaceGate({ children }: PropsWithChildren) {
  const { snapshot, isLoading, error, reload } = useWorkspace()

  if (isLoading && !snapshot) return <LoadingState />
  if (error && !snapshot) return <ErrorState message={error} onRetry={() => void reload()} />
  if (!snapshot) return <LoadingState label="프로젝트를 선택해 주세요." />
  return children
}
