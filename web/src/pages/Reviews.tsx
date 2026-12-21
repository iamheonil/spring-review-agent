import { useCallback, useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api, ApiError, fmtDuration, fmtTime, JobRow, PROVIDER_LABEL } from '../api'
import { StatusBadge } from './common'

const SIZE = 20

export default function ReviewsPage() {
  const [items, setItems] = useState<JobRow[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(0)
  const [status, setStatus] = useState('')
  const [q, setQ] = useState('')
  const [repo, setRepo] = useState('')
  const [pr, setPr] = useState('')
  const [msg, setMsg] = useState<{ kind: 'ok' | 'error'; text: string } | null>(null)
  const [busy, setBusy] = useState(false)
  const navigate = useNavigate()

  const load = useCallback(() => {
    const params = new URLSearchParams({ page: String(page), size: String(SIZE) })
    if (status) params.set('status', status)
    if (q) params.set('q', q)
    api<{ items: JobRow[]; total: number }>(`/api/reviews?${params}`).then((r) => { setItems(r.items); setTotal(r.total) })
  }, [page, status, q])

  useEffect(() => {
    load()
    const t = setInterval(load, 5000)
    return () => clearInterval(t)
  }, [load])

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setMsg(null)
    try {
      const r = await api<{ id: number; requeued: boolean }>('/api/reviews', { method: 'POST', body: { repository: repo.trim(), prNumber: Number(pr) } })
      setMsg({ kind: 'ok', text: r.requeued ? `같은 커밋을 이미 리뷰한 적이 있어 #${r.id} 작업을 다시 돌립니다` : `#${r.id} 작업을 큐에 넣었습니다` })
      setPr('')
      load()
    } catch (err) {
      setMsg({ kind: 'error', text: err instanceof ApiError ? err.message : '요청 실패' })
    } finally {
      setBusy(false)
    }
  }

  const pages = Math.max(1, Math.ceil(total / SIZE))

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <h1>리뷰</h1>
          <p>GitHub 웹훅으로 들어온 PR 과 직접 건 PR 의 점검 기록입니다.</p>
        </div>
      </div>

      <form className="card" onSubmit={submit}>
        <h2>PR 번호로 직접 리뷰</h2>
        <div className="row" style={{ alignItems: 'flex-end' }}>
          <label className="field" style={{ flex: '2 1 240px' }}>저장소<input placeholder="owner/name" value={repo} onChange={(e) => setRepo(e.target.value)} /></label>
          <label className="field" style={{ flex: '1 1 100px' }}>PR 번호<input inputMode="numeric" placeholder="12" value={pr} onChange={(e) => setPr(e.target.value.replace(/\D/g, ''))} /></label>
          <button className="btn btn-primary" disabled={busy || !repo.includes('/') || !pr}>{busy ? '요청 중…' : '리뷰 시작'}</button>
        </div>
        <p className="muted small" style={{ margin: '8px 0 0' }}>서버의 GITHUB_TOKEN 으로 PR 을 읽고, 끝나면 PR 에 코멘트를 답니다.</p>
        {msg && <div className={`alert ${msg.kind}`} style={{ marginTop: 10 }}>{msg.text}</div>}
      </form>

      <div className="card">
        <div className="row" style={{ marginBottom: 12 }}>
          <select style={{ width: 140 }} value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="">모든 상태</option>
            <option value="QUEUED">대기</option>
            <option value="RUNNING">진행 중</option>
            <option value="DONE">완료</option>
            <option value="FAILED">실패</option>
            <option value="SUPERSEDED">새 커밋으로 대체</option>
          </select>
          <input style={{ maxWidth: 260 }} placeholder="저장소 검색" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
          <span className="spacer" />
          <span className="muted small">{total}건</span>
        </div>
        {items.length === 0 ? <div className="empty">기록이 없습니다</div> : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>#</th><th>PR</th><th>상태</th><th className="num">지적</th><th>AI</th><th>받은 시각</th><th className="num">처리 시간</th></tr></thead>
              <tbody>
                {items.map((j) => (
                  <tr key={j.id} className="clickable" onClick={() => navigate(`/reviews/${j.id}`)}>
                    <td className="muted">{j.id}</td>
                    <td><b>{j.repository}</b> #{j.prNumber} <span className="muted mono">{j.headSha.slice(0, 7)}</span>
                      {j.status === 'FAILED' && j.lastError && <div className="small" style={{ color: 'var(--danger)' }}>{j.lastError.slice(0, 120)}</div>}
                    </td>
                    <td><StatusBadge status={j.status} />{j.attempts > 1 && <span className="muted small"> {j.attempts}회차</span>}</td>
                    <td className="num">{j.findings ?? '-'}</td>
                    <td className="small">{j.aiProvider ? PROVIDER_LABEL[j.aiProvider] : '-'}<div className="muted">{j.aiModel}</div></td>
                    <td className="small">{fmtTime(j.createdAt)}</td>
                    <td className="num small">{fmtDuration(j.durationMs)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {pages > 1 && (
          <div className="row" style={{ justifyContent: 'center', marginTop: 12 }}>
            <button className="btn" disabled={page === 0} onClick={() => setPage(page - 1)}>이전</button>
            <span className="small muted">{page + 1} / {pages}</span>
            <button className="btn" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>다음</button>
          </div>
        )}
      </div>
    </div>
  )
}
