import { useEffect, useMemo, useState } from 'react'
import { api, Ruleset } from '../api'

export default function RulesPage() {
  const [sets, setSets] = useState<Ruleset[]>([])
  const [active, setActive] = useState<string>('')
  const [q, setQ] = useState('')

  useEffect(() => {
    api<Ruleset[]>('/api/rules').then((r) => {
      setSets(r)
      setActive((r.find((s) => s.isDefault) ?? r[0])?.name ?? '')
    })
  }, [])

  const set = sets.find((s) => s.name === active)
  const rules = useMemo(() => (set?.rules ?? []).filter((r) => !q || (r.id + r.title + r.body).toLowerCase().includes(q.toLowerCase())), [set, q])

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <h1>규칙</h1>
          <p>AI 는 여기 있는 규칙만 근거로 지적합니다. 규칙은 서버의 <code>rulesets/</code> 폴더에 있는 마크다운이고, 바꾸면 다시 시작할 때 바뀐 것만 다시 색인합니다.</p>
        </div>
      </div>
      <div className="row">
        {sets.map((s) => (
          <button key={s.name} className={`btn ${s.name === active ? 'btn-primary' : ''}`} onClick={() => setActive(s.name)}>
            {s.name}{s.isDefault ? ' (기본)' : ''} · {s.rules.length}
          </button>
        ))}
        <span className="spacer" />
        <input style={{ maxWidth: 260 }} placeholder="규칙 검색" value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      {set && set.indexed < set.rules.length && <div className="alert warn">색인된 규칙 {set.indexed}건 / 전체 {set.rules.length}건. 임베딩 모델(Ollama bge-m3)이 떠 있는지 확인하세요.</div>}
      <div className="grid grid-2">
        {rules.map((r) => (
          <div className="card" key={r.id}>
            <div className="row" style={{ marginBottom: 6 }}>
              <span className="badge plain mono">{r.id}</span>
              <b>{r.title}</b>
            </div>
            <p style={{ margin: '0 0 10px', whiteSpace: 'pre-wrap' }}>{r.body}</p>
            <dl className="kv small">
              <dt>적용</dt><dd>{r.appliesTo.join(', ')}</dd>
              {r.source && <><dt>출처</dt><dd>{r.source}</dd></>}
              <dt>단서</dt><dd>{r.cue ? <code>{r.cue}</code> : <span className="muted">없음 → AI 재확인을 한 번 더 거침</span>}</dd>
            </dl>
          </div>
        ))}
      </div>
    </div>
  )
}
