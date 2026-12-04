// 서버 API 호출. 세션 쿠키로 로그인 상태를 유지하고, 바꾸는 요청에는 CSRF 토큰(XSRF-TOKEN 쿠키)을 헤더로 붙인다.

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message)
  }
}

function xsrfToken(): string | undefined {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/)
  return m ? decodeURIComponent(m[1]) : undefined
}

let onUnauthorized: () => void = () => {}
export function setUnauthorizedHandler(fn: () => void) {
  onUnauthorized = fn
}

export async function api<T>(path: string, init: { method?: string; body?: unknown } = {}): Promise<T> {
  const method = init.method ?? 'GET'
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (init.body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const token = xsrfToken()
    if (token) headers['X-XSRF-TOKEN'] = token
  }
  const res = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  })
  if (res.status === 401 && !path.startsWith('/api/auth/')) {
    onUnauthorized()
  }
  const text = await res.text()
  const data = text ? JSON.parse(text) : null
  if (!res.ok) {
    throw new ApiError(res.status, (data && (data.error || data.message)) || `요청 실패 (${res.status})`)
  }
  return data as T
}

// ---- 응답 타입 ----

export type JobStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED'

export interface JobRow {
  id: number
  repository: string
  prNumber: number
  headSha: string
  status: JobStatus
  attempts: number
  findings: number | null
  commentUrl: string | null
  aiProvider: string | null
  aiModel: string | null
  lastError: string | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  durationMs: number | null
}

export interface Dashboard {
  summary: {
    total: number
    queued: number
    running: number
    done: number
    failed: number
    findings: number
    avgDurationMs: number | null
    last7Days: number
  }
  daily: { day: string; reviews: number; findings: number }[]
  recent: JobRow[]
  topRules: { ruleId: string; title: string; count: number }[]
  ai: string
  ruleset: string
  indexedRules: number
  latestEval: EvalRunRow | null
}

export interface Finding {
  ruleId: string
  path: string
  line: number
  message: string
  suggestion: string
}

export interface DiffLine {
  lineNumber: number
  content: string
  added: boolean
}

export interface FileDiff {
  path: string
  layer: string
  lines: DiffLine[]
}

export interface TestRun {
  passed: boolean
  testClasses: string[]
  failures: string[]
  outputTail: string
}

export interface ReviewSteps {
  FETCH_DIFF?: { files: FileDiff[]; skippedFiles: string[] }
  IMPACT?: { result: { changedMethods: string[]; paths: string[]; affectedTypes: string[] }; error: string | null }
  RETRIEVE_RULES?: { byPath: Record<string, { id: string; title: string }[]> }
  JUDGE?: { findings: Finding[]; failedFiles: string[]; routes: Record<string, string> }
  VERIFY?: { kept: Finding[]; dropped: Finding[] }
  RECHECK?: { kept: Finding[]; dropped: Finding[] }
  TESTS?: { status: string; testClasses: string[]; runs: TestRun[]; flaky: string[]; note: string | null }
  FAILURE_ANALYSIS?: { summary: string; suspects: { path: string; line: number; reason: string }[] }
  PUBLISH?: { commentUrl: string; findings: number; report: string | null }
  NOTIFY?: { sent: boolean }
}

export interface ReviewDetail {
  job: JobRow
  steps: ReviewSteps
  stepTimes: { step: string; completedAt: string }[]
  ruleTitles: Record<string, string>
}

export interface EvalRunRow {
  id: number
  status: 'RUNNING' | 'DONE' | 'FAILED'
  ai_provider: string | null
  ai_model: string | null
  total_cases?: number
  done_cases?: number
  tp: number | null
  fn: number | null
  fp: number | null
  duration_ms: number | null
  error?: string | null
  started_at?: string | number
  finished_at: string | number | null
}

export interface EvalCaseResult {
  id: string
  title: string
  tp: number
  fn: number
  fp: number
  missed: string[]
  wrong: string[]
  dropped: number
  testCheck: string
  ms: number
  error: string | null
}

export interface EvalRunDetail extends EvalRunRow {
  report_md: string | null
  cases: EvalCaseResult[]
}

export interface Rule {
  ruleset: string
  id: string
  title: string
  appliesTo: string[]
  body: string
  source: string
  cue: string | null
}

export interface Ruleset {
  name: string
  indexed: number
  isDefault: boolean
  rules: Rule[]
}

export type Provider = 'OLLAMA' | 'ANTHROPIC' | 'OPENAI' | 'GEMINI'

export interface AiView {
  provider: Provider
  ollamaUrl: string
  ollamaModel: string
  anthropicKeySet: boolean
  anthropicKeyMasked: string
  anthropicBaseUrl: string
  anthropicModel: string
  openaiKeySet: boolean
  openaiKeyMasked: string
  openaiBaseUrl: string
  openaiModel: string
  geminiKeySet: boolean
  geminiKeyMasked: string
  geminiBaseUrl: string
  geminiModel: string
  lightModel: string
  heavyModel: string
  envOverrides: boolean
}

export interface SettingsResponse {
  ai: AiView
  env: Record<string, string | number | boolean>
}

export interface AiUpdate {
  provider: Provider
  ollamaUrl: string
  ollamaModel: string
  anthropicApiKey: string | null
  anthropicBaseUrl: string
  anthropicModel: string
  openaiApiKey: string | null
  openaiBaseUrl: string
  openaiModel: string
  geminiApiKey: string | null
  geminiBaseUrl: string
  geminiModel: string
  lightModel: string
  heavyModel: string
}

// ---- 표시용 ----

export function fmtTime(v: string | number | null | undefined): string {
  if (v === null || v === undefined || v === '') return '-'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return String(v)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getMonth() + 1}/${d.getDate()} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function fmtDuration(ms: number | null | undefined): string {
  if (ms === null || ms === undefined) return '-'
  if (ms < 1000) return `${ms}ms`
  const s = ms / 1000
  if (s < 60) return `${s.toFixed(1)}초`
  const m = Math.floor(s / 60)
  return `${m}분 ${Math.round(s % 60)}초`
}

export function percent(a: number | null, b: number | null): string {
  if (a === null || b === null || b === 0) return '-'
  return `${Math.round((a * 1000) / b) / 10}%`
}

export const STATUS_LABEL: Record<string, string> = {
  QUEUED: '대기',
  RUNNING: '진행 중',
  DONE: '완료',
  FAILED: '실패',
}

export const PROVIDER_LABEL: Record<string, string> = {
  OLLAMA: '로컬 Ollama',
  ANTHROPIC: 'Claude',
  OPENAI: 'OpenAI',
  GEMINI: 'Gemini',
}
