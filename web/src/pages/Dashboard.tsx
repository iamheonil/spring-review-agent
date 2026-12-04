import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, Dashboard, fmtDuration, fmtTime, percent } from '../api'
import { StatusBadge } from './common'
import { KeyStatusCard } from './KeyPool'

export default function DashboardPage() {
  const [data, setData] = useState<Dashboard | null>(null)
  const [error, setError] = useState<string | null>(null)
  const navigate = useNavigate()

  useEffect(() => {
    const load = () => api<Dashboard>('/api/dashboard').then(setData).catch((e) => setError(e.message))
    load()
    const t = setInterval(load, 10000)
    return () => clearInterval(t)
  }, [])

  if (error) return <div className="alert error">{error}</div>
  if (!data) return <div className="empty">불러오는 중…</div>
  const s = data.summary
  const maxRule = Math.max(1, ...data.topRules.map((r) => r.count))
  const ev = data.latestEval

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <h1>대시보드</h1>
          <p>판정 모델 <b>{data.ai}</b> · 규칙 세트 <b>{data.ruleset}</b> (색인 {data.indexedRules}건)</p>
        </div>
        <Link className="btn" to="/settings">모델 바꾸기</Link>
      </div>

      <div className="grid grid-4">
        <div className="card">
          <div className="stat-label">전체 리뷰</div>
          <div className="stat-value">{s.total}</div>
          <div className="stat-sub">최근 7일 {s.last7Days}건</div>
        </div>
        <div className="card">
          <div className="stat-label">남긴 지적</div>
          <div className="stat-value">{s.findings}</div>
          <div className="stat-sub">근거 확인·재확인을 통과한 것만</div>
        </div>
        <div className="card">
          <div className="stat-label">진행 상태</div>
          <div className="stat-value">{s.done}<span className="muted" style={{ fontSize: 15, fontWeight: 500 }}> 완료</span></div>
          <div className="stat-sub">대기 {s.queued} · 진행 {s.running} · 실패 {s.failed}</div>
        </div>
        <div className="card">
          <div className="stat-label">평균 처리 시간</div>
          <div className="stat-value">{fmtDuration(s.avgDurationMs)}</div>
          <div className="stat-sub">PR 한 건, 완료된 리뷰 기준</div>
        </div>
      </div>

      <div className="grid grid-3-1">
        <div className="card">
          <h2>하루 리뷰 수 (최근 14일)</h2>
          <div style={{ height: 220 }}>
            <ResponsiveContainer>
              <BarChart data={data.daily} margin={{ top: 4, right: 4, left: -24, bottom: 0 }}>
                <CartesianGrid vertical={false} stroke="var(--border)" />
                <XAxis dataKey="day" tickFormatter={(d: string) => d.slice(5).replace('-', '/')} tick={{ fill: 'var(--muted)', fontSize: 11 }} axisLine={false} tickLine={false} interval="preserveStartEnd" />
                <YAxis allowDecimals={false} tick={{ fill: 'var(--muted)', fontSize: 11 }} axisLine={false} tickLine={false} />
                <Tooltip
                  cursor={{ fill: 'var(--surface-2)' }}
                  contentStyle={{ background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 8, color: 'var(--text)' }}
                  formatter={(v, _n, item) => [`${v}건 (지적 ${(item.payload as { findings: number }).findings}건)`, '리뷰']}
                  labelFormatter={(d) => String(d)}
                />
                <Bar dataKey="reviews" fill="var(--chart-1)" radius={[4, 4, 0, 0]} maxBarSize={28} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </div>
        <div className="card">
          <h2>자주 걸린 규칙</h2>
          {data.topRules.length === 0 ? <div className="empty">아직 지적이 없습니다</div> : (
            <div className="bar-list">
              {data.topRules.map((r) => (
                <div className="bar-row" key={r.ruleId}>
                  <span><code>{r.ruleId}</code> {r.title}</span>
                  <b>{r.count}</b>
                  <div className="bar"><div style={{ width: `${(r.count / maxRule) * 100}%` }} /></div>
                </div>
              ))}
            </div>
          )}
          <h2 style={{ marginTop: 22 }}>최근 정확도 측정</h2>
          {ev ? (
            <Link to={`/eval/${ev.id}`} className="kv" style={{ color: 'inherit' }}>
              <dt>재현율</dt><dd><b>{percent(ev.tp, (ev.tp ?? 0) + (ev.fn ?? 0))}</b> ({ev.tp}/{(ev.tp ?? 0) + (ev.fn ?? 0)})</dd>
              <dt>정밀도</dt><dd><b>{percent(ev.tp, (ev.tp ?? 0) + (ev.fp ?? 0))}</b> (잘못 {ev.fp}건)</dd>
              <dt>모델</dt><dd className="small">{ev.ai_model}</dd>
            </Link>
          ) : <div className="muted small">아직 없음. <Link to="/eval">측정 탭</Link>에서 돌릴 수 있습니다.</div>}
        </div>
      </div>

      <KeyStatusCard />

      <div className="card">
        <div className="row" style={{ marginBottom: 8 }}>
          <h2 style={{ margin: 0 }}>최근 리뷰</h2>
          <span className="spacer" />
          <Link to="/reviews" className="small">전체 보기</Link>
        </div>
        {data.recent.length === 0 ? (
          <div className="empty">아직 리뷰가 없습니다. GitHub 웹훅을 연결하거나 <Link to="/reviews">리뷰 탭</Link>에서 PR 번호로 직접 걸어 보세요.</div>
        ) : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>PR</th><th>상태</th><th className="num">지적</th><th>모델</th><th>받은 시각</th><th className="num">처리 시간</th></tr></thead>
              <tbody>
                {data.recent.map((j) => (
                  <tr key={j.id} className="clickable" onClick={() => navigate(`/reviews/${j.id}`)}>
                    <td><b>{j.repository}</b> #{j.prNumber} <span className="muted mono">{j.headSha.slice(0, 7)}</span></td>
                    <td><StatusBadge status={j.status} /></td>
                    <td className="num">{j.findings ?? '-'}</td>
                    <td className="small muted">{j.aiModel ?? '-'}</td>
                    <td className="small">{fmtTime(j.createdAt)}</td>
                    <td className="num small">{fmtDuration(j.durationMs)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  )
}
