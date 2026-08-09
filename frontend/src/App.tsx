import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/AppShell'
import { LoadingState } from './components/ui'

const AnalysesPage = lazy(() => import('./pages/AnalysesPage').then((module) => ({ default: module.AnalysesPage })))
const DataCatalogPage = lazy(() => import('./pages/DataCatalogPage').then((module) => ({ default: module.DataCatalogPage })))
const FlowsPage = lazy(() => import('./pages/FlowsPage').then((module) => ({ default: module.FlowsPage })))
const InsightsPage = lazy(() => import('./pages/InsightsPage').then((module) => ({ default: module.InsightsPage })))
const OverviewPage = lazy(() => import('./pages/OverviewPage').then((module) => ({ default: module.OverviewPage })))
const ProjectsPage = lazy(() => import('./pages/ProjectsPage').then((module) => ({ default: module.ProjectsPage })))
const QueryStudioPage = lazy(() => import('./pages/QueryStudioPage').then((module) => ({ default: module.QueryStudioPage })))
const ReviewHubPage = lazy(() => import('./pages/ReviewHubPage').then((module) => ({ default: module.ReviewHubPage })))
const SystemGraphPage = lazy(() => import('./pages/SystemGraphPage').then((module) => ({ default: module.SystemGraphPage })))
const WorkspacePage = lazy(() => import('./pages/WorkspacePage').then((module) => ({ default: module.WorkspacePage })))

export default function App() {
  return (
    <Suspense fallback={<LoadingState label="화면을 준비하는 중입니다." />}>
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<Navigate to="/workspace" replace />} />
          <Route path="/projects" element={<ProjectsPage />} />
          <Route path="/workspace" element={<WorkspacePage />} />
          <Route path="/overview" element={<OverviewPage />} />
          <Route path="/graph" element={<SystemGraphPage />} />
          <Route path="/catalog" element={<DataCatalogPage />} />
          <Route path="/queries" element={<QueryStudioPage />} />
          <Route path="/flows" element={<FlowsPage />} />
          <Route path="/insights" element={<InsightsPage />} />
          <Route path="/review" element={<ReviewHubPage />} />
          <Route path="/analyses" element={<AnalysesPage />} />
          <Route path="*" element={<Navigate to="/workspace" replace />} />
        </Route>
      </Routes>
    </Suspense>
  )
}
