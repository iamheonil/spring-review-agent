import { Fragment, useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, ApiError, FileDiff, Finding, fmtDuration, fmtTime, PROVIDER_LABEL, ReviewDetail } from '../api'
import { Markdown, StatusBadge } from './common'

const STEPS: [string, string][] = [
  ['FETCH_DIFF', 'Diff'], ['IMPACT', '영향도'], ['RETRIEVE_RULES', '규칙 검색'], ['JUDGE', 'AI 판정'],
  ['VERIFY', '근거 확인'], ['RECHECK', 'AI 재확인'], ['BUGS', '버그 점검'], ['TESTS', '관련 테스트'], ['FAILURE_ANALYSIS', '실패 원인'],
  ['PUBLISH', 'PR 코멘트'], ['NOTIFY', 'Slack'],
]

type Tab = 'findings' | 'report' | 'impact' | 'tests' | 'diff'

export default function ReviewDetailPage() {
  const { id } = useParams()
  const [data, setData] = useState<ReviewDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [tab, setTab] = useState<Tab>('findings')
  const [busy, setBusy] = useState(false)

  const load = useCallback(() => {
    api<ReviewDetail>(`/api/reviews/${id}`).then(setData).catch((e) => setError(e.message))
  }, [id])

  useEffect(() => {
    load()
    const t = setInterval(() => { if (data?.job.status === 'QUEUED' || data?.job.status === 'RUNNING') load() }, 3000)
    return () => clearInterval(t)
  }, [load, data?.job.status])

  const rerun = async () => {
    if (!confirm('저장된 단계 결과를 지우고 처음부터 다시 리뷰합니다. 지금 설정된 AI 모델로 돌고, PR 코멘트도 새 결과로 바뀝니다.')) return
    setBusy(true)
    try {
      await api(`/api/reviews/${id}/rerun`, { method: 'POST' })
      load()
    } catch (e) {
      alert(e instanceof ApiError ? e.message : '실패')
    } finally {
      setBusy(false)
    }
  }

  if (error) return <div className="alert error">{error}</div>
  if (!data) return <div className="empty">불러오는 중…</div>
  const { job, steps } = data
  const verified = steps.RECHECK ?? steps.VERIFY
  const kept = [...(steps.BUGS?.kept ?? []), ...(verified?.kept ?? [])]
  const dropped = [...(verified?.dropped ?? []), ...(steps.BUGS?.dropped ?? [])]
  const proposed = (steps.JUDGE?.findings.length ?? 0) + (steps.BUGS ? steps.BUGS.kept.length + steps.BUGS.dropped.length : 0)
  const failedFiles = [...new Set([...(steps.JUDGE?.failedFiles ?? []), ...(steps.BUGS?.failedFiles ?? [])])]
  const files = steps.FETCH_DIFF?.files ?? []

  return (
    <div className="stack">
      <div className="page-head">
        <div>
          <div className="small"><Link to="/reviews">← 리뷰 목록</Link></div>
          <h1 style={{ marginTop: 6 }}>{job.repository} #{job.prNumber}</h1>
          <p className="row" style={{ gap: 8 }}>
            <StatusBadge status={job.status} />
            <span className="mono">{job.headSha.slice(0, 10)}</span>
            <span>· {job.aiProvider ? PROVIDER_LABEL[job.aiProvider] : '-'} {job.aiModel}</span>
            <span>· {fmtTime(job.createdAt)}</span>
            <span>· {fmtDuration(job.durationMs)}</span>
          </p>
        </div>
        <div className="row">
          {job.commentUrl && job.commentUrl.startsWith('http') && <a className="btn" href={job.commentUrl} target="_blank" rel="noreferrer">PR 코멘트 보기</a>}
          <button className="btn" onClick={rerun} disabled={busy || job.status === 'RUNNING'}>다시 돌리기</button>
        </div>
      </div>

      {job.status === 'SUPERSEDED' && <div className="alert"><b>리뷰하는 사이 새 커밋이 올라와서 멈췄어요.</b> 새 커밋은 따로 리뷰됩니다. {job.lastError}</div>}
      {job.lastError && job.status !== 'DONE' && job.status !== 'SUPERSEDED' && <div className="alert error"><b>마지막 오류</b> ({job.attempts}회 시도): {job.lastError}</div>}

      <div className="card">
        <h3>진행 단계</h3>
        <div className="pipeline">
          {STEPS.filter(([k]) => k !== 'FAILURE_ANALYSIS' || steps.FAILURE_ANALYSIS).filter(([k]) => k !== 'NOTIFY' || steps.NOTIFY).map(([key, label]) => (
            <span key={key} className={`step ${key in steps ? 'done' : ''}`}>{label}</span>
          ))}
        </div>
      </div>

      <div className="grid grid-4">
        <div className="card"><div className="stat-label">남긴 지적</div><div className="stat-value">{kept.length}</div><div className="stat-sub">AI 가 낸 지적 {proposed}건 중</div></div>
        <div className="card"><div className="stat-label">뺀 지적</div><div className="stat-value">{dropped.length}</div><div className="stat-sub">근거 규칙·줄이 안 맞거나 재확인 탈락</div></div>
        <div className="card"><div className="stat-label">점검한 파일</div><div className="stat-value">{files.length}</div><div className="stat-sub">건너뜀 {steps.FETCH_DIFF?.skippedFiles.length ?? 0}</div></div>
        <div className="card"><div className="stat-label">관련 테스트</div><div className="stat-value" style={{ fontSize: 20 }}>{steps.TESTS?.status ?? '-'}</div><div className="stat-sub">{steps.TESTS?.testClasses.length ?? 0}개 클래스</div></div>
      </div>

      <div className="card">
        <div className="tabs">
          {([['findings', `지적 ${kept.length}`], ['report', 'PR 코멘트'], ['impact', '영향도'], ['tests', '테스트'], ['diff', '변경 코드']] as [Tab, string][]).map(([k, l]) => (
            <button key={k} className={tab === k ? 'active' : ''} onClick={() => setTab(k)}>{l}</button>
          ))}
        </div>
        {tab === 'findings' && <FindingsTab kept={kept} dropped={dropped} files={files} titles={{ ...data.ruleTitles, BUG: '버그 의심' }} failed={failedFiles} routes={steps.JUDGE?.routes ?? {}} />}
        {tab === 'report' && (steps.PUBLISH?.report ? <Markdown text={steps.PUBLISH.report} /> : <div className="empty">아직 리포트가 없습니다{steps.PUBLISH ? ' (이전 버전에서 만든 리뷰는 원문을 저장하지 않았습니다)' : ''}</div>)}
        {tab === 'impact' && <ImpactTab data={data} />}
        {tab === 'tests' && <TestsTab data={data} />}
        {tab === 'diff' && (files.length === 0 ? <div className="empty">아직 diff 를 받지 않았습니다</div> : files.map((f) => <DiffView key={f.path} file={f} hits={new Set()} />))}
      </div>
    </div>
  )
}

function FindingsTab({ kept, dropped, files, titles, failed, routes }: { kept: Finding[]; dropped: Finding[]; files: FileDiff[]; titles: Record<string, string>; failed: string[]; routes: Record<string, string> }) {
  const byPath = new Map(files.map((f) => [f.path, f]))
  return (
    <div className="stack">
      {failed.length > 0 && <div className="alert warn">판정 실패 파일 {failed.length}개 (모델 응답을 읽지 못함): {failed.join(', ')}</div>}
      {kept.length === 0 ? <div className="empty">규칙 위반을 찾지 못했습니다</div> : kept.map((f, i) => (
        <div className="finding" key={i}>
          <div className="row"><span className="badge bad">{f.ruleId}</span><b>{titles[f.ruleId] ?? ''}</b><span className="spacer" /><span className="where">{f.path}:{f.line}</span>{routes[f.path] && routes[f.path] !== 'DEFAULT' && <span className="badge plain">{routes[f.path] === 'HEAVY' ? '고성능 모델' : '가벼운 모델'}</span>}</div>
          <p style={{ margin: '8px 0 4px' }}>{f.message}</p>
          {f.suggestion && <p className="muted small" style={{ margin: 0 }}>제안: {f.suggestion}</p>}
          {byPath.get(f.path) && <div style={{ marginTop: 8 }}><DiffView file={byPath.get(f.path)!} hits={new Set([f.line])} around={f.line} /></div>}
        </div>
      ))}
      {dropped.length > 0 && (
        <details>
          <summary>뺀 지적 {dropped.length}건 (근거 규칙이 검색 결과에 없음 / 바뀌지 않은 줄 / 재확인에서 탈락)</summary>
          <div style={{ marginTop: 10 }}>
            {dropped.map((f, i) => (
              <div className="finding dropped" key={i}>
                <div className="row"><span className="badge plain">{f.ruleId}</span><span className="where">{f.path}:{f.line}</span></div>
                <p className="small" style={{ margin: '6px 0 0' }}>{f.message}</p>
              </div>
            ))}
          </div>
        </details>
      )}
    </div>
  )
}

function DiffView({ file, hits, around }: { file: FileDiff; hits: Set<number>; around?: number }) {
  const lines = around === undefined ? file.lines : file.lines.filter((l) => Math.abs(l.lineNumber - around) <= 3)
  return (
    <div style={{ marginBottom: around === undefined ? 14 : 0 }}>
      {around === undefined && <div className="row small" style={{ marginBottom: 6 }}><b className="mono">{file.path}</b><span className="badge plain">{file.layer}</span></div>}
      <div className="code">
        {lines.map((l, i) => (
          <div key={i} className={`ln ${hits.has(l.lineNumber) ? 'hit' : l.added ? 'add' : ''}`}>
            <span className="no">{l.lineNumber}</span><span>{l.added ? '+ ' : '  '}{l.content}</span>
          </div>
        ))}
      </div>
    </div>
  )
}

function ImpactTab({ data }: { data: ReviewDetail }) {
  const impact = data.steps.IMPACT
  const rules = data.steps.RETRIEVE_RULES?.byPath ?? {}
  if (!impact) return <div className="empty">아직 영향도 분석 전입니다</div>
  return (
    <div className="stack">
      {impact.error && <div className="alert warn">영향도 분석을 하지 못했습니다: {impact.error}</div>}
      <div>
        <h3>바뀐 메서드 → 이 메서드를 부르는 API</h3>
        {impact.result.paths.length === 0 ? <div className="muted small">찾은 호출 경로가 없습니다</div> : (
          <ul className="mono" style={{ margin: 0, paddingLeft: 18 }}>{impact.result.paths.map((p) => <li key={p}>{p}</li>)}</ul>
        )}
      </div>
      <div>
        <h3>파일마다 검색된 규칙</h3>
        <dl className="kv">
          {Object.entries(rules).map(([path, rs]) => (
            <Fragment key={path}><dt className="mono small">{path.split('/').pop()}</dt><dd>{rs.length === 0 ? <span className="muted">없음 (테스트 코드는 건너뜀)</span> : rs.map((r) => r.id).join(', ')}</dd></Fragment>
          ))}
        </dl>
      </div>
    </div>
  )
}

function TestsTab({ data }: { data: ReviewDetail }) {
  const t = data.steps.TESTS
  const fa = data.steps.FAILURE_ANALYSIS
  if (!t) return <div className="empty">아직 테스트 단계 전입니다</div>
  return (
    <div className="stack">
      <div className="row"><b>결과</b><span className={`badge ${t.status === 'PASSED' ? 'ok' : t.status === 'FAILED' ? 'bad' : 'plain'}`}>{t.status}</span>{t.note && <span className="muted small">{t.note}</span>}</div>
      {t.testClasses.length > 0 && <div className="small">관련 테스트: <span className="mono">{t.testClasses.join(', ')}</span></div>}
      {t.flaky.length > 0 && <div className="alert warn">다시 돌렸더니 통과한 불안정한 테스트: {t.flaky.join(', ')}</div>}
      {t.runs.map((r, i) => (
        <div key={i} className="finding">
          <div className="row"><b>{i === 0 ? '전체 관련 테스트' : `실패한 것만 다시 실행 ${i}회차`}</b><span className={`badge ${r.passed ? 'ok' : 'bad'}`}>{r.passed ? '통과' : '실패'}</span></div>
          {r.failures.length > 0 && <ul className="small mono" style={{ margin: '8px 0 0', paddingLeft: 18 }}>{r.failures.map((f) => <li key={f}>{f}</li>)}</ul>}
        </div>
      ))}
      {fa && (
        <div className="finding">
          <h3>AI 실패 원인 분석</h3>
          <p style={{ margin: '0 0 8px' }}>{fa.summary}</p>
          {fa.suspects.map((s, i) => <div key={i} className="small"><span className="mono">{s.path}:{s.line}</span> — {s.reason}</div>)}
        </div>
      )}
    </div>
  )
}
