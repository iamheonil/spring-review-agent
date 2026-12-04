import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, ApiError, EvalRunDetail, EvalRunRow, fmtDuration, fmtTime, percent, PROVIDER_LABEL } from '../api'
import { Markdown } from './common'

const recall = (r: EvalRunRow) => (r.tp === null || r.fn === null || r.tp + r.fn === 0 ? null : Math.round((r.tp * 1000) / (r.tp + r.fn)) / 10)
const precision = (r: EvalRunRow) => (r.tp === null || r.fp === null || r.tp + r.fp === 0 ? null : Math.round((r.tp * 1000) / (r.tp + r.fp)) / 10)

export default function EvalPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const [runs, setRuns] = useState<EvalRunRow[]>([])
  const [detail, setDetail] = useState<EvalRunDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [ai, setAi] = useState<string>('')

  const load = useCallback(() => {
    api<EvalRunRow[]>('/api/eval/runs').then(setRuns).catch((e) => setError(e.message))
  }, [])

  useEffect(() => {
    load()
    api<{ ai: { provider: string } & Record<string, string> }>('/api/settings').then((s) => {
      const p = s.ai.provider
      const model = { OLLAMA: s.ai.ollamaModel, ANTHROPIC: s.ai.anthropicModel, OPENAI: s.ai.openaiModel, GEMINI: s.ai.geminiModel }[p]
      setAi(`${PROVIDER_LABEL[p]} · ${model}`)
    }).catch(() => {})
  }, [load])

  const running = runs.find((r) => r.status === 'RUNNING')
  useEffect(() => {
    if (!running) return
    const t = setInterval(load, 4000)
    return () => clearInterval(t)
  }, [running, load])

  useEffect(() => {
    if (!id) { setDetail(null); return }
    api<EvalRunDetail>(`/api/eval/runs/${id}`).then(setDetail).catch((e) => setError(e.message))
  }, [id, runs])

  const start = async () => {
    if (!confirm(`샘플 PR 10개를 지금 설정된 모델(${ai})로 점검합니다.\n로컬 CPU 면 20분 넘게, 클라우드 API 면 몇 분 걸리고 API 사용료가 나옵니다.`)) return
    try {
      const r = await api<{ id: number }>('/api/eval/runs', { method: 'POST' })
      load()
      navigate(`/eval/${r.id}`)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '시작하지 못했습니다')
    }
  }

  const done = runs.filter((r) => r.status === 'DONE').slice().reverse()
  const chart = done.map((r) => ({ name: `#${r.id}`, 재현율: recall(r), 정밀도: precision(r), model: r.ai_model }))

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <h1>정확도 측정</h1>
          <p>규칙 위반을 일부러 넣은 샘플 PR 10개(정답 8건)를 실제 모델로 점검해 맞힌·놓친·잘못된 지적을 셉니다.</p>
        </div>
        <button className="btn btn-primary" onClick={start} disabled={!!running}>{running ? '측정 중…' : '측정 시작'}</button>
      </div>
      {error && <div className="alert error">{error}</div>}
      {ai && <div className="muted small">지금 판정 모델: <b>{ai}</b> · 모델을 바꿔 가며 돌리면 아래 그래프로 비교됩니다.</div>}

      {running && (
        <div className="card">
          <div className="row"><b>#{running.id} 측정 중</b><span className="muted small">{running.ai_model}</span><span className="spacer" /><span className="small">{running.done_cases ?? 0} / {running.total_cases || 10}</span></div>
          <div className="progress" style={{ marginTop: 10 }}><div style={{ width: `${((running.done_cases ?? 0) / (running.total_cases || 10)) * 100}%` }} /></div>
        </div>
      )}

      <div className="grid grid-3-1">
        <div className="card">
          <h2>측정마다 재현율·정밀도</h2>
          {chart.length === 0 ? <div className="empty">완료된 측정이 없습니다</div> : (
            <div style={{ height: 240 }}>
              <ResponsiveContainer>
                <LineChart data={chart} margin={{ top: 8, right: 12, left: -16, bottom: 0 }}>
                  <CartesianGrid vertical={false} stroke="var(--border)" />
                  <XAxis dataKey="name" tick={{ fill: 'var(--muted)', fontSize: 11 }} axisLine={false} tickLine={false} />
                  <YAxis domain={[0, 100]} unit="%" tick={{ fill: 'var(--muted)', fontSize: 11 }} axisLine={false} tickLine={false} />
                  <Tooltip
                    contentStyle={{ background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 8, color: 'var(--text)' }}
                    formatter={(v) => (v === null ? '-' : `${v}%`)}
                    labelFormatter={(l, p) => `${l} · ${(p?.[0]?.payload as { model?: string } | undefined)?.model ?? ''}`}
                  />
                  <Legend wrapperStyle={{ fontSize: 12 }} formatter={(v) => <span style={{ color: 'var(--text)' }}>{v}</span>} />
                  <Line type="monotone" dataKey="재현율" stroke="var(--chart-1)" strokeWidth={2} dot={{ r: 4, strokeWidth: 2, stroke: 'var(--surface)', fill: 'var(--chart-1)' }} />
                  <Line type="monotone" dataKey="정밀도" stroke="var(--chart-2)" strokeWidth={2} strokeDasharray="5 3" dot={{ r: 4, strokeWidth: 2, stroke: 'var(--surface)', fill: 'var(--chart-2)' }} />
                </LineChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>
        <div className="card">
          <h2>읽는 법</h2>
          <dl className="kv small">
            <dt>재현율</dt><dd>정답 중 맞힌 비율. 낮으면 위반을 놓친다</dd>
            <dt>정밀도</dt><dd>남긴 지적 중 맞은 비율. 낮으면 엉뚱한 지적이 많다</dd>
            <dt>테스트 감지</dt><dd>일부러 넣은 버그로 테스트가 실패하는지, AI 가 원인 줄을 짚는지</dd>
          </dl>
          <p className="muted small">명령줄 <code>docker compose run --rm eval</code> 로 돌린 측정도 여기 기록됩니다.</p>
        </div>
      </div>

      <div className="card">
        <h2>기록</h2>
        {runs.length === 0 ? <div className="empty">아직 측정 기록이 없습니다</div> : (
          <div className="table-wrap">
            <table>
              <thead><tr><th>#</th><th>모델</th><th>상태</th><th className="num">맞힘</th><th className="num">놓침</th><th className="num">잘못</th><th className="num">재현율</th><th className="num">정밀도</th><th className="num">시간</th><th>시작</th></tr></thead>
              <tbody>
                {runs.map((r) => (
                  <tr key={r.id} className="clickable" onClick={() => navigate(`/eval/${r.id}`)} style={String(r.id) === id ? { background: 'var(--accent-soft)' } : undefined}>
                    <td className="muted">{r.id}</td>
                    <td className="small">{r.ai_model}</td>
                    <td><span className={`badge ${r.status}`}>{r.status === 'DONE' ? '완료' : r.status === 'RUNNING' ? '진행 중' : '실패'}</span></td>
                    <td className="num">{r.tp ?? '-'}</td>
                    <td className="num">{r.fn ?? '-'}</td>
                    <td className="num">{r.fp ?? '-'}</td>
                    <td className="num">{percent(r.tp, r.tp === null ? null : r.tp + (r.fn ?? 0))}</td>
                    <td className="num">{percent(r.tp, r.tp === null ? null : r.tp + (r.fp ?? 0))}</td>
                    <td className="num small">{fmtDuration(r.duration_ms)}</td>
                    <td className="small">{fmtTime(r.started_at)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {detail && (
        <div className="card">
          <div className="row" style={{ marginBottom: 10 }}>
            <h2 style={{ margin: 0 }}>#{detail.id} 케이스별 결과</h2>
            <span className="spacer" />
            <Link to="/eval" className="small">닫기</Link>
          </div>
          {detail.error && <div className="alert error">{detail.error}</div>}
          {detail.cases.length > 0 && (
            <div className="table-wrap">
              <table>
                <thead><tr><th>케이스</th><th className="num">맞힘</th><th>놓침</th><th>잘못</th><th className="num">뺀 지적</th><th>테스트 감지</th><th className="num">시간</th></tr></thead>
                <tbody>
                  {detail.cases.map((c) => (
                    <tr key={c.id}>
                      <td><b>{c.title}</b><div className="muted small mono">{c.id}</div>{c.error && <div className="small" style={{ color: 'var(--danger)' }}>{c.error}</div>}</td>
                      <td className="num">{c.tp}</td>
                      <td className="small">{c.fn > 0 ? c.missed.join(', ') : '-'}</td>
                      <td className="small mono">{c.fp > 0 ? c.wrong.join(', ') : '-'}</td>
                      <td className="num">{c.dropped}</td>
                      <td className="small">{c.testCheck}</td>
                      <td className="num small">{fmtDuration(c.ms)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {detail.report_md && <details style={{ marginTop: 14 }}><summary>측정표 원문 (eval-results/*.md 와 같음)</summary><div style={{ marginTop: 10 }}><Markdown text={detail.report_md} /></div></details>}
        </div>
      )}
    </div>
  )
}
