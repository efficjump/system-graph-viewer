import { Component, type ErrorInfo, type ReactNode } from 'react'
import { ErrorState } from './ui'

interface AppErrorBoundaryProps {
  children: ReactNode
  resetKey: string
}

interface AppErrorBoundaryState {
  error?: Error
}

export class AppErrorBoundary extends Component<AppErrorBoundaryProps, AppErrorBoundaryState> {
  state: AppErrorBoundaryState = {}

  static getDerivedStateFromError(error: Error): AppErrorBoundaryState {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('Atlascope screen failed to render.', { error, componentStack: info.componentStack })
  }

  componentDidUpdate(previous: AppErrorBoundaryProps) {
    if (this.state.error && previous.resetKey !== this.props.resetKey) {
      this.setState({ error: undefined })
    }
  }

  render() {
    if (this.state.error) {
      return (
        <ErrorState
          message="화면을 표시하는 중 예기치 않은 문제가 발생했습니다. 다른 화면으로 이동하거나 현재 화면을 다시 불러와 주세요."
          onRetry={() => window.location.reload()}
        />
      )
    }
    return this.props.children
  }
}
