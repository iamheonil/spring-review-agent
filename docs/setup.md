# 설정·규칙·테스트

처음 돌려 보는 분은 [내 PC에서 Docker로 돌려 보기](local-setup.md) 를 먼저 따라 하세요. 여기는 규칙 세트 쓰는 법, 환경 변수, 테스트 목록을 모아 둔 곳입니다.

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

**처음이면 [내 PC에서 Docker로 돌려 보기](local-setup.md) 를 따라 하세요.** (Windows/Mac, JDK 설치 없이)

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
| `REVIEW_BUGS` | `false` | 규칙 위반과 별도로 버그도 찾기. 파일마다 AI 를 더 부름 |
| `TESTS_MODE` | `off` | `off` / `process`(이 서버에서 실행, 믿을 수 있는 저장소만) / `docker`(일회용 컨테이너) |
| `SLACK_WEBHOOK_URL` | (비어 있음) | Slack Incoming Webhook 주소 (리뷰 끝 알림) |
| `SLACK_SIGNING_SECRET` | (비어 있음) | Slack 앱 Signing Secret. 있으면 `/review` 명령을 받음 ([동작 자세히](how-it-works.md#slack-에서-리뷰-요청)) |
| `SLACK_ALLOWED_REPOS` | (비어 있음) | Slack 에서 리뷰를 걸 수 있는 저장소, 쉼표로 구분 (예: `my-org/api,my-org/web`). 비우면 토큰으로 볼 수 있는 전부 |
| `GITHUB_CLONE_URL` | `https://github.com` | 영향도 분석·테스트용으로 코드를 받을 주소 |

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
- 판정 응답: 앞뒤에 설명이 붙은 JSON 도 읽는지, 형식이 틀리면 형식을 다시 알려 주고 한 번 더 묻는지, 긴 파일을 겹치게 나눠 묻는지, 코드를 구역 안에 넣는지 (`LlmStandardsJudgeTest`).
- 새 커밋·긴 리뷰: 리뷰하는 사이 새 커밋이 오면 코멘트를 안 올리고 `SUPERSEDED`, heartbeat 가 있으면 10분이 지나도 다시 안 꺼내는지, 다른 워커가 다시 꺼낸 작업은 늦게 끝난 쪽이 상태를 못 바꾸는지 (`ReviewFlowIntegrationTest`, 파이썬 `test_job_queue.py`·`test_worker.py`).
- GitHub 연동: 커밋 기준으로 diff 를 받는지, 너무 큰 diff 는 파일별 patch 로 다시 만드는지, 코멘트가 100개 넘어도 예전 리뷰 코멘트를 찾는지 (`GitHubScmClientTest`, 가짜 서버).
- 규칙 후보: 단서가 보이는 규칙은 검색에 안 걸려도 넣는지, 긴 변경은 조각마다 검색하는지 (`RuleRetrieverTest`).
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
