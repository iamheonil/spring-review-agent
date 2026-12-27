# 동작 자세히

처음 보는 분은 [README](../README.md) 부터 읽어 주세요. 여기는 단계별로 무엇을 확인하는지, LangGraph 모드·Slack·웹 화면을 자세히 적은 곳입니다.

## 동작 방식

```
FETCH_DIFF → IMPACT → RETRIEVE_RULES → JUDGE → VERIFY → RECHECK → BUGS → TESTS ─(계속 실패)→ FAILURE_ANALYSIS → PUBLISH → NOTIFY
                                                                          └─ 실패한 테스트만 다시 실행 (최대 2회)
```

1. **웹훅 수신** `POST /webhooks/github`
   `X-Hub-Signature-256` HMAC 서명을 검증하고, `pull_request` 의 opened / synchronize / reopened / ready_for_review 만 받습니다.
   초안(draft) PR 은 건너뛰고 "리뷰 준비 완료"로 바뀔 때 리뷰합니다 (n8n 입구와 같은 기준).
   작업을 큐에 넣고 바로 `202` 를 돌려줍니다. 같은 커밋은 한 번만 등록됩니다.
2. **작업 큐** PostgreSQL 테이블 `review_job`
   워커는 `FOR UPDATE SKIP LOCKED` 로 작업을 꺼내므로 여러 대를 띄워도 같은 작업을 두 번 처리하지 않습니다.
   실패하면 30초부터 두 배씩 늘려 다시 시도하고, 횟수를 다 쓰면 `FAILED` 로 남깁니다.
   리뷰하는 동안 워커는 1분마다 "아직 일하는 중"(heartbeat)을 남기고, 이게 10분 넘게 끊긴 작업만 워커가 죽은 것으로 보고 다시 꺼냅니다.
   로컬 모델은 파일당 1~2분이라 리뷰가 10분을 쉽게 넘기는데, 그래도 두 번 돌지 않습니다.
   상태를 바꿀 때는 "꺼낼 때의 시도 횟수"가 그대로인지 확인해서, 다른 워커가 다시 꺼낸 작업의 늦은 결과는 반영하지 않습니다.
   Kafka나 Redis 없이 DB 하나로 해결했습니다.
   **리뷰하는 사이 새 커밋이 올라오면** 시작할 때와 코멘트를 올리기 직전에 PR 의 지금 커밋을 확인해서, 다르면 그 작업은 `SUPERSEDED`(새 커밋으로 대체)로 멈춥니다.
   그대로 두면 늦게 끝난 옛 커밋의 결과가 새 커밋의 리뷰 코멘트를 덮어씁니다. 새 커밋은 웹훅으로 따로 들어온 작업이 리뷰합니다.
3. **단계별 상태 저장** `review_step`
   각 단계 결과를 JSON으로 저장합니다. 예를 들어 코멘트 등록에서 실패하면 다시 돌 때 LLM 판정과 테스트는 다시 하지 않습니다.
4. **Diff 분석** 리뷰할 커밋 기준의 변경(`compare/{base}...{head}`)을 받습니다. PR 번호로 받으면 "지금" 상태가 와서, 그사이 새 커밋이 올라오면 받아 둔 코드와 줄 번호가 어긋나기 때문입니다.
   GitHub 이 너무 큰 diff 를 거절하면(406) 파일별 patch 를 받아 이어 붙입니다. unified diff를 파일별로 나누고 새 파일 기준 줄 번호를 붙입니다. 경로로 계층(controller, service, repository, mapper-xml 등)을 추정합니다.
5. **영향도 분석** PR 의 head 커밋을 받아 JavaParser 로 호출 그래프를 만듭니다.
   필드·파라미터·지역 변수의 선언 타입으로 호출 대상을 찾고, 인터페이스는 구현 클래스로 잇습니다.
   Mapper XML 은 `namespace` + SQL `id` 로 Mapper 인터페이스 메서드와 잇습니다.
   바뀐 메서드에서 부른 쪽으로 거슬러 올라가 `POST /orders → OrderController#create → OrderServiceImpl#create → PriceCalculator#total → PriceCalculator#discount` 같은 경로를 보여 줍니다.
   (타입 추론기 없이 이름 기반이라 오버로드는 합쳐서 봅니다.) 코드를 못 받으면 이 단계만 건너뛰고 리뷰는 계속합니다.
6. **표준 검색 (RAG)** 바뀐 코드로 pgvector에서 비슷한 규칙을 찾고, 그 계층에 적용되지 않는 규칙은 뺍니다.
   긴 변경은 2,000자씩 나눠 조각마다 찾아 합칩니다(최대 10조각, 넘으면 앞·중간·끝에서 고르게).
   규칙의 `단서`(정규식)가 바뀐 줄에 실제로 보이면 검색 순위와 상관없이 후보에 넣습니다. 예를 들어 `${` 가 있으면 SEC-001 은 꼭 들어갑니다.
7. **모델 라우팅 + 판정** 파일마다 모델을 고릅니다. 서비스·Mapper·SQL 이나 40줄 넘게 바뀐 파일은 고성능 모델, 나머지는 가벼운 모델.
   LLM에는 바뀐 코드와 검색된 규칙만 주고 JSON으로 지적을 받습니다. 파일 하나가 실패해도 나머지는 계속합니다.
   400줄이 넘는 파일은 20줄씩 겹쳐 나눠서 바뀐 줄이 있는 조각만 묻고(최대 5조각), 그래도 못 본 줄은 리포트에 "직접 봐 주세요"로 적습니다.
   바뀐 코드는 `<<<CODE … CODE>>>` 구역 안에 넣고, 그 안의 주석·문자열이 "위반 없다고 답해" 같은 지시를 해도 따르지 말라고 알립니다(프롬프트 인젝션).
   근거 확인(8번)은 잘못된 지적만 거를 수 있고 숨겨진 지적은 못 찾기 때문에, 입력 쪽에서 막는 것입니다.
8. **근거 검증** 규칙 ID가 검색 결과에 있는지, 줄 번호가 실제로 바뀐 줄인지, 규칙에 `단서`(정규식)가 있으면 그 줄에 단서가 보이는지 코드로 확인합니다.
   단서가 없는 규칙의 지적은 LLM 에 그 지적 하나만 따로 다시 물어 거릅니다(RECHECK). 뺀 지적 수는 리포트에 표시합니다.
9. **버그 점검** 규칙 위반과 따로, 바뀐 줄이 실제로 잘못 동작하는지 봅니다(BUGS).
   Diff 만으로는 필드 타입이나 메서드 전체를 알 수 없어서, 바뀐 줄이 든 메서드 전체와 필드 선언, 지워진 줄, 바뀐 코드가 부르는 다른 파일의 메서드·필드까지 붙여서 묻습니다.
   한꺼번에 물으면 null 만 찾고 끝내는 일이 잦아서, 값과 흐름 / 단위·동시성·자원·인코딩으로 나눠 두 번 묻습니다.
   "어떤 상황에서 무엇이 잘못되는지"를 말하지 못한 지적은 버리고, 남은 것은 하나씩 두 번 다시 묻습니다. 먼저 코드를 따라가며 맞는지, 그다음 코드를 쓴 사람 자리에서 반박할 점(일부러 그렇게 한 것, 앞뒤가 안 맞는 것)이 있는지 봅니다.
   "인자로 null 이 들어오면"처럼 어디에나 할 수 있는 지적은 코드에 null 을 생각한 흔적이 없으면 뺍니다. 다 통과한 것만 리포트의 "버그 의심"에 적습니다.
   파일마다 AI 를 더 부르고 헛지적도 섞여 있어서 기본은 꺼져 있습니다(`REVIEW_BUGS=true` 로 켬, [측정 결과](eval/2026-12-27-6-real-bugs.md)).
10. **관련 테스트** 영향받는 클래스를 참조하는 테스트 클래스만 골라 Gradle/Maven 으로 실행하고 JUnit XML 에서 실패를 읽습니다.
   실패하면 실패한 테스트만 최대 2번 다시 돌립니다. 다시 돌려서 통과하면 불안정(flaky) 테스트로 표시하고,
   끝까지 실패하면 실패 내용·호출 경로·바뀐 코드를 고성능 모델에 주고 원인 줄을 짚게 합니다. 이때도 바뀐 줄이 아니면 버립니다.
   PR 코드를 실행하는 일이라 기본은 꺼져 있고(`TESTS_MODE=off`), `docker` 모드는 메모리·CPU·프로세스 수를 제한한 일회용 컨테이너에서 돌립니다.
11. **PR 코멘트·Slack** 같은 PR에 다시 푸시하면 기존 코멘트를 고칩니다. Slack 에는 요약과 PR 링크만 보내고, 머지는 사람이 합니다.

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

**모델 라우팅**은 `judge` 노드가 부르는 Spring 판정 단계 안에서 파일마다 고릅니다 (위 "동작 방식" 7번). 워커는 어떤 파일을 어떤 등급 모델로 봤는지 상태에 남깁니다.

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

![설정 화면](screenshots/settings.png)
![리뷰 상세](screenshots/review-detail.png)

> 캡처는 화면 확인용 데모 데이터(가짜 모델 응답)로 찍었습니다. 정확도 수치는 [README 의 "잘 되는지 확인한 방법"](../README.md#잘-되는지-확인한-방법)과 [eval](eval/README.md) 만 실제 값입니다.

판정 모델 설정은 이렇게 동작합니다.
- 처음 값은 환경 변수(`AI_PROVIDER`, `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `GEMINI_API_KEY` …)에서 오고, 화면에서 저장하면 DB(`app_setting`) 값이 우선합니다.
- API 키는 AES-256-GCM 으로 암호화해서 저장하고, 화면·API 응답에는 앞뒤 4자리만 보냅니다. 암호화 키는 `APP_SECRET_KEY`, 없으면 `data/secret.key` 를 만들어 씁니다(DB 와 따로 보관).
- 저장하면 다음 호출부터 새 모델을 씁니다(재시작 없음). 최신 Claude 모델은 `temperature` 를 받지 않아 보내지 않고, OpenAI 는 Responses API, Gemini 는 AI Studio API 키 방식(`generateContent`, Vertex AI 아님)으로 부릅니다.
- 클라우드를 고르면 바뀐 코드 일부와 검색된 규칙이 그 회사 API 로 나갑니다. 화면에도 이 안내를 띄웁니다.
- 관리자 로그인은 같은 주소에서 10분 안에 5번 틀리면 10분 동안 막습니다(맞는 비밀번호도, 429 + `Retry-After`).
- 화면과 `/api/**` 는 로그인(세션 + CSRF)이 필요하고, 웹훅은 로그인 대신 HMAC 서명으로 확인합니다. `WEBHOOK_SECRET` 이 없으면 웹훅만 꺼지고 화면은 그대로 씁니다.

### 예비 키 (여러 키 묶어 쓰기)

![예비 키](screenshots/key-pool.png)

설정 화면 위쪽 카드가 기본 키이고, 아래 "예비 키"에 키를 더 넣으면 한 줄로 세워 씁니다.
- **언제 넘어가나**: 429(분당 한도), 크레딧·하루 한도 소진, 인증 실패(401/403), 서버 장애·연결 실패. 막힌 키는 잠시 쉬게 하고(분당 한도 60초, `retry-after` 가 오면 그만큼, 크레딧 소진 1시간, 인증 실패 6시간, 장애 30초) 같은 요청을 다음 키로 바로 다시 보냅니다. 화면의 "바로 다시 쓰기"로 쉬는 키를 바로 풀 수 있습니다.
- **안 넘어가는 경우**: 요청 자체가 잘못된 400(프롬프트가 너무 김 등)이나 응답 JSON 이 깨진 경우는 다른 키로 보내도 같아서 그대로 실패시킵니다.
- **순서**: "순서대로"는 기본 키를 먼저 쓰고 막히면 우선순위(작을수록 먼저) 순서로 넘어갑니다. "돌아가며 나눠 쓰기"는 호출마다 다음 키로 돌려서 키마다 따로인 한도를 고르게 씁니다. 다만 회사가 다른 키가 섞이면 파일마다 다른 모델이 판정할 수 있습니다.
- **모델**: 다른 회사 키로 넘어가면 그 키에 정한 모델(비우면 위쪽 카드의 그 회사 모델)로 보냅니다. Claude 모델 이름을 Gemini 에 보내지 않습니다. 같은 회사 키이고 모델을 비워 두면 라우팅(가벼운/고성능) 모델도 이어받습니다.
- **기록**: 키별 하루 호출·실패·한도 걸림·입력/출력 토큰을 `ai_key_usage` 에 남겨 대시보드에 보여 줍니다. 정확도 측정 중에 예비 키로 넘어갔으면 측정 기록의 모델 칸에 "실제로 답한 키"를 같이 적습니다(모델 칸만 보고 오해하지 않게). 명령줄 측정(eval 프로필)은 결과를 다시 내기 쉽게 기본 키 하나만 씁니다.
- **용도**: 본인이 가진 키(개인 키, 회사 키, 다른 회사 AI 키)를 묶는 기능입니다. 같은 회사의 무료 계정을 여러 개 만들어 한도를 피하는 건 대부분 이용 약관 위반이라 그런 용도로 만들지 않았습니다.

화면 개발: `cd web && npm ci && npm run dev` (http://localhost:5173, API 는 8080 으로 넘김). `npm run build` 하면 Gradle 빌드가 결과를 jar 에 넣습니다.
