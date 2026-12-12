# spring-review-agent

[![CI](https://github.com/iamheonil/spring-review-agent/actions/workflows/ci.yml/badge.svg)](https://github.com/iamheonil/spring-review-agent/actions/workflows/ci.yml)

Spring 프로젝트의 PR 을 **팀 개발표준 문서 기준으로 1차 리뷰**하는 에이전트입니다.
PR 이 올라오면 바뀐 코드와 관련된 표준 규칙을 찾아(RAG) 위반한 줄을 짚고, 근거 규칙과 함께 PR 코멘트로 남깁니다. **고치거나 머지하는 건 사람이 합니다.**

```mermaid
flowchart LR
  PR[GitHub PR] --> IN{입구}
  IN -->|기본 모드| SPRING[Spring 웹훅]
  IN -->|LangGraph 모드| N8N["n8n<br/>서명 확인·거르기"] --> API["FastAPI<br/>접수 후 바로 202"]
  SPRING --> Q[("작업 큐<br/>PostgreSQL")]
  API --> Q
  Q --> FLOW["Diff → 영향도 → 규칙 검색 (pgvector) → AI 판정 → 근거 확인 → 관련 테스트"]
  FLOW -->|테스트 실패, 원인 못 찾음| WIDE["Diff 를 넓혀 다시 분석<br/>최대 3번"]
  WIDE --> FLOW
  SLACK["Slack /review 명령"] --> Q
  FLOW --> OUT[PR 코멘트 + Slack 알림]
```

- **규칙 세트만 바꾸면 다른 팀 표준으로**: 표준 문서를 Markdown 으로 옮겨 넣으면 그 규칙으로 점검합니다. 샘플로 Spring 규칙 17개가 들어 있습니다.
- **AI 지적을 그대로 믿지 않음**: 검색된 규칙인지, 이번 PR 에서 바뀐 줄인지, 그 줄에 위반 흔적(단서)이 있는지 코드로 다시 보고, 안 맞으면 버립니다.
- **폐쇄망에서도**: 기본은 로컬 모델(Ollama)이라 외부 API 없이 돌아갑니다. 웹 화면에서 Claude / OpenAI / Gemini 로 바꿔 쓸 수 있고, 키는 암호화해서 저장합니다.
- **한도에 걸려도 안 멈춤**: 키 여러 개를 줄 세워 두면 막힌 키를 건너뛰고, 전부 분당 한도면 풀릴 때까지 기다렸다 다시 보냅니다.
- **잘 되는지 숫자로 확인**: 위반을 일부러 넣은 샘플 PR 묶음으로 재현율·정밀도를 재고, 놓친 이유(검색 / 판정 / 실패)까지 리포트에 남깁니다.

## 진행 상황

| 단계 | 내용 | 상태 |
|---|---|---|
| 1 | 웹훅 → 작업 큐 → Diff 분석 + 표준 RAG → 근거 검증 → PR 코멘트 | 완료 |
| 2 | 영향도 분석(JavaParser 호출 관계, Mapper XML), 관련 테스트 실행, 실패 시 재실행·원인 분석 | 완료 |
| 3 | 변경별 모델 라우팅, Slack 알림, 샘플 PR 측정 명령 | 완료 (라우팅 효과는 아직 안 잼) |
| 4 | 웹 화면(React) + 판정 모델 전환(로컬 Ollama / Claude / OpenAI / Gemini), 로그인, API 키 암호화 저장, 예비 키 | 완료 |
| 5 | LangGraph 모드: n8n → FastAPI → PostgreSQL 큐 → LangGraph 워커 → Spring 도구 API, 원인 못 찾으면 Diff 를 넓혀 다시 분석하는 루프 | 완료 (실제 모델로 끝까지 돌린 기록은 아직) |
| 6 | 요즘 Spring 규칙 5개(읽기 전용 트랜잭션, 자기 호출, N+1, RestClient, ProblemDetail), 분당 한도 대기·재시도, 판정 형식 오류 재질문, 측정 리포트에 놓친 이유, CI | 완료 (2026-12) |
| - | 실제 저장소 PR 에 코멘트 남긴 기록 | 아직 |
| - | Slack 에서 리뷰 요청 (`/review owner/repo#12`) | 완료 (2026-12, 서명 확인·허용 저장소. 승인 버튼은 일부러 안 둠) |
| - | Gitea 연동 | 예정 (`ScmClient` 구현 하나 추가) |

## PR 하나가 들어오면

예를 들어 누가 상품 코드로 조회하는 기능을 넣으면서 MyBatis XML 에 `${}` 를 쓴 PR 을 올렸다고 해 봅니다 (`samples/cases-extra/x12`).

```diff
+    <select id="findByCode" resultType="com.example.shop.product.Product">
+        SELECT id, code, name, price, stock
+          FROM products
+         WHERE code = '${code}'
+         LIMIT 1
+    </select>
```

1. **받기**: GitHub 웹훅이 오면 서명을 확인하고 작업 큐(PostgreSQL 테이블)에 넣은 뒤 바로 응답합니다.
2. **Diff 나누기**: 바뀐 파일 2개(`ProductMapper.java`, `ProductMapper.xml`)를 나누고, 경로로 계층(repository, mapper-xml)을 정합니다.
3. **영향도**: XML 의 `findByCode` 를 Mapper 인터페이스 메서드와 잇고, 그걸 부르는 쪽을 거슬러 올라가 영향 경로를 찾습니다.
4. **규칙 찾기 (RAG)**: 바뀐 코드와 비슷한 규칙을 벡터 검색으로 찾습니다. 이 PR 에서는 규칙 10개가 후보로 나왔고, 그중에 `SEC-001 SQL 을 문자열로 이어 붙이지 않는다` 가 있습니다.
5. **판정**: LLM 에게 바뀐 코드와 후보 규칙만 주고 "어느 줄이 어떤 규칙을 어겼나"를 JSON 으로 받습니다.
6. **근거 확인**: LLM 이 낸 지적을 코드로 다시 봅니다. 후보 규칙에 있는 ID 인지, 이번 PR 에서 바뀐 줄인지, 그 줄에 규칙의 단서(`${`)가 실제로 있는지 확인하고, 안 맞으면 버립니다.
7. **관련 테스트**: 바뀐 클래스를 쓰는 테스트만 골라 돌립니다. 실패하면 원인 줄을 짚게 합니다 (켰을 때만).
8. **코멘트**: PR 에 아래 모양의 코멘트를 남기고 Slack 에 요약을 보냅니다. 머지는 사람이 정합니다.

```markdown
## 리뷰 에이전트 점검 결과

표준 위반 **1건** · 관련 테스트 통과

### 표준 점검 (`spring-common`)

| 위치 | 규칙 | 내용 |
|---|---|---|
| `src/main/resources/mapper/ProductMapper.xml:25` | SEC-001 SQL 을 문자열로 이어 붙이지 않는다 | ${code} 로 값을 SQL 에 그대로 넣어 SQL 인젝션 위험이 있어요 |
```

> 코멘트의 틀(제목·표·영향 범위·테스트·꼬리말)은 `ReportFormatter` 가 만드는 그대로이고, "내용" 칸의 문장은 모델이 쓰는 부분이라 예시로 적었습니다.
> 이 케이스에서 Gemini 는 실제로 25번 줄의 SEC-001 을 짚었습니다 ([측정 기록](docs/eval/2026-12-07-4-extra-gemini.md)).

## 동작 방식

```
FETCH_DIFF → IMPACT → RETRIEVE_RULES → JUDGE → VERIFY → RECHECK → TESTS ─(계속 실패)→ FAILURE_ANALYSIS → PUBLISH → NOTIFY
                                                                   └─ 실패한 테스트만 다시 실행 (최대 2회)
```

1. **웹훅 수신** `POST /webhooks/github`
   `X-Hub-Signature-256` HMAC 서명을 검증하고, `pull_request` 의 opened / synchronize / reopened 만 받습니다.
   작업을 큐에 넣고 바로 `202` 를 돌려줍니다. 같은 커밋은 한 번만 등록됩니다.
2. **작업 큐** PostgreSQL 테이블 `review_job`
   워커는 `FOR UPDATE SKIP LOCKED` 로 작업을 꺼내므로 여러 대를 띄워도 같은 작업을 두 번 처리하지 않습니다.
   실패하면 30초부터 두 배씩 늘려 다시 시도하고, 횟수를 다 쓰면 `FAILED` 로 남깁니다.
   10분 넘게 `RUNNING` 인 작업은 워커가 죽은 것으로 보고 다시 꺼냅니다. Kafka나 Redis 없이 DB 하나로 해결했습니다.
3. **단계별 상태 저장** `review_step`
   각 단계 결과를 JSON으로 저장합니다. 예를 들어 코멘트 등록에서 실패하면 다시 돌 때 LLM 판정과 테스트는 다시 하지 않습니다.
4. **Diff 분석** unified diff를 파일별로 나누고 새 파일 기준 줄 번호를 붙입니다. 경로로 계층(controller, service, repository, mapper-xml 등)을 추정합니다.
5. **영향도 분석** PR 의 head 커밋을 받아 JavaParser 로 호출 그래프를 만듭니다.
   필드·파라미터·지역 변수의 선언 타입으로 호출 대상을 찾고, 인터페이스는 구현 클래스로 잇습니다.
   Mapper XML 은 `namespace` + SQL `id` 로 Mapper 인터페이스 메서드와 잇습니다.
   바뀐 메서드에서 부른 쪽으로 거슬러 올라가 `POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount` 같은 경로를 보여 줍니다.
   (타입 추론기 없이 이름 기반이라 오버로드는 합쳐서 봅니다.) 코드를 못 받으면 이 단계만 건너뛰고 리뷰는 계속합니다.
6. **표준 검색 (RAG)** 바뀐 코드로 pgvector에서 비슷한 규칙을 찾고, 그 계층에 적용되지 않는 규칙은 뺍니다.
7. **모델 라우팅 + 판정** 파일마다 모델을 고릅니다. 서비스·Mapper·SQL 이나 40줄 넘게 바뀐 파일은 고성능 모델, 나머지는 가벼운 모델.
   LLM에는 바뀐 코드와 검색된 규칙만 주고 JSON으로 지적을 받습니다. 파일 하나가 실패해도 나머지는 계속합니다.
8. **근거 검증** 규칙 ID가 검색 결과에 있는지, 줄 번호가 실제로 바뀐 줄인지, 규칙에 `단서`(정규식)가 있으면 그 줄에 단서가 보이는지 코드로 확인합니다.
   단서가 없는 규칙의 지적은 LLM 에 그 지적 하나만 따로 다시 물어 거릅니다(RECHECK). 뺀 지적 수는 리포트에 표시합니다.
9. **관련 테스트** 영향받는 클래스를 참조하는 테스트 클래스만 골라 Gradle/Maven 으로 실행하고 JUnit XML 에서 실패를 읽습니다.
   실패하면 실패한 테스트만 최대 2번 다시 돌립니다. 다시 돌려서 통과하면 불안정(flaky) 테스트로 표시하고,
   끝까지 실패하면 실패 내용·호출 경로·바뀐 코드를 고성능 모델에 주고 원인 줄을 짚게 합니다. 이때도 바뀐 줄이 아니면 버립니다.
   PR 코드를 실행하는 일이라 기본은 꺼져 있고(`TESTS_MODE=off`), `docker` 모드는 메모리·CPU·프로세스 수를 제한한 일회용 컨테이너에서 돌립니다.
10. **PR 코멘트·Slack** 같은 PR에 다시 푸시하면 기존 코멘트를 고칩니다. Slack 에는 요약과 PR 링크만 보내고, 머지는 사람이 합니다.

## LangGraph 모드 (n8n → FastAPI → 큐 → LangGraph)

```
GitHub PR ─▶ n8n ─▶ FastAPI ─▶ 큐(PostgreSQL review_job) ─▶ LangGraph 워커(파이썬)
             서명 확인    접수 후        SKIP LOCKED             │ 노드마다 도구 호출
             PR 거르기    바로 202                               ▼
                                                    Spring 도구 API (/internal/tools)
                                                    Diff · 영향도(JavaParser) · 규칙 검색(pgvector)
                                                    · 판정(모델 라우팅) · 근거 확인 · 관련 테스트 · 코멘트
```

기본 모드(Spring 하나로 웹훅 → 큐 → 파이프라인)는 그대로 두고, 같은 일을 이렇게 나눠서도 돌릴 수 있게 했습니다.

| 부품 | 맡은 일 | 왜 따로 두나 |
|---|---|---|
| n8n (`n8n/github-pr-review.json`) | GitHub 웹훅 받기, `X-Hub-Signature-256` 서명 확인, `pull_request` 의 opened / synchronize / reopened / ready_for_review 만 고르고 초안 PR 은 건너뜀, 필요한 값(저장소·PR 번호·커밋)만 FastAPI 로 넘김 | 입구를 코드 없이 늘리려고. Slack·Gitea 같은 다른 입구는 n8n 노드만 붙이면 되고 뒤쪽은 그대로 |
| FastAPI (`agent/review_agent/api.py`) | `POST /reviews` 로 받아 큐에 넣고 바로 202. `X-Ingest-Token` 확인, 저장소·커밋 형식 확인, 같은 커밋은 한 번만 | 리뷰는 몇 분 걸려서 받는 쪽과 처리하는 쪽을 나눔. PR 이 몰려도 접수는 안 막힘 |
| 큐 (`review_job` 테이블) | Spring 과 같은 테이블. 워커가 `FOR UPDATE SKIP LOCKED` 로 꺼내고, 실패하면 30초부터 두 배씩 미뤄 다시 함 | Kafka·Redis 없이 이미 있는 PostgreSQL 로. 화면의 "PR 번호로 리뷰"·"다시 돌리기"도 같은 큐로 들어와 워커가 처리 |
| LangGraph 워커 (`agent/review_agent/graph.py`) | 리뷰 순서와 갈림길을 상태 그래프로 정의하고, 노드마다 Spring 도구 API 를 부름 | 흐름(언제 건너뛰고 언제 되돌아갈지)과 무거운 분석을 나눠서, 흐름을 바꿀 때 자바 코드를 안 건드림 |
| Spring 도구 API (`ToolApiController`) | 단계 하나씩 실행하고 요약만 돌려줌. 결과는 `review_step` 에 저장돼서 같은 단계를 다시 불러도 LLM 을 다시 안 부름 | 자바 코드 분석(JavaParser, Gradle, pgvector, 키 풀·모델 라우팅)은 이미 Spring 에 있음 |

LangGraph 그래프 (코드에서 `get_graph().draw_mermaid()` 로 뽑은 그대로, 점선은 결과를 보고 고르는 갈림길):

```mermaid
graph TD;
  __start__([start]) --> fetch_diff;
  fetch_diff -.->|점검할 파일 있음| impact;
  fetch_diff -.->|없음| publish;
  impact --> retrieve_rules;
  retrieve_rules --> judge;
  judge --> verify;
  verify --> run_tests;
  run_tests -.->|실패| analyze_failure;
  run_tests -.->|통과·불안정·꺼짐| publish;
  analyze_failure -.->|원인 줄 찾음 / 3번 다 씀| publish;
  analyze_failure -.->|못 찾음| reread_diff;
  reread_diff --> analyze_failure;
  publish --> __end__([end]);
```

**실패 루프**: 관련 테스트가 끝까지 실패하면 원인 분석을 하는데, 원인 줄(이번에 바뀐 줄이어야 함)을 못 찾으면 Diff 를 더 넓게 다시 봅니다.
1번째는 바뀐 부분(hunk)만, 2번째는 바뀐 파일 전체(바뀐 줄 표시), 3번째는 거기에 실패한 테스트 코드까지 줍니다.
3번 다 못 찾으면 "모르겠다"는 분석을 그대로 올리고 사람이 봅니다. 회차마다 `FAILURE_ANALYSIS`, `FAILURE_ANALYSIS_2`, `FAILURE_ANALYSIS_3` 으로 저장되고 리포트에 몇 번째 분석인지 표시됩니다.
(기본 모드는 예전처럼 1번만 분석합니다)

**모델 라우팅**은 `judge` 노드가 부르는 Spring 판정 단계 안에서 파일마다 고릅니다 (아래 "동작 방식" 7번). 워커는 어떤 파일을 어떤 등급 모델로 봤는지 상태에 남깁니다.

### 켜는 법

```bash
export WEBHOOK_SECRET=아무-비밀값 INGEST_TOKEN=다른-비밀값 AGENT_TOKEN=또-다른-비밀값
export REVIEW_WORKER_ENABLED=false     # 큐는 LangGraph 워커가 꺼내 가게 Spring 워커를 끈다
export ADMIN_PASSWORD=화면-비밀번호 GITHUB_TOKEN=ghp_...
docker compose --profile server --profile agent up -d --build
```

- n8n 화면: http://localhost:5678 (처음 들어가면 계정을 만듭니다. 워크플로 "GitHub PR → 리뷰 큐" 가 켜진 채로 들어가 있음)
- GitHub 저장소 Settings → Webhooks 에 `http://<서버>:5678/webhook/github-pr`, Content type `application/json`, Secret 은 `WEBHOOK_SECRET`, 이벤트는 Pull requests
- FastAPI 문서: http://localhost:8000/docs
- 진행은 기존 웹 화면(http://localhost:8080)의 리뷰 목록·상세에서 그대로 봅니다

### 확인한 것 / 아직 안 한 것
- Spring 도구 API: 테스트 실패 → 원인 못 찾음 → 범위 넓혀 2번째 분석 → 리포트까지 워커와 같은 순서로 불러 봄 (`ToolApiIntegrationTest`, 실제 PostgreSQL)
- LangGraph 그래프: 가짜 도구로 갈림길 6가지(통과, 파일 없음, 첫 분석에 찾음, 두 번째에 찾음, 끝까지 못 찾음, 불안정) 확인 (`agent/tests/test_graph.py`)
- 큐: 실제 PostgreSQL 에 Spring 의 Flyway 스크립트로 테이블을 만들고, 중복 등록·재시도·측정 작업 제외·워커 4개 동시 꺼내기 확인 (`agent/tests/test_job_queue.py`)
- n8n: 실제 n8n 3.4.4 에 워크플로를 불러와, 서명이 틀린 요청·닫힌 PR·초안 PR 은 버리고 정상 PR 만 FastAPI 를 거쳐 큐에 들어가는 것 확인
- **아직**: 실제 모델·실제 GitHub PR 로 n8n 부터 코멘트까지 한 번에 돌린 기록, 기본 모드와 처리 시간 비교

## Slack 에서 리뷰 요청

웹훅을 걸 수 없는 저장소나, 이미 올라온 PR 을 다시 보고 싶을 때 Slack 에서 직접 리뷰를 겁니다.

```
/review my-org/shop-api#42
/review https://github.com/my-org/shop-api/pull/42
```

1. Slack 앱의 슬래시 명령 `/review` 를 만들고 Request URL 을 `https://<서버>/slack/commands` 로 둡니다.
2. 앱의 Signing Secret 을 `SLACK_SIGNING_SECRET` 에 넣습니다. 요청마다 `X-Slack-Signature` 서명과 타임스탬프(5분 안)를 확인해서, 다른 곳에서 보낸 요청이나 다시 보낸 요청은 401 로 막습니다.
3. 받으면 PR 의 지금 커밋을 GitHub 에서 받아 웹훅과 같은 큐에 넣고, 요청한 사람에게만 "접수했어요"를 답합니다 (Slack 은 3초 안에 답을 받아야 해서 리뷰는 큐에서 따로 돌아갑니다).
4. 끝나면 PR 코멘트가 달리고 `SLACK_WEBHOOK_URL` 채널에 요약이 갑니다.

실제 Slack 워크스페이스에 앱을 만들어 돌려 본 기록은 아직 없고, Slack 문서의 서명 예시 값과 통합 테스트로 확인했습니다.

승인·머지 버튼은 일부러 두지 않았습니다. AI 지적은 놓치거나 잘못 짚는 경우가 있어서(측정에서도 나옴), 지적을 보고 고치거나 머지하는 건 사람이 PR 에서 합니다.

## 웹 화면

`docker compose --profile server up -d --build` 로 띄우고 http://localhost:8080 에 들어가 `admin` / `ADMIN_PASSWORD` 로 로그인합니다.
(`ADMIN_PASSWORD` 를 비워 두면 서버 로그에 임시 비밀번호가 찍힙니다.)

| 화면 | 하는 일 |
|---|---|
| 대시보드 | 리뷰 수·지적 수·평균 처리 시간, 최근 14일 리뷰 수, 자주 걸린 규칙, 최근 정확도 측정, **AI 키 상태**(키별 오늘 호출·한도 걸림·토큰) |
| 리뷰 | 목록(상태·저장소로 거르기), **PR 번호로 직접 리뷰** (웹훅 없이), 상세에서 단계 진행·지적과 해당 코드·뺀 지적·PR 코멘트 원문·영향 경로·테스트 결과, 다시 돌리기 |
| 정확도 측정 | 샘플 PR 묶음을 지금 모델로 돌리고 진행률 표시, 회차별 재현율·정밀도 그래프로 모델끼리 비교. 명령줄 측정도 같이 기록됨 |
| 규칙 | 규칙 세트·색인 수, 규칙마다 적용 계층·출처·단서 |
| 설정 | 판정 모델 고르기(로컬 Ollama / Claude / OpenAI / Google AI Studio), API 키, 모델 이름, 라우팅(가벼운/고성능), **연결 테스트**, **예비 키** 추가·순서·켜고 끄기 |

![설정 화면](docs/screenshots/settings.png)
![리뷰 상세](docs/screenshots/review-detail.png)

> 캡처는 화면 확인용 데모 데이터(가짜 모델 응답)로 찍었습니다. 정확도 수치는 아래 "참고: 테스트 결과"만 실제 값입니다.

판정 모델 설정은 이렇게 동작합니다.
- 처음 값은 환경 변수(`AI_PROVIDER`, `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `GEMINI_API_KEY` …)에서 오고, 화면에서 저장하면 DB(`app_setting`) 값이 우선합니다.
- API 키는 AES-256-GCM 으로 암호화해서 저장하고, 화면·API 응답에는 앞뒤 4자리만 보냅니다. 암호화 키는 `APP_SECRET_KEY`, 없으면 `data/secret.key` 를 만들어 씁니다(DB 와 따로 보관).
- 저장하면 다음 호출부터 새 모델을 씁니다(재시작 없음). 최신 Claude 모델은 `temperature` 를 받지 않아 보내지 않고, OpenAI 는 Responses API, Gemini 는 AI Studio API 키 방식(`generateContent`, Vertex AI 아님)으로 부릅니다.
- 클라우드를 고르면 바뀐 코드 일부와 검색된 규칙이 그 회사 API 로 나갑니다. 화면에도 이 안내를 띄웁니다.
- 관리자 로그인은 같은 주소에서 10분 안에 5번 틀리면 10분 동안 막습니다(맞는 비밀번호도, 429 + `Retry-After`).
- 화면과 `/api/**` 는 로그인(세션 + CSRF)이 필요하고, 웹훅은 로그인 대신 HMAC 서명으로 확인합니다. `WEBHOOK_SECRET` 이 없으면 웹훅만 꺼지고 화면은 그대로 씁니다.

### 예비 키 (여러 키 묶어 쓰기)

![예비 키](docs/screenshots/key-pool.png)

설정 화면 위쪽 카드가 기본 키이고, 아래 "예비 키"에 키를 더 넣으면 한 줄로 세워 씁니다.
- **언제 넘어가나**: 429(분당 한도), 크레딧·하루 한도 소진, 인증 실패(401/403), 서버 장애·연결 실패. 막힌 키는 잠시 쉬게 하고(분당 한도 60초, `retry-after` 가 오면 그만큼, 크레딧 소진 1시간, 인증 실패 6시간, 장애 30초) 같은 요청을 다음 키로 바로 다시 보냅니다. 화면의 "바로 다시 쓰기"로 쉬는 키를 바로 풀 수 있습니다.
- **안 넘어가는 경우**: 요청 자체가 잘못된 400(프롬프트가 너무 김 등)이나 응답 JSON 이 깨진 경우는 다른 키로 보내도 같아서 그대로 실패시킵니다.
- **순서**: "순서대로"는 기본 키를 먼저 쓰고 막히면 우선순위(작을수록 먼저) 순서로 넘어갑니다. "돌아가며 나눠 쓰기"는 호출마다 다음 키로 돌려서 키마다 따로인 한도를 고르게 씁니다. 다만 회사가 다른 키가 섞이면 파일마다 다른 모델이 판정할 수 있습니다.
- **모델**: 다른 회사 키로 넘어가면 그 키에 정한 모델(비우면 위쪽 카드의 그 회사 모델)로 보냅니다. Claude 모델 이름을 Gemini 에 보내지 않습니다. 같은 회사 키이고 모델을 비워 두면 라우팅(가벼운/고성능) 모델도 이어받습니다.
- **기록**: 키별 하루 호출·실패·한도 걸림·입력/출력 토큰을 `ai_key_usage` 에 남겨 대시보드에 보여 줍니다. 정확도 측정 중에 예비 키로 넘어갔으면 측정 기록의 모델 칸에 "실제로 답한 키"를 같이 적습니다(모델 칸만 보고 오해하지 않게). 명령줄 측정(eval 프로필)은 결과를 다시 내기 쉽게 기본 키 하나만 씁니다.
- **용도**: 본인이 가진 키(개인 키, 회사 키, 다른 회사 AI 키)를 묶는 기능입니다. 같은 회사의 무료 계정을 여러 개 만들어 한도를 피하는 건 대부분 이용 약관 위반이라 그런 용도로 만들지 않았습니다.

화면 개발: `cd web && npm ci && npm run dev` (http://localhost:5173, API 는 8080 으로 넘김). `npm run build` 하면 Gradle 빌드가 결과를 jar 에 넣습니다.

## 규칙 세트

`rulesets/<이름>/` 폴더 하나가 규칙 세트 하나입니다. `rulesets/spring-common` 은 일반적인 Spring 관례를 정리한 **샘플** 17개입니다.

- 기본기 12개: 계층 책임(CTRL-001~003, SVC-001), 생성자 주입(DI-001), SQL·보안(SEC-001~002, SQL-001~002), 예외·로그(ERR-001~002, LOG-001)
- 요즘 Spring(Boot 3~4) 5개 (2026-12-07 추가): 조회 메서드 읽기 전용 트랜잭션(TX-001), 같은 클래스 안 트랜잭션 메서드 호출(TX-002), 반복문 안 조회 N+1(PERF-001), RestTemplate 대신 RestClient(HTTP-001, Spring Framework 7.1 에서 RestTemplate deprecated), 에러 응답은 ProblemDetail(ERR-003)

`System.out`·`SELECT *`·필드 주입처럼 정적 분석 도구(Sonar, PMD)로도 잡히는 규칙이 있는 반면, 컨트롤러에 로직이 들어갔는지, 트랜잭션이 프록시를 안 거치는지, 반복문 안에서 쿼리가 나가는지처럼 **코드의 뜻을 봐야 하는 규칙**은 도구로 잡기 어렵습니다. 이 에이전트가 쓸모 있는 쪽은 뒤쪽입니다.

```markdown
## SEC-001 SQL 을 문자열로 이어 붙이지 않는다
- 적용: repository, service, mapper-xml
- 출처: 우리팀 개발표준 v2.1 4.1절

사용자 입력을 SQL 문자열에 + 로 붙이면 SQL 인젝션이 생긴다. MyBatis 에서는 #{} 를 쓴다.
```

- `적용`: `controller`, `service`, `repository`, `mapper-xml`, `dto`, `config`, `component`(그 밖의 Java 클래스), `test`, `java`(Java 파일 전체), `all`
- `출처`: 리포트에 근거로 표시됩니다. 없으면 파일 이름을 씁니다.
- 시작할 때 규칙을 임베딩하는데, 내용이 바뀐 규칙만 다시 임베딩하고 지워진 규칙은 뺍니다.

저장소마다 다른 규칙 세트를 쓰려면:

```yaml
review:
  default-ruleset: spring-common
  repositories:
    my-org/billing-api: billing-standard
```

## 실행

**처음이면 [내 PC에서 Docker로 돌려 보기](docs/local-setup.md) 를 따라 하세요.** (Windows/Mac, JDK 설치 없이)

```bash
docker compose up -d                                   # DB + 로컬 모델(Ollama)
docker compose exec ollama ollama pull bge-m3
docker compose exec ollama ollama pull qwen2.5-coder:7b
docker compose run --rm --build eval                   # 샘플 PR 로 돌려 보기 → eval-results/

export ADMIN_PASSWORD=화면-비밀번호 GITHUB_TOKEN=ghp_...  # 화면 로그인, PR 조회·코멘트 권한
export WEBHOOK_SECRET=아무-비밀값                       # GitHub 웹훅을 받을 때만
docker compose --profile server up -d --build          # 웹 화면 + 에이전트 서버 → http://localhost:8080

# 측정을 클라우드 모델로 (화면의 "정확도 측정" 탭에서도 가능)
AI_PROVIDER=anthropic ANTHROPIC_API_KEY=sk-ant-... docker compose run --rm eval
```

GitHub 저장소 Settings → Webhooks 에 `http://<서버>:8080/webhooks/github`, Content type `application/json`,
Secret 은 `WEBHOOK_SECRET` 과 같은 값, 이벤트는 Pull requests 로 등록합니다.

| 설정 | 기본값 | 설명 |
|---|---|---|
| `AI_PROVIDER` | `ollama` | 판정 모델 처음 기본값: `ollama` / `anthropic` / `openai` / `gemini` (화면에서 바꾸면 화면 값 우선) |
| `CHAT_MODEL` | `qwen2.5-coder:7b` | Ollama 판정 모델 |
| `ANTHROPIC_API_KEY` / `ANTHROPIC_MODEL` | (비어 있음) / `claude-opus-5-5` | Claude 로 판정할 때 |
| `OPENAI_API_KEY` / `OPENAI_MODEL` | (비어 있음) / `gpt-6.2-sol` | OpenAI 로 판정할 때 |
| `GEMINI_API_KEY` / `GEMINI_MODEL` | (비어 있음) / `gemini-3.8-flash` | Google AI Studio(Gemini) 로 판정할 때. 키는 aistudio.google.com 에서 발급 |
| `ADMIN_PASSWORD` | (비어 있음) | 화면 로그인 비밀번호 (`ADMIN_USERNAME` 기본 `admin`). 비우면 시작할 때 임시 비밀번호를 로그에 찍음 |
| `APP_SECRET_KEY` | (비어 있음) | 화면에서 넣은 API 키 암호화용. 비우면 `DATA_DIR/secret.key` 생성 |
| `EMBEDDING_MODEL` / `EMBEDDING_DIMENSIONS` | `bge-m3` / `1024` | 임베딩 모델과 차원 (모델을 바꾸면 차원도 맞춰야 함) |
| `GITHUB_API_URL` | `https://api.github.com` | GitHub Enterprise 면 `https://<호스트>/api/v3` |
| `LIGHT_MODEL` / `HEAVY_MODEL` | (비어 있음) | 둘 다 정하면 파일마다 모델을 골라 씀 (예: `qwen2.5-coder:3b` / `qwen2.5-coder:14b`) |
| `TESTS_MODE` | `off` | `off` / `process`(이 서버에서 실행, 믿을 수 있는 저장소만) / `docker`(일회용 컨테이너) |
| `SLACK_WEBHOOK_URL` | (비어 있음) | Slack Incoming Webhook 주소 (리뷰 끝 알림) |
| `SLACK_SIGNING_SECRET` | (비어 있음) | Slack 앱 Signing Secret. 있으면 `/review` 명령을 받음 (아래 "Slack 에서 리뷰 요청") |
| `SLACK_ALLOWED_REPOS` | (비어 있음) | Slack 에서 리뷰를 걸 수 있는 저장소, 쉼표로 구분 (예: `my-org/api,my-org/web`). 비우면 토큰으로 볼 수 있는 전부 |
| `GITHUB_CLONE_URL` | `https://github.com` | 영향도 분석·테스트용으로 코드를 받을 주소 |

## 참고: 테스트 결과

이 프로젝트의 목표는 "어떤 모델이 제일 낫나"를 가리는 게 아니라, **리뷰 프로그램이 위 흐름대로 동작한다**는 걸 보여 주는 것입니다.
아래는 샘플 앱(`samples/demo-app`, Spring Boot + MyBatis 쇼핑몰)에 위반·버그를 일부러 넣은 PR 묶음으로 돌려 본 결과이고, 모델을 바꿔 끼워 본 참고 기록입니다.

| 판정 모델 | 실행 환경 | 케이스 묶음 | 맞힘 / 정답 | 잘못된 지적 | 파일당 시간 | 원본 |
|---|---|---|---|---|---|---|
| `qwen2.5-coder:7b` (로컬 Ollama) | 노트북 CPU, GPU 없음 | `cases-holdout` 12개 (고칠 때 안 본 케이스) | 4 / 9 | 7 | 96초 | [기록](docs/eval/2026-12-07-3-holdout.md) |
| `gemini-3.6-flash` (Google AI Studio) | 클라우드 API | `cases-extra` 20개 | 15 / 17 | 1 | 7초 | [기록](docs/eval/2026-12-07-4-extra-gemini.md) |

- 두 줄은 케이스 묶음이 달라서 모델끼리 바로 비교하는 표는 아닙니다. 같은 묶음으로 잰 결과가 생기면 여기에 더합니다.
- 버그를 넣은 케이스(쿠폰 할인 상한)에서는 관련 테스트만 골라 돌려 실패를 잡고, 원인 줄까지 짚었습니다 (로컬 모델, 테스트 실행 켬).
- 케이스 묶음 설명, 회차별 기록, 처음 만든 10개 케이스를 보고 고쳤더니 처음 보는 케이스에서 숫자가 떨어진 이야기(과적합 확인)는 [docs/eval](docs/eval/README.md) 에 있습니다.

직접 재 보려면: `docker compose run --rm --build eval` (기본 묶음), `-e EVAL_CASES_DIR=samples/cases-holdout` 처럼 묶음을 고릅니다. 화면의 "정확도 측정" 탭에서도 됩니다. 순서는 [docs/local-setup.md](docs/local-setup.md).

## 테스트

푸시마다 GitHub Actions 가 세 가지를 돌립니다 (`.github/workflows/ci.yml`): Spring 테스트(Testcontainers), LangGraph 워커 pytest(실제 PostgreSQL), 웹 화면 타입 검사·빌드.
모델은 부르지 않습니다(가짜 모델·가짜 API 서버).

```bash
./gradlew test
```

- 단위 테스트: diff 파싱, 웹훅 서명(GitHub 문서 예시 값), 규칙 파싱, 근거 검증, 리포트, 모델 라우팅,
  샘플 앱으로 호출 그래프·영향 경로 확인, 관련 테스트 찾기, JUnit XML 실패 읽기
- 통합 테스트(Testcontainers, `pgvector/pgvector:pg17`): 웹훅 → 큐 → 파이프라인 → 코멘트,
  실패 후 끝난 단계 건너뛰기, 테스트 계속 실패 → 실패한 것만 재실행 → 원인 분석, 재실행 통과 → 불안정 테스트 표시,
  코드를 못 받아도 표준 점검은 올리기, 재시도 소진 시 `FAILED`, 워커 4개가 작업 40개를 동시에 꺼낼 때 중복 없음,
  측정 명령이 케이스 10개를 끝까지 돌리는지,
  화면 API(로그인·CSRF, API 키 암호화 저장과 가림, PR 번호로 리뷰 → 목록·상세·다시 돌리기, 대시보드 집계, 규칙, 예비 키 추가·끄기·삭제와 사용량).
- 예비 키: 가짜 Claude/Gemini 서버가 키에 따라 429·400·200 을 돌려주게 해서, 429 면 다음 키로 넘어가고 다음 호출부터 쉬는 키를 건너뛰는지,
  400 은 넘어가지 않는지, 모든 키가 막히면 키별 원인을 모아 알려 주는지, 돌아가며 쓰기, 다른 회사 키로 넘어갈 때 그 회사 모델로 보내는지 확인합니다.
- Claude / OpenAI / Gemini 연결: 가짜 HTTP 서버를 띄워 설정한 키·주소·모델로 Messages API / Responses API / generateContent 요청이 나가는지,
  Claude 요청에 `temperature` 가 없는지 확인합니다. (실제 API 호출 결과는 아직 측정하지 않았습니다)
  LLM·GitHub 만 대역으로 바꾸고 DB·벡터 검색·git apply 는 실제로 돌아갑니다. Docker 가 필요합니다.
- `./gradlew test --tests '*EvalRunnerIntegrationTest' -Deval.real-tests=true` 는 샘플 앱의 테스트를 Gradle 로 실제 실행합니다.
- 로그인 제한: 5번 틀리면 맞는 비밀번호도 429, 시간이 지나면 풀림, 성공하면 다시 셈 (`LoginThrottleTest`, `WebApiIntegrationTest`).
- Slack 명령: Slack 문서 예시 값으로 서명 확인, 5분 넘은 요청·원문 바뀐 요청 거절, PR 표기 여러 모양 읽기, 허용 안 된 저장소는 큐에 안 넣기 (`SlackSignatureVerifierTest`, `PrReferenceTest`, `WebApiIntegrationTest`).
- 판정 응답: 앞뒤에 설명이 붙은 JSON 도 읽는지, 형식이 틀리면 형식을 다시 알려 주고 한 번 더 묻는지 (`LlmStandardsJudgeTest`).
- 키 한도: 모든 키가 분당 한도면 풀릴 때까지 기다렸다 다시 보내는지, 정해진 횟수 뒤 포기하는지 (`KeyPoolTest`, 실제로 기다리지 않게 바꿔 끼움).
- 측정 채점: 놓친 이유를 검색 안 됨 / AI 안 짚음 / 판정 실패로 나누는지 (`MissReasonTest`).
- 측정 케이스 묶음(`CaseSetsTest`): 다섯 묶음 모두 정답 줄이 실제로 추가된 줄에 있는지, 파일 수가 상한(30개) 안인지 (모델 없이).
- 도구 API(`ToolApiIntegrationTest`): 토큰 확인, 순서가 틀린 호출은 409, 원인 못 찾음 → 범위 넓혀 다시 분석 → 리포트, 같은 단계를 다시 불러도 LLM 을 다시 안 부르는지.

파이썬(LangGraph 워커·FastAPI):

```bash
cd agent && pip install -r requirements-dev.txt
pytest tests -q                                  # 그래프 갈림길·루프, FastAPI, 도구 호출 모양, 워커
docker run -d --rm -p 5434:5432 -e POSTGRES_PASSWORD=t pgvector/pgvector:pg17
TEST_DATABASE_URL=postgresql://postgres:t@localhost:5434/postgres pytest tests -q   # 큐까지
```

## 기술

Java 21 · Spring Boot 4.2 · Spring AI 2.1 (Ollama · Anthropic · OpenAI · Google GenAI) · Spring Security · PostgreSQL + pgvector · Flyway · JavaParser · Testcontainers · React 19 + TypeScript + Vite · Recharts
LangGraph 모드: Python 3.12 · LangGraph 1.2 · FastAPI · psycopg 3 · n8n 3.4
