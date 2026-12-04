import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  api, ApiError, fmtTime, fmtTokens, fmtWait, KEY_STATUS, KeyPoolResponse, KeyUpdate, KIND_LABEL, PoolKey, PoolStrategy,
  Provider, PROVIDER_LABEL, SUGGEST,
} from '../api'

const PROVIDER_ORDER: Provider[] = ['ANTHROPIC', 'OPENAI', 'GEMINI', 'OLLAMA']

function useKeyPool(pollMs?: number) {
  const [data, setData] = useState<KeyPoolResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback(() => api<KeyPoolResponse>('/api/settings/keys').then((d) => { setData(d); setError(null) }).catch((e) => setError(e.message)), [])
  useEffect(() => {
    load()
    if (!pollMs) return
    const t = setInterval(load, pollMs)
    return () => clearInterval(t)
  }, [load, pollMs])
  return { data, error, load }
}

function StatusCell({ k }: { k: PoolKey }) {
  const st = KEY_STATUS[k.status]
  return (
    <div>
      <span className={`badge ${st.cls}`}>{st.label}{k.status === 'COOLDOWN' && k.cooldownSeconds > 0 ? ` · ${fmtWait(k.cooldownSeconds)}` : ''}</span>
      {k.lastKind && k.lastError && (
        <div className="small muted key-error" title={k.lastError}>
          {fmtTime(k.lastErrorAt)} {KIND_LABEL[k.lastKind] ?? k.lastKind}
        </div>
      )}
    </div>
  )
}

function UsageCell({ k }: { k: PoolKey }) {
  const u = k.usage
  return (
    <div className="small">
      <div><b>{u.todayCalls}</b>회{u.todayRateLimited > 0 && <span className="warn-text"> · 한도 {u.todayRateLimited}</span>}{u.todayFailures - u.todayRateLimited > 0 && <span className="muted"> · 실패 {u.todayFailures - u.todayRateLimited}</span>}</div>
      <div className="muted">토큰 {fmtTokens(u.todayInputTokens)} / {fmtTokens(u.todayOutputTokens)}</div>
    </div>
  )
}

const EMPTY: KeyUpdate = { label: '', provider: 'ANTHROPIC', apiKey: '', baseUrl: '', model: '', priority: null, enabled: true }

/** 설정 화면: 예비 키 추가·수정·삭제와 순서 정하기 */
export function KeyPoolCard() {
  const { data, error, load } = useKeyPool(15000)
  const [editing, setEditing] = useState<{ id: number | null; form: KeyUpdate; keySet: boolean; masked: string } | null>(null)
  const [msg, setMsg] = useState<{ kind: 'ok' | 'error' | 'info'; text: string } | null>(null)
  const [busy, setBusy] = useState<string | null>(null)

  if (error && !data) return <div className="card"><div className="alert error">{error}</div></div>
  if (!data) return <div className="card"><div className="empty">불러오는 중…</div></div>

  const run = async (label: string, fn: () => Promise<unknown>, ok?: string) => {
    setBusy(label)
    setMsg(null)
    try {
      await fn()
      if (ok) setMsg({ kind: 'ok', text: ok })
      await load()
    } catch (e) {
      setMsg({ kind: 'error', text: e instanceof ApiError ? e.message : '요청 실패' })
    } finally {
      setBusy(null)
    }
  }

  const setStrategy = (s: PoolStrategy) => run('strategy', () => api('/api/settings/keys/strategy', { method: 'PUT', body: { strategy: s } }))

  const startAdd = () => setEditing({ id: null, form: { ...EMPTY }, keySet: false, masked: '' })
  const startEdit = (k: PoolKey) => setEditing({
    id: k.id,
    form: { label: k.label, provider: k.provider, apiKey: '', baseUrl: k.baseUrl ?? '', model: k.customModel ?? '', priority: k.priority, enabled: k.enabled },
    keySet: k.keySet, masked: k.keyMasked,
  })

  const saveForm = () => {
    if (!editing) return
    const f = editing.form
    const body: KeyUpdate = { ...f, label: f.label.trim(), apiKey: f.apiKey?.trim() ? f.apiKey.trim() : editing.id === null ? '' : null }
    return run('save', async () => {
      if (editing.id === null) await api('/api/settings/keys', { method: 'POST', body })
      else await api(`/api/settings/keys/${editing.id}`, { method: 'PUT', body })
      setEditing(null)
    }, editing.id === null ? '예비 키를 추가했습니다. 다음 호출부터 순서에 들어갑니다.' : '저장했습니다.')
  }

  const toggle = (k: PoolKey) => run(`toggle-${k.ref}`, () => api(`/api/settings/keys/${k.id}`, {
    method: 'PUT', body: { label: k.label, provider: k.provider, apiKey: null, baseUrl: k.baseUrl, model: k.customModel, priority: k.priority, enabled: !k.enabled },
  }))

  const remove = (k: PoolKey) => {
    if (!window.confirm(`"${k.label}" 키를 지울까요? 사용량 기록도 같이 지워집니다.`)) return
    run(`del-${k.ref}`, () => api(`/api/settings/keys/${k.id}`, { method: 'DELETE' }), '지웠습니다.')
  }

  const resume = (k: PoolKey) => run(`resume-${k.ref}`, () => api('/api/settings/keys/resume', { method: 'POST', body: { ref: k.ref } }))

  const test = async (k: PoolKey) => {
    setBusy(`test-${k.ref}`)
    setMsg({ kind: 'info', text: `"${k.label}" 로 짧은 질문을 보내는 중…` })
    try {
      const r = await api<{ ok: boolean; model: string; answer?: string; ms?: number; error?: string }>(`/api/settings/keys/${k.id}/test`, { method: 'POST' })
      setMsg(r.ok ? { kind: 'ok', text: `연결됨: ${k.label} (${r.model}) 이(가) ${((r.ms ?? 0) / 1000).toFixed(1)}초 만에 "${r.answer}" 라고 답했습니다.` } : { kind: 'error', text: `연결 실패 (${k.label}, ${r.model}): ${r.error}` })
    } catch (e) {
      setMsg({ kind: 'error', text: e instanceof ApiError ? e.message : '요청 실패' })
    } finally {
      setBusy(null)
    }
  }

  const spareCount = data.keys.filter((k) => !k.primary).length

  return (
    <div className="card stack">
      <div className="row">
        <div>
          <h2 style={{ margin: 0 }}>예비 키 (여러 키 묶어 쓰기)</h2>
          <p className="muted small" style={{ margin: '4px 0 0' }}>
            위 기본 설정이 한도(429)·크레딧 소진·장애로 막히면 그 키를 잠시 쉬게 하고 아래 순서대로 다음 키로 바로 넘깁니다.
            다른 회사 키로 넘어가면 그 키의 모델로 보냅니다.
          </p>
        </div>
      </div>

      <div className="alert info small">
        본인이 가진 키(개인 키, 회사 키, 다른 회사 AI 키)를 묶는 용도입니다.
        같은 회사의 무료 계정을 여러 개 만들어 한도를 피하는 건 대부분 이용 약관 위반이라 권하지 않습니다.
      </div>

      {data.envOverrides && <div className="alert warn small">측정(eval) 모드에서는 결과를 다시 내기 쉽게 기본 설정 하나만 씁니다.</div>}

      <div className="segmented segmented-2">
        <button className={data.strategy === 'PRIORITY' ? 'active' : ''} onClick={() => setStrategy('PRIORITY')} disabled={busy !== null}>
          <strong>순서대로</strong><span>기본 설정을 먼저 쓰고, 막히면 우선순위 순서로 넘어감</span>
        </button>
        <button className={data.strategy === 'ROUND_ROBIN' ? 'active' : ''} onClick={() => setStrategy('ROUND_ROBIN')} disabled={busy !== null}>
          <strong>돌아가며 나눠 쓰기</strong><span>호출마다 다음 키로. 키마다 한도가 따로면 덜 막힘 (모델이 섞일 수 있음)</span>
        </button>
      </div>

      <div className="table-wrap">
        <table className="key-table">
          <thead><tr><th className="num">순서</th><th>이름</th><th>모델</th><th>키</th><th>상태</th><th>오늘</th><th></th></tr></thead>
          <tbody>
            {data.keys.map((k) => (
              <tr key={k.ref} className={k.enabled ? '' : 'disabled-row'}>
                <td className="num">{k.primary ? '기본' : k.enabled ? k.order : '-'}</td>
                <td><b>{k.label}</b><div className="small muted">{PROVIDER_LABEL[k.provider]}{!k.primary && k.priority !== null ? ` · 우선순위 ${k.priority}` : ''}</div></td>
                <td className="small mono">{k.model}</td>
                <td className={k.provider === 'OLLAMA' ? 'small' : 'small mono'}>{k.provider === 'OLLAMA' ? <span className="muted">필요 없음</span> : k.keySet ? k.keyMasked : <span className="muted">없음</span>}</td>
                <td><StatusCell k={k} /></td>
                <td><UsageCell k={k} /></td>
                <td>
                  <div className="row key-actions">
                    {k.status === 'COOLDOWN' && <button className="btn btn-sm" onClick={() => resume(k)} disabled={busy !== null}>바로 다시 쓰기</button>}
                    {k.primary ? <span className="small muted">위 카드에서 수정</span> : (
                      <>
                        <button className="btn btn-sm" onClick={() => test(k)} disabled={busy !== null}>{busy === `test-${k.ref}` ? '확인 중…' : '테스트'}</button>
                        <button className="btn btn-sm" onClick={() => startEdit(k)} disabled={busy !== null}>수정</button>
                        <button className="btn btn-sm" onClick={() => toggle(k)} disabled={busy !== null}>{k.enabled ? '끄기' : '켜기'}</button>
                        <button className="btn btn-sm btn-ghost danger-text" onClick={() => remove(k)} disabled={busy !== null}>삭제</button>
                      </>
                    )}
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {spareCount === 0 && !editing && <div className="muted small">아직 예비 키가 없습니다. 지금은 기본 설정 하나만 씁니다.</div>}

      {editing ? (
        <div className="key-form stack">
          <h3 style={{ margin: 0 }}>{editing.id === null ? '예비 키 추가' : `"${editing.form.label}" 수정`}</h3>
          <div className="form-grid">
            <label className="field">회사
              <select value={editing.form.provider} onChange={(e) => setEditing({ ...editing, form: { ...editing.form, provider: e.target.value as Provider, model: '' } })}>
                {PROVIDER_ORDER.map((p) => <option key={p} value={p}>{PROVIDER_LABEL[p]}</option>)}
              </select>
            </label>
            <label className="field">이름
              <input value={editing.form.label} placeholder="예: 회사 Claude 키, 개인 Gemini 키" onChange={(e) => setEditing({ ...editing, form: { ...editing.form, label: e.target.value } })} />
            </label>
            {editing.form.provider !== 'OLLAMA' && (
              <label className="field">API 키
                <input type="password" autoComplete="off" value={editing.form.apiKey ?? ''}
                  placeholder={editing.keySet ? `저장됨 (${editing.masked}) · 바꿀 때만 입력` : 'API 키'}
                  onChange={(e) => setEditing({ ...editing, form: { ...editing.form, apiKey: e.target.value } })} />
                <span className="hint">AES-GCM 으로 암호화해 DB 에 저장합니다. 화면에는 가린 값만 보입니다</span>
              </label>
            )}
            <label className="field">모델 (선택)
              <input list="pool-models" value={editing.form.model} placeholder="비우면 기본 설정의 그 회사 모델"
                onChange={(e) => setEditing({ ...editing, form: { ...editing.form, model: e.target.value } })} />
              <datalist id="pool-models">{SUGGEST[editing.form.provider].model.map((m) => <option key={m} value={m} />)}</datalist>
              <span className="hint">기본 설정과 같은 회사이고 비워 두면 라우팅(가벼운/고성능) 모델도 그대로 이어받습니다</span>
            </label>
            <label className="field">{editing.form.provider === 'OLLAMA' ? 'Ollama 주소 (선택)' : 'API 주소 (선택)'}
              <input value={editing.form.baseUrl} placeholder={editing.form.provider === 'OLLAMA' ? '비우면 기본 설정의 Ollama 주소' : '회사 게이트웨이를 거칠 때만'}
                onChange={(e) => setEditing({ ...editing, form: { ...editing.form, baseUrl: e.target.value } })} />
            </label>
            <label className="field">우선순위
              <input type="number" value={editing.form.priority ?? ''} placeholder="비우면 맨 뒤"
                onChange={(e) => setEditing({ ...editing, form: { ...editing.form, priority: e.target.value === '' ? null : Number(e.target.value) } })} />
              <span className="hint">작을수록 먼저 씁니다. 기본 설정은 늘 맨 앞입니다</span>
            </label>
          </div>
          <div className="row">
            <button className="btn" onClick={() => setEditing(null)} disabled={busy !== null}>취소</button>
            <button className="btn btn-primary" onClick={saveForm} disabled={busy !== null || !editing.form.label.trim()}>{busy === 'save' ? '저장 중…' : '저장'}</button>
          </div>
        </div>
      ) : (
        <div><button className="btn" onClick={startAdd}>+ 예비 키 추가</button></div>
      )}

      {msg && <div className={`alert ${msg.kind}`}>{msg.text}</div>}
    </div>
  )
}

/** 대시보드: 키별 상태와 오늘 사용량 */
export function KeyStatusCard() {
  const { data, error } = useKeyPool(10000)
  if (error) return null
  if (!data) return null
  const keys = data.keys.filter((k) => k.enabled)
  const total = keys.reduce((a, k) => a + k.usage.todayCalls, 0)
  const ready = keys.filter((k) => k.status === 'READY').length
  return (
    <div className="card">
      <div className="row" style={{ marginBottom: 8 }}>
        <h2 style={{ margin: 0 }}>AI 키 상태</h2>
        <span className="muted small">사용 가능 {ready}/{keys.length} · 오늘 호출 {total}회 · {data.strategy === 'ROUND_ROBIN' ? '돌아가며 나눠 쓰기' : '순서대로'}</span>
        <span className="spacer" />
        <Link to="/settings" className="small">키 관리</Link>
      </div>
      <div className="table-wrap">
        <table>
          <thead><tr><th>키</th><th>상태</th><th className="num">오늘 호출</th><th className="num">한도 걸림</th><th className="num">오늘 토큰 (입력/출력)</th><th className="num">누적 호출</th><th>마지막 사용</th></tr></thead>
          <tbody>
            {keys.map((k) => (
              <tr key={k.ref}>
                <td><b>{k.label}</b> <span className="small muted">{PROVIDER_LABEL[k.provider]} · {k.model}</span></td>
                <td><StatusCell k={k} /></td>
                <td className="num">{k.usage.todayCalls}</td>
                <td className="num">{k.usage.todayRateLimited || <span className="muted">0</span>}</td>
                <td className="num small">{fmtTokens(k.usage.todayInputTokens)} / {fmtTokens(k.usage.todayOutputTokens)}</td>
                <td className="num">{k.usage.totalCalls}</td>
                <td className="small">{fmtTime(k.usage.lastUsedAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}
