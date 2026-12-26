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

export type JobStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'SUPERSEDED'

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
  BUGS?: { kept: Finding[]; dropped: Finding[]; failedFiles: string[] }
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

export type KeyStatus = 'READY' | 'COOLDOWN' | 'NO_KEY' | 'DISABLED'

export interface KeyUsage {
  todayCalls: number
  todayFailures: number
  todayRateLimited: number
  todayInputTokens: number
  todayOutputTokens: number
  totalCalls: number
  totalInputTokens: number
  totalOutputTokens: number
  lastUsedAt: string | null
}

export interface PoolKey {
  ref: string
  id: number | null
  label: string
  provider: Provider
  model: string
  /** 키에 정해 둔 모델. 비어 있으면 기본 설정 모델을 이어받는다 */
  customModel: string
  baseUrl: string
  keySet: boolean
  keyMasked: string
  priority: number | null
  enabled: boolean
  primary: boolean
  order: number
  status: KeyStatus
  cooldownSeconds: number
  lastError: string | null
  lastKind: string | null
  lastErrorAt: string | null
  usage: KeyUsage
}

export type PoolStrategy = 'PRIORITY' | 'ROUND_ROBIN'

export interface KeyPoolResponse {
  strategy: PoolStrategy
  envOverrides: boolean
  keys: PoolKey[]
}

export interface KeyUpdate {
  label: string
  provider: Provider
  apiKey: string | null
  baseUrl: string
  model: string
  priority: number | null
  enabled: boolean
}

// 고르기 쉽게 띄우는 추천값. 직접 입력해도 된다
export const SUGGEST: Record<Provider, { model: string[]; light: string; heavy: string }> = {
  OLLAMA: { model: ['qwen2.5-coder:7b', 'qwen2.5-coder:3b', 'qwen2.5-coder:14b'], light: 'qwen2.5-coder:3b', heavy: 'qwen2.5-coder:7b' },
  ANTHROPIC: { model: ['claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5'], light: 'claude-haiku-5-5', heavy: 'claude-opus-5-5' },
  OPENAI: { model: ['gpt-6.2-sol', 'gpt-6.2-astra', 'gpt-6-luna'], light: 'gpt-6-luna', heavy: 'gpt-6.2-astra' },
  GEMINI: { model: ['gemini-3.8-flash', 'gemini-4-argon', 'gemini-3.5-flash-lite'], light: 'gemini-3.5-flash-lite', heavy: 'gemini-4-argon' },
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
  SUPERSEDED: '새 커밋으로 대체',
}

export const PROVIDER_LABEL: Record<string, string> = {
  OLLAMA: '로컬 Ollama',
  ANTHROPIC: 'Claude',
  OPENAI: 'OpenAI',
  GEMINI: 'Gemini',
}

export const KEY_STATUS: Record<KeyStatus, { label: string; cls: string }> = {
  READY: { label: '사용 가능', cls: 'ok' },
  COOLDOWN: { label: '쉬는 중', cls: 'warn' },
  NO_KEY: { label: '키 없음', cls: 'bad' },
  DISABLED: { label: '꺼 둠', cls: 'plain' },
}

export const KIND_LABEL: Record<string, string> = {
  RATE_LIMIT: '분당 한도',
  QUOTA: '크레딧·하루 한도 소진',
  AUTH: '인증 실패',
  UNAVAILABLE: '서버 장애·연결 실패',
  FATAL: '요청 오류',
}

export function fmtTokens(n: number | null | undefined): string {
  if (!n) return '0'
  if (n < 1000) return String(n)
  if (n < 1_000_000) return `${(n / 1000).toFixed(n < 10_000 ? 1 : 0)}K`
  return `${(n / 1_000_000).toFixed(1)}M`
}

export function fmtWait(sec: number): string {
  if (sec <= 0) return ''
  if (sec < 60) return `${sec}초`
  if (sec < 3600) return `${Math.ceil(sec / 60)}분`
  return `${Math.floor(sec / 3600)}시간 ${Math.round((sec % 3600) / 60)}분`
}
