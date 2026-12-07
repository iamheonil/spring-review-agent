# spring-review-agent

Spring Boot / Spring Framework 프로젝트의 PR을 **팀 개발표준 문서 기준으로 자동 점검**하는 리뷰 에이전트입니다.
PR이 올라오면 바뀐 코드와 관련된 표준 규칙을 RAG로 찾아 위반을 짚고, 근거 문서 위치와 함께 PR 코멘트로 남깁니다.
머지 판단은 사람이 합니다.

- **규칙 세트 교체**: 표준 문서를 Markdown 규칙 세트로 넣으면 프로젝트마다 다른 표준으로 점검합니다.
- **로컬 모델만으로 동작**: 기본 설정은 Ollama(채팅·임베딩)라 외부 API 없이 돌아갑니다. 외부 API를 쓸 수 없는 환경을 염두에 두고 설계했습니다.
- **API 키로 클라우드 모델도**: PC 사양이 낮거나 회사에서 API 키를 주면, 웹 화면에서 판정 모델을 Claude / OpenAI / Google AI Studio(Gemini) 로 바꿔 씁니다. 재시작 없이 다음 리뷰부터 적용되고, 키는 암호화해서 저장합니다. 규칙 검색(임베딩)은 그대로 로컬입니다.
- **API 키 여러 개 묶어 쓰기**: 개인 키·회사 키·다른 회사 AI 키를 예비 키로 넣어 두면, 쓰던 키가 한도(429)·크레딧 소진·장애로 막힐 때 다음 키로 바로 넘어갑니다. 마지막 예비로 로컬 Ollama 를 두면 클라우드가 다 막혀도 리뷰가 멈추지 않습니다.
- **웹 화면**: 대시보드, 리뷰 목록·상세(지적·PR 코멘트·영향도·테스트), PR 번호로 직접 리뷰, 정확도 측정 실행·비교, 규칙 보기, 설정.
- **근거 없는 지적은 버림**: LLM이 낸 지적은 코드로 다시 확인해서, 검색된 규칙이 아니거나 이번 PR에서 바뀐 줄이 아니면 뺍니다.
- **LangGraph 모드**: GitHub → n8n → FastAPI → 큐 → LangGraph 워커로 받아서, 흐름(갈림길·되돌아가기)은 LangGraph 가 정하고 자바 코드 분석은 Spring 이 맡습니다. 테스트가 실패했는데 원인 줄을 못 찾으면 Diff 를 더 넓게 다시 보고 다시 분석합니다 (아래 "LangGraph 모드").

![흐름도](docs/architecture.png)

## 진행 상황

| 단계 | 내용 | 상태 |
|---|---|---|
| 1 | 웹훅 → 작업 큐 → Diff 분석 + 표준 RAG → 근거 검증 → PR 코멘트 | 완료 |
| 2 | 영향도 분석(JavaParser 호출 관계, Mapper XML), 관련 테스트 실행, 실패 시 재실행·원인 분석 | 완료 |
| 3 | 변경별 모델 라우팅, Slack 알림, 샘플 PR 10개 측정 명령 | 완료 |
| 4 | 웹 화면(React) + 판정 모델 전환(로컬 Ollama / Claude / OpenAI / Gemini), 로그인, API 키 암호화 저장 | 완료 |
| 4-1 | 예비 키: 한도·장애 시 다음 키로 자동 전환, 순서대로 / 돌아가며 나눠 쓰기, 키별 상태·사용량 | 완료 |
| 5 | LangGraph 모드: n8n(서명 확인·거르기) → FastAPI(접수) → PostgreSQL 큐 → LangGraph 워커 → Spring 도구 API, 원인 못 찾으면 Diff 를 넓혀 다시 분석하는 루프 | 완료 (실제 모델로 끝까지 돌린 기록은 아직) |
| - | 실제 로컬 모델로 측정한 결과표 | 1회차 완료, 2회차 대기 (아래 "측정" 참고) |
| - | Claude / OpenAI / Gemini 로 측정한 결과표 | 아직 (실제 API 키로 돌려 봐야 함) |
| - | Gitea 연동 | 예정 (`ScmClient` 구현 하나 추가) |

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

## 웹 화면

`docker compose --profile server up -d --build` 로 띄우고 http://localhost:8080 에 들어가 `admin` / `ADMIN_PASSWORD` 로 로그인합니다.
(`ADMIN_PASSWORD` 를 비워 두면 서버 로그에 임시 비밀번호가 찍힙니다.)

| 화면 | 하는 일 |
|---|---|
| 대시보드 | 리뷰 수·지적 수·평균 처리 시간, 최근 14일 리뷰 수, 자주 걸린 규칙, 최근 정확도 측정, **AI 키 상태**(키별 오늘 호출·한도 걸림·토큰) |
| 리뷰 | 목록(상태·저장소로 거르기), **PR 번호로 직접 리뷰** (웹훅 없이), 상세에서 단계 진행·지적과 해당 코드·뺀 지적·PR 코멘트 원문·영향 경로·테스트 결과, 다시 돌리기 |
| 정확도 측정 | 샘플 PR 10개를 지금 모델로 돌리고 진행률 표시, 회차별 재현율·정밀도 그래프로 모델끼리 비교. 명령줄 측정도 같이 기록됨 |
| 규칙 | 규칙 세트·색인 수, 규칙마다 적용 계층·출처·단서 |
| 설정 | 판정 모델 고르기(로컬 Ollama / Claude / OpenAI / Google AI Studio), API 키, 모델 이름, 라우팅(가벼운/고성능), **연결 테스트**, **예비 키** 추가·순서·켜고 끄기 |

![설정 화면](docs/screenshots/settings.png)
![리뷰 상세](docs/screenshots/review-detail.png)

> 캡처는 화면 확인용 데모 데이터(가짜 모델 응답)로 찍었습니다. 정확도 수치는 아래 "측정 기록"만 실제 값입니다.

판정 모델 설정은 이렇게 동작합니다.
- 처음 값은 환경 변수(`AI_PROVIDER`, `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `GEMINI_API_KEY` …)에서 오고, 화면에서 저장하면 DB(`app_setting`) 값이 우선합니다.
- API 키는 AES-256-GCM 으로 암호화해서 저장하고, 화면·API 응답에는 앞뒤 4자리만 보냅니다. 암호화 키는 `APP_SECRET_KEY`, 없으면 `data/secret.key` 를 만들어 씁니다(DB 와 따로 보관).
- 저장하면 다음 호출부터 새 모델을 씁니다(재시작 없음). 최신 Claude 모델은 `temperature` 를 받지 않아 보내지 않고, OpenAI 는 Responses API, Gemini 는 AI Studio API 키 방식(`generateContent`, Vertex AI 아님)으로 부릅니다.
- 클라우드를 고르면 바뀐 코드 일부와 검색된 규칙이 그 회사 API 로 나갑니다. 화면에도 이 안내를 띄웁니다.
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

`rulesets/<이름>/` 폴더 하나가 규칙 세트 하나입니다. `rulesets/spring-common` 은 일반적인 Spring 관례를 정리한 **샘플**입니다.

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
docker compose run --rm --build eval                   # 샘플 PR 10개 측정 → eval-results/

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
| `SLACK_WEBHOOK_URL` | (비어 있음) | Slack Incoming Webhook 주소 |
| `GITHUB_CLONE_URL` | `https://github.com` | 영향도 분석·테스트용으로 코드를 받을 주소 |

## 측정

`samples/demo-app` 은 Spring Boot + MyBatis 샘플 쇼핑몰입니다. 주문·상품·회원·쿠폰·장바구니·리뷰 6개 도메인, 소스 66개
(처음엔 주문 하나였고, 큰 PR 을 재려고 `samples/tools/make_domains.py` 로 같은 4계층 구조의 도메인 5개를 늘렸습니다. 주문 쪽은 그대로라 기존 케이스 diff 도 그대로).
이 앱에 위반이나 버그를 일부러 넣은 PR 을 세 묶음으로 만들어 두었습니다 (`samples/tools/make_cases.py` 로 다시 만들 수 있음).

| 묶음 | 케이스 | 바뀐 파일 | 용도 |
|---|---|---|---|
| `samples/cases` | 10 | 18 | 처음 만든 묶음. 1·2회차 측정에 썼고, **1회차 뒤 이걸 보고 고쳤음** |
| `samples/cases-holdout` | 12 | 21 | 고칠 때 보지 않은 묶음 (2026-12-07). 같은 규칙을 다른 모양·다른 도메인으로 9개, 정상 변경 2개, 쿠폰 할인 상한 버그 1개 |
| `samples/cases-large` | 3 | 75 | 파일 25개짜리 PR 3개. 많은 정상 변경 사이의 위반 3개씩(2개 PR), 위반 없는 큰 PR 1개. 파일당 처리 시간도 봄 |
| `samples/cases-extra` | 20 | 24 | 지적 케이스를 늘린 묶음 (2026-12-07, 3회차 결과를 본 뒤 만듦). 12개 규칙 모두 위반 1~2개씩(정답 17개), 위반처럼 보이지만 정상인 변경 3개, GOLD 할인 버그 1개. holdout 을 보고 고치더라도 이 묶음은 처음 보는 케이스로 남김 |

`docker compose run --rm -e EVAL_CASES_DIR=samples/cases-holdout eval` 처럼 묶음을 골라 잽니다. 아래 표의 1·2회차는 처음 묶음(`samples/cases`), 3회차는 고칠 때 안 본 묶음(`samples/cases-holdout`), 4회차는 `samples/cases-extra` 입니다.

| 케이스 | 넣은 문제 | 정답 |
|---|---|---|
| 01 | 컨트롤러에서 Mapper 직접 호출 | CTRL-001 |
| 02 | `System.out.println` | ERR-002 |
| 03 | 빈 `catch (Exception e)` | ERR-001 |
| 04 | MyBatis `${sort}` | SEC-001 |
| 05 | `SELECT *` | SQL-001 |
| 06 | API 키 하드코딩 | SEC-002 |
| 07 | `@Autowired` 필드 주입 | DI-001 |
| 08 | 로그에 비밀번호 | LOG-001 |
| 09 | 위반 없는 4계층 변경 | 지적 없어야 함 (잘못된 지적 확인용) |
| 10 | VIP 할인율 10% → 15% 버그 | 지적 없음, 관련 테스트 실패 + 원인 줄 지목 |

실제 모델로 돌리려면 위 "실행"의 `docker compose run --rm --build eval` 을 쓰면 됩니다. 자세한 순서는 [docs/local-setup.md](docs/local-setup.md).
JDK 21 이 있으면 `./gradlew bootRun --args='--spring.profiles.active=eval'` 로도 돌릴 수 있습니다 (DB 는 localhost:5433).

`eval-results/eval-<시각>.md` 에 맞힌 지적 / 놓친 지적 / 잘못된 지적, 재현율·정밀도, 테스트 실패 감지, 케이스별 처리 시간이 남습니다.
샘플 앱의 테스트도 실제로 돌리므로 처음 한 번은 Gradle 의존성을 받습니다. (`TESTS_MODE=off` 로 끌 수 있음)

### 측정 기록

환경: Windows 11 노트북, AMD Ryzen CPU, RAM 32GB, **GPU 없음**(CPU 추론), `qwen2.5-coder:7b` + `bge-m3`, 테스트 실행 `process`.

| 회차 | 바꾼 것 | 맞힘 (정답 8) | 잘못된 지적 | 재현율 | 정밀도 | 테스트 실패 감지 | 총 시간 | 원본 |
|---|---|---|---|---|---|---|---|---|
| 1 | 첫 측정 | 6 | 13 | 75.0% | 31.6% | 10번 케이스 감지 + 원인 줄 지목 | 1,307초 | [기록](docs/eval/2026-12-04-1-baseline.md) |
| 2 | 아래 "1회차 뒤 바꾼 것" | 8 | 4 | 100.0% | 66.7% | 10번 케이스 감지 + 원인 줄 지목 | 1,722초 | [기록](docs/eval/2026-12-04-2-cues-recheck.md) |
| 4 | 바꾼 것 없음. **판정 모델만 Gemini(`gemini-3.6-flash`, 클라우드)**, 묶음은 `cases-extra` 20개, 테스트 실행 꺼짐 | 15 (정답 17) | 1 | 88.2% | 93.8% | - (테스트 꺼짐) | 169초 (파일당 7초) | [기록](docs/eval/2026-12-07-4-extra-gemini.md) |
| 3 | 바꾼 것 없음. **고칠 때 안 본 케이스 12개**로 다시 잼 (회사 노트북, GPU 없음) | 4 (정답 9) | 7 | 44.4% | 36.4% | h12 케이스 감지 + 원인 줄 지목 | 2,005초 (파일당 96초) | [기록](docs/eval/2026-12-07-3-holdout.md) |

1회차에서 본 것
- 잘못된 지적 13건 중 대부분이 "그 줄에 해당 코드가 없는데" 규칙을 갖다 붙인 경우였습니다.
  예: Mapper 인터페이스의 메서드 선언 줄에 `SELECT *` 규칙, 할인 계산 줄에 로그 규칙, 테스트 코드에 `System.out` 규칙.
- 위반이 없는 정상 변경(09)에서도 4건을 지적했습니다.
- 놓친 2건 중 1건(07)은 `@Autowired` 바로 아래 필드 줄을 짚은 것이라 채점 기준을 바꿨습니다 (아래).

1회차 뒤 바꾼 것
- **규칙 단서(정규식)**: 기계로 확인할 수 있는 규칙 8개에 `단서`를 붙여, 지적한 줄(앞뒤 한 줄)에 그 코드가 실제로 보일 때만 인정합니다.
- **LLM 재확인**: 단서를 붙일 수 없는 규칙(계층 책임, 목록 건수 제한 등)은 "이 줄이 이 규칙을 어겼나?"만 따로 한 번 더 묻습니다.
- **테스트 코드 제외**: 테스트 파일은 표준 점검 대상에서 뺐습니다 (영향도·테스트 실행에는 그대로 씀).
- **프롬프트**: 위반 코드를 그 줄에서 그대로 인용(evidence)하게 하고, 인용이 다른 바뀐 줄 한 곳에만 있으면 그 줄 번호로 고칩니다.
- **채점**: 07 케이스는 애너테이션 줄과 필드 줄 둘 다 정답으로 봅니다 (하나의 선언). 1회차 표는 바꾸기 전 기준 그대로 둡니다.

2회차에서 본 것
- 잘못된 지적 13 → 4건, 근거 확인·재확인에서 6건을 걸렀습니다. 놓친 지적은 0건.
- 남은 4건: `SQL-002`(목록 건수 제한) 3건, `CTRL-001` 1건.
  SQL-002 는 Mapper 인터페이스의 메서드 선언 줄(05, 04)과 `SELECT COUNT(id)` 쿼리(09)에 붙었습니다. 단서가 없는 규칙이라 LLM 재확인에 맡겼는데 재확인도 통과시켰습니다.
- 처리 시간은 재확인 호출이 늘어 1,307 → 1,722초 (CPU 추론).
- **주의할 점**: 2회차 개선은 1회차와 **같은 10개 케이스**를 보고 고친 결과라, 처음 보는 PR 에서도 이 정도라고 말할 수는 없습니다.
  07 맞힘은 바뀐 채점 기준(애너테이션·필드 줄 모두 정답)으로 센 것입니다.
  그래서 고칠 때 보지 않은 케이스 12개(`samples/cases-holdout`)를 따로 만들어 3회차로 쟀습니다.

3회차(처음 보는 케이스)에서 본 것
- 재현율 100% → 44.4%, 정밀도 66.7% → 36.4%. **2회차 숫자는 같은 케이스에 맞춘 결과였다는 걸 확인했습니다.**
- 잘 된 것: 컨트롤러 `@Transactional`, `printStackTrace`, 로그에 토큰, 섞인 필드 주입은 맞혔고, 쿠폰 버그는 테스트 실패 감지 + 원인 줄까지 짚었습니다.
- 잘못된 지적 7건은 세 가지로 몰립니다.
  - `SVC-001`(트랜잭션은 서비스에서) 2건: **서비스 클래스의** `@Transactional` 을 지적. 단서(`@Transactional`)는 보이니 근거 확인을 통과함. 규칙의 `적용`에 service 가 들어 있는 규칙 정의 문제.
  - `SQL-002`(목록 건수 제한) 2건: 2회차와 같은 모양으로 Mapper **인터페이스의 메서드 선언 줄**에 붙음.
  - `CTRL-001`(컨트롤러에 로직 금지) 3건: 서비스만 부르는 새 엔드포인트에 붙음. LLM 재확인도 통과시킴.
- 놓친 5건: `CTRL-002`(@Valid 빠짐), `CTRL-003`(엔티티 응답), `SEC-002`(비밀번호 하드코딩), `SQL-002`(XML 쪽 정답 줄), `SEC-001`(h05 는 모델 답을 못 읽어 판정 자체가 실패).
- 다음에 고친다면 이 12개를 보고 고치게 되므로, 고친 뒤에는 또 새 케이스로 재야 합니다.

4회차(Gemini, `cases-extra`)에서 본 것
- 코드는 3회차와 같고 판정 모델만 클라우드로 바꿨습니다. 재현율 88.2%, 정밀도 93.8%, 파일당 7초 (로컬 CPU 7B 는 파일당 96초).
- 놓친 2건: `LOG-001`(로그에 이메일·이름, 지적 자체가 없었음), `CTRL-003`(엔티티 목록 응답). CTRL-003 은 메서드 선언 줄이 아니라 바로 아래 `return` 줄을 짚어서 채점에서 "잘못"으로 셌습니다. 채점 기준은 측정 뒤에 바꾸지 않았습니다.
- 위반처럼 보이는 정상 변경 3개(예외 감싸서 다시 던지기, `#{}` LIKE 검색, 설정에서 읽는 비밀값)에는 지적이 없었습니다.
- **비교할 때 주의**: 3회차와 묶음도 모델도 다릅니다. 모델 차이만 보려면 Gemini 로 `cases-holdout` 도 재야 합니다. 이번엔 화면에서 재서 테스트 실행이 꺼져 있었고(서버 기본 `TESTS_MODE=off`) 버그 케이스(x20)는 확인하지 못했습니다. 예비 키 2개(같은 회사·같은 모델)가 번갈아 답했습니다.

## 테스트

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
  LLM·GitHub 만 대역으로 바꾸고 DB·벡터 검색·git apply 는 실제로 돕니다. Docker 가 필요합니다.
- `./gradlew test --tests '*EvalRunnerIntegrationTest' -Deval.real-tests=true` 는 샘플 앱의 테스트를 Gradle 로 실제 실행합니다.
- 측정 케이스 묶음(`CaseSetsTest`): 세 묶음 모두 정답 줄이 실제로 추가된 줄에 있는지, 파일 수가 상한(30개) 안인지 (모델 없이).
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
