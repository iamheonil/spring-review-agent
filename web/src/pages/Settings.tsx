import { Fragment, useEffect, useState } from 'react'
import { AiUpdate, AiView, api, ApiError, Provider, SettingsResponse } from '../api'

const PROVIDERS: { key: Provider; name: string; desc: string }[] = [
  { key: 'OLLAMA', name: '로컬 Ollama', desc: '코드가 밖으로 나가지 않음. 폐쇄망 OK, GPU 없으면 느림' },
  { key: 'ANTHROPIC', name: 'Claude API', desc: '회사·개인 Anthropic API 키로 빠르게' },
  { key: 'OPENAI', name: 'OpenAI API', desc: 'OpenAI API 키 (Responses API)' },
  { key: 'GEMINI', name: 'Google AI Studio', desc: 'Gemini API 키 (aistudio.google.com 에서 발급)' },
]

// 고르기 쉽게 띄우는 추천값. 직접 입력해도 된다
const SUGGEST: Record<Provider, { model: string[]; light: string; heavy: string }> = {
  OLLAMA: { model: ['qwen2.5-coder:7b', 'qwen2.5-coder:3b', 'qwen2.5-coder:14b'], light: 'qwen2.5-coder:3b', heavy: 'qwen2.5-coder:7b' },
  ANTHROPIC: { model: ['claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5'], light: 'claude-haiku-5-5', heavy: 'claude-opus-5-5' },
  OPENAI: { model: ['gpt-6.2-sol', 'gpt-6.2-astra', 'gpt-6-luna'], light: 'gpt-6-luna', heavy: 'gpt-6.2-astra' },
  GEMINI: { model: ['gemini-3.8-flash', 'gemini-4-argon', 'gemini-3.5-flash-lite'], light: 'gemini-3.5-flash-lite', heavy: 'gemini-4-argon' },
}

const ENV_LABEL: Record<string, string> = {
  embeddingModel: '규칙 검색 임베딩',
  defaultRuleset: '기본 규칙 세트',
  githubApiUrl: 'GitHub API',
  githubTokenSet: 'GITHUB_TOKEN',
  webhookSecretSet: 'WEBHOOK_SECRET',
  testsMode: '관련 테스트 실행',
  slackEnabled: 'Slack 알림',
  topK: '파일당 검색 규칙 수',
  maxFiles: 'PR 당 최대 파일 수',
}

type Form = Omit<AiUpdate, 'anthropicApiKey' | 'openaiApiKey' | 'geminiApiKey'> & { anthropicApiKey: string; openaiApiKey: string; geminiApiKey: string }

function toForm(v: AiView): Form {
  return {
    provider: v.provider, ollamaUrl: v.ollamaUrl ?? '', ollamaModel: v.ollamaModel ?? '',
    anthropicApiKey: '', anthropicBaseUrl: v.anthropicBaseUrl ?? '', anthropicModel: v.anthropicModel ?? '',
    openaiApiKey: '', openaiBaseUrl: v.openaiBaseUrl ?? '', openaiModel: v.openaiModel ?? '',
    geminiApiKey: '', geminiBaseUrl: v.geminiBaseUrl ?? '', geminiModel: v.geminiModel ?? '',
    lightModel: v.lightModel ?? '', heavyModel: v.heavyModel ?? '',
  }
}

export default function SettingsPage() {
  const [view, setView] = useState<AiView | null>(null)
  const [env, setEnv] = useState<SettingsResponse['env']>({})
  const [form, setForm] = useState<Form | null>(null)
  const [clear, setClear] = useState<{ anthropic: boolean; openai: boolean; gemini: boolean }>({ anthropic: false, openai: false, gemini: false })
  const [ollamaModels, setOllamaModels] = useState<string[] | null>(null)
  const [ollamaError, setOllamaError] = useState<string | null>(null)
  const [msg, setMsg] = useState<{ kind: 'ok' | 'error' | 'info'; text: string } | null>(null)
  const [busy, setBusy] = useState<'save' | 'test' | null>(null)
  const [routing, setRouting] = useState(false)

  useEffect(() => {
    api<SettingsResponse>('/api/settings').then((r) => {
      setView(r.ai)
      setEnv(r.env)
      setForm(toForm(r.ai))
      setRouting(!!(r.ai.lightModel && r.ai.heavyModel))
    })
  }, [])

  useEffect(() => {
    if (form?.provider !== 'OLLAMA') return
    const t = setTimeout(() => {
      api<{ ok: boolean; models: string[]; error?: string }>(`/api/settings/ollama-models?url=${encodeURIComponent(form.ollamaUrl)}`)
        .then((r) => { setOllamaModels(r.ok ? r.models : null); setOllamaError(r.ok ? null : r.error ?? '연결 실패') })
    }, 400)
    return () => clearTimeout(t)
  }, [form?.provider, form?.ollamaUrl])

  if (!form || !view) return <div className="empty">불러오는 중…</div>

  const set = <K extends keyof Form>(k: K, v: Form[K]) => setForm({ ...form, [k]: v })

  const payload = (): AiUpdate => ({
    ...form,
    anthropicApiKey: clear.anthropic ? '' : form.anthropicApiKey.trim() ? form.anthropicApiKey.trim() : null,
    openaiApiKey: clear.openai ? '' : form.openaiApiKey.trim() ? form.openaiApiKey.trim() : null,
    geminiApiKey: clear.gemini ? '' : form.geminiApiKey.trim() ? form.geminiApiKey.trim() : null,
    lightModel: routing ? form.lightModel : '',
    heavyModel: routing ? form.heavyModel : '',
  })

  const save = async () => {
    setBusy('save')
    setMsg(null)
    try {
      const v = await api<AiView>('/api/settings/ai', { method: 'PUT', body: payload() })
      setView(v)
      setForm(toForm(v))
      setClear({ anthropic: false, openai: false, gemini: false })
      setMsg({ kind: 'ok', text: '저장했습니다. 다음 리뷰부터 이 설정으로 판정합니다 (재시작 필요 없음).' })
    } catch (e) {
      setMsg({ kind: 'error', text: e instanceof ApiError ? e.message : '저장 실패' })
    } finally {
      setBusy(null)
    }
  }

  const test = async () => {
    setBusy('test')
    setMsg({ kind: 'info', text: '모델에 짧은 질문을 보내는 중… (로컬 CPU 면 처음에 수십 초 걸릴 수 있음)' })
    try {
      const r = await api<{ ok: boolean; model: string; answer?: string; ms?: number; error?: string }>('/api/settings/ai/test', { method: 'POST', body: payload() })
      setMsg(r.ok ? { kind: 'ok', text: `연결됨: ${r.model} 이(가) ${((r.ms ?? 0) / 1000).toFixed(1)}초 만에 "${r.answer}" 라고 답했습니다.` } : { kind: 'error', text: `연결 실패 (${r.model}): ${r.error}` })
    } catch (e) {
      setMsg({ kind: 'error', text: e instanceof ApiError ? e.message : '요청 실패' })
    } finally {
      setBusy(null)
    }
  }

  const p = form.provider
  const sug = SUGGEST[p]

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <h1>설정</h1>
          <p>판정에 쓸 AI 를 고릅니다. 규칙 검색(임베딩)은 늘 로컬 Ollama 라 규칙 문서는 밖으로 나가지 않습니다.</p>
        </div>
      </div>

      {view.envOverrides && <div className="alert warn">측정(eval) 모드로 떠 있어 환경 변수 값이 우선합니다. 여기서 저장해도 이 실행에는 반영되지 않습니다.</div>}

      <div className="card stack">
        <h2 style={{ margin: 0 }}>판정 모델</h2>
        <div className="segmented">
          {PROVIDERS.map((x) => (
            <button key={x.key} className={p === x.key ? 'active' : ''} onClick={() => set('provider', x.key)}>
              <strong>{x.name}</strong><span>{x.desc}</span>
            </button>
          ))}
        </div>

        {p !== 'OLLAMA' && <div className="alert info small">클라우드 API 를 고르면 PR 의 바뀐 코드 일부와 검색된 규칙이 해당 회사 API 로 전송됩니다. 회사 정책을 확인하세요.</div>}

        {p === 'OLLAMA' && (
          <div className="form-grid">
            <label className="field">Ollama 주소<input value={form.ollamaUrl} onChange={(e) => set('ollamaUrl', e.target.value)} /><span className="hint">docker compose 로 띄웠으면 http://ollama:11434</span></label>
            <label className="field">모델
              <input list="ollama-models" value={form.ollamaModel} onChange={(e) => set('ollamaModel', e.target.value)} />
              <datalist id="ollama-models">{(ollamaModels ?? sug.model).map((m) => <option key={m} value={m} />)}</datalist>
              <span className="hint">{ollamaError ? `Ollama 에 연결하지 못함: ${ollamaError}` : ollamaModels ? `받아 둔 모델 ${ollamaModels.length}개: ${ollamaModels.join(', ') || '없음'}` : '모델 목록 확인 중…'}</span>
            </label>
          </div>
        )}

        {p === 'ANTHROPIC' && (
          <div className="form-grid">
            <KeyField label="Claude API 키" set={view.anthropicKeySet} masked={view.anthropicKeyMasked} value={form.anthropicApiKey}
              onChange={(v) => set('anthropicApiKey', v)} cleared={clear.anthropic} onClear={(c) => setClear({ ...clear, anthropic: c })} placeholder="sk-ant-..." />
            <label className="field">모델
              <input list="anthropic-models" value={form.anthropicModel} onChange={(e) => set('anthropicModel', e.target.value)} />
              <datalist id="anthropic-models">{sug.model.map((m) => <option key={m} value={m} />)}</datalist>
            </label>
            <label className="field">API 주소 (선택)<input placeholder="https://api.anthropic.com" value={form.anthropicBaseUrl} onChange={(e) => set('anthropicBaseUrl', e.target.value)} /><span className="hint">회사 프록시·게이트웨이를 거칠 때만</span></label>
          </div>
        )}

        {p === 'OPENAI' && (
          <div className="form-grid">
            <KeyField label="OpenAI API 키" set={view.openaiKeySet} masked={view.openaiKeyMasked} value={form.openaiApiKey}
              onChange={(v) => set('openaiApiKey', v)} cleared={clear.openai} onClear={(c) => setClear({ ...clear, openai: c })} placeholder="sk-..." />
            <label className="field">모델
              <input list="openai-models" value={form.openaiModel} onChange={(e) => set('openaiModel', e.target.value)} />
              <datalist id="openai-models">{sug.model.map((m) => <option key={m} value={m} />)}</datalist>
            </label>
            <label className="field">API 주소 (선택)<input placeholder="https://api.openai.com/v1" value={form.openaiBaseUrl} onChange={(e) => set('openaiBaseUrl', e.target.value)} /><span className="hint">Azure·사내 게이트웨이 등</span></label>
          </div>
        )}

        {p === 'GEMINI' && (
          <div className="form-grid">
            <KeyField label="Gemini API 키" set={view.geminiKeySet} masked={view.geminiKeyMasked} value={form.geminiApiKey}
              onChange={(v) => set('geminiApiKey', v)} cleared={clear.gemini} onClear={(c) => setClear({ ...clear, gemini: c })} placeholder="AIza..." />
            <label className="field">모델
              <input list="gemini-models" value={form.geminiModel} onChange={(e) => set('geminiModel', e.target.value)} />
              <datalist id="gemini-models">{sug.model.map((m) => <option key={m} value={m} />)}</datalist>
            </label>
            <label className="field">API 주소 (선택)<input placeholder="https://generativelanguage.googleapis.com" value={form.geminiBaseUrl} onChange={(e) => set('geminiBaseUrl', e.target.value)} /><span className="hint">사내 게이트웨이를 거칠 때만</span></label>
          </div>
        )}

        <div>
          <label className="row" style={{ fontWeight: 600, cursor: 'pointer' }}>
            <input type="checkbox" style={{ width: 'auto' }} checked={routing} onChange={(e) => {
              setRouting(e.target.checked)
              if (e.target.checked && !form.lightModel && !form.heavyModel) setForm({ ...form, lightModel: sug.light, heavyModel: sug.heavy })
            }} />
            파일마다 모델 나눠 쓰기 (라우팅)
          </label>
          <p className="muted small" style={{ margin: '4px 0 10px' }}>작게 바뀐 컨트롤러·DTO 는 가벼운 모델, 서비스·SQL 이나 많이 바뀐 파일과 테스트 실패 원인 분석은 고성능 모델로 봅니다.</p>
          {routing && (
            <div className="form-grid">
              <label className="field">가벼운 모델<input value={form.lightModel} onChange={(e) => set('lightModel', e.target.value)} placeholder={sug.light} /></label>
              <label className="field">고성능 모델<input value={form.heavyModel} onChange={(e) => set('heavyModel', e.target.value)} placeholder={sug.heavy} /></label>
            </div>
          )}
        </div>

        {msg && <div className={`alert ${msg.kind}`}>{msg.text}</div>}
        <div className="row">
          <button className="btn" onClick={test} disabled={busy !== null}>{busy === 'test' ? '확인 중…' : '연결 테스트'}</button>
          <button className="btn btn-primary" onClick={save} disabled={busy !== null}>{busy === 'save' ? '저장 중…' : '저장'}</button>
        </div>
      </div>

      <div className="card">
        <h2>서버 환경 (환경 변수로만 바꿈)</h2>
        <dl className="kv">
          {Object.entries(env).map(([k, v]) => (
            <Fragment key={k}><dt>{ENV_LABEL[k] ?? k}</dt><dd>{typeof v === 'boolean' ? (v ? '설정됨' : <span className="muted">없음</span>) : String(v)}</dd></Fragment>
          ))}
        </dl>
      </div>
    </div>
  )
}

function KeyField({ label, set, masked, value, onChange, cleared, onClear, placeholder }: {
  label: string; set: boolean; masked: string; value: string; onChange: (v: string) => void
  cleared: boolean; onClear: (c: boolean) => void; placeholder: string
}) {
  return (
    <label className="field">{label}
      <input type="password" autoComplete="off" value={value} disabled={cleared}
        placeholder={set ? `저장됨 (${masked}) · 바꿀 때만 입력` : placeholder} onChange={(e) => onChange(e.target.value)} />
      <span className="hint">
        {set ? <>암호화해서 저장됨. {cleared ? <a href="#" onClick={(e) => { e.preventDefault(); onClear(false) }}>지우기 취소</a> : <a href="#" onClick={(e) => { e.preventDefault(); onClear(true) }}>저장된 키 지우기</a>}</> : '저장된 키 없음. 넣으면 AES-GCM 으로 암호화해 DB 에 저장합니다'}
      </span>
    </label>
  )
}
