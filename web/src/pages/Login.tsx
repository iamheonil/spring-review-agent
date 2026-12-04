import { useState } from 'react'
import { api, ApiError } from '../api'

export default function Login({ onLogin }: { onLogin: (username: string) => void }) {
  const [username, setUsername] = useState('admin')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const r = await api<{ username: string }>('/api/auth/login', { method: 'POST', body: { username, password } })
      onLogin(r.username)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '로그인하지 못했습니다')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="login-wrap">
      <form className="card login-card stack" onSubmit={submit}>
        <div className="brand" style={{ padding: 0 }}>
          <div className="brand-mark">✓</div>
          <div>Spring Review Agent<small>PR 표준 점검 · 관리자 로그인</small></div>
        </div>
        <label className="field">아이디<input value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" /></label>
        <label className="field">비밀번호<input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" autoFocus /></label>
        {error && <div className="alert error">{error}</div>}
        <button className="btn btn-primary" disabled={busy || !password}>{busy ? '확인 중…' : '로그인'}</button>
        <p className="muted small" style={{ margin: 0 }}>
          비밀번호는 서버의 ADMIN_PASSWORD 환경 변수입니다. 비워 두고 띄웠다면 서버 로그에 임시 비밀번호가 찍혀 있습니다.
        </p>
      </form>
    </div>
  )
}
