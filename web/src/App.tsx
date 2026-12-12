import { Suspense, lazy, useEffect, useState } from 'react'
import { NavLink, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom'
import { api, setUnauthorizedHandler } from './api'
import { IconDashboard, IconEval, IconReviews, IconRules, IconSettings } from './icons'
import Login from './pages/Login'

// 화면별로 나눠 받는다. 그래프(recharts)·마크다운은 그 화면을 열 때만 내려받아 첫 화면이 가볍다
const DashboardPage = lazy(() => import('./pages/Dashboard'))
const ReviewsPage = lazy(() => import('./pages/Reviews'))
const ReviewDetailPage = lazy(() => import('./pages/ReviewDetail'))
const EvalPage = lazy(() => import('./pages/Eval'))
const RulesPage = lazy(() => import('./pages/Rules'))
const SettingsPage = lazy(() => import('./pages/Settings'))

export default function App() {
  const [user, setUser] = useState<string | null | undefined>(undefined)
  const navigate = useNavigate()
  const location = useLocation()

  useEffect(() => {
    // 로그인 여부 확인 (이 호출로 CSRF 쿠키도 받는다)
    api<{ username: string }>('/api/auth/me').then((r) => setUser(r.username)).catch(() => setUser(null))
  }, [])

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setUser(null)
      navigate('/login', { replace: true, state: { from: location.pathname } })
    })
  }, [navigate, location.pathname])

  if (user === undefined) return null

  if (user === null) {
    return (
      <Routes>
        <Route path="/login" element={<Login onLogin={(u) => { setUser(u); navigate((location.state as { from?: string } | null)?.from ?? '/', { replace: true }) }} />} />
        <Route path="*" element={<Navigate to="/login" replace state={{ from: location.pathname }} />} />
      </Routes>
    )
  }

  const logout = async () => {
    await api('/api/auth/logout', { method: 'POST' }).catch(() => {})
    setUser(null)
    navigate('/login')
  }

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">✓</div>
          <div>Review Agent<small>Spring 코드 리뷰</small></div>
        </div>
        <nav className="nav">
          <NavLink to="/" end><IconDashboard /><span className="nav-label">대시보드</span></NavLink>
          <NavLink to="/reviews"><IconReviews /><span className="nav-label">리뷰</span></NavLink>
          <NavLink to="/eval"><IconEval /><span className="nav-label">정확도 측정</span></NavLink>
          <NavLink to="/rules"><IconRules /><span className="nav-label">규칙</span></NavLink>
          <NavLink to="/settings"><IconSettings /><span className="nav-label">설정</span></NavLink>
        </nav>
        <div className="sidebar-foot">
          <span>{user} 로그인 중</span>
          <button className="btn btn-ghost small" style={{ justifyContent: 'flex-start', padding: 0 }} onClick={logout}>로그아웃</button>
        </div>
      </aside>
      <main className="main">
        <Suspense fallback={<div className="empty">불러오는 중…</div>}>
        <Routes>
          <Route path="/" element={<DashboardPage />} />
          <Route path="/reviews" element={<ReviewsPage />} />
          <Route path="/reviews/:id" element={<ReviewDetailPage />} />
          <Route path="/eval" element={<EvalPage />} />
          <Route path="/eval/:id" element={<EvalPage />} />
          <Route path="/rules" element={<RulesPage />} />
          <Route path="/settings" element={<SettingsPage />} />
          <Route path="/login" element={<Navigate to="/" replace />} />
          <Route path="*" element={<div className="empty">없는 화면입니다</div>} />
        </Routes>
        </Suspense>
      </main>
    </div>
  )
}
