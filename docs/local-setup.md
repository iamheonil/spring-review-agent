# 내 PC에서 Docker로 돌려 보기

Docker 를 처음 써도 따라 할 수 있게 적었습니다. **Windows 기준**이고, Mac 은 다른 점만 따로 적었습니다.
JDK 나 PostgreSQL 은 PC 에 설치하지 않아도 됩니다. 전부 Docker 컨테이너 안에서 돌아갑니다.

끝까지 하면 `eval-results/eval-날짜-시각.md` 파일이 생기고, 샘플 PR 10개를 실제 모델로 점검한 결과표가 들어 있습니다.

## 0. 준비물

| 항목 | 기준 |
|---|---|
| 메모리 | 16GB 이상 권장 (7B 모델이 약 5~6GB 사용) |
| 디스크 | 여유 15GB 이상 (Docker 이미지 + 모델 약 6GB + Gradle 캐시) |
| 시간 | 처음 한 번은 다운로드 때문에 30분~1시간, 그 뒤 측정은 CPU 기준 케이스당 수십 초~몇 분 |

## 1. Docker Desktop 설치

1. [Docker Desktop](https://www.docker.com/products/docker-desktop/) 에서 Windows 용을 받아 설치합니다.
   설치 중 **"Use WSL 2 instead of Hyper-V"** 가 나오면 체크한 채로 둡니다.
2. 설치가 끝나면 재부팅하고 Docker Desktop 을 실행합니다. 왼쪽 아래가 **Engine running** (초록색)이면 준비 끝입니다.
   - "WSL 2 installation is incomplete" 가 뜨면 PowerShell 을 **관리자 권한**으로 열고 `wsl --install` 후 재부팅합니다.
3. PowerShell 에서 확인합니다.

```powershell
docker --version
docker compose version
docker run --rm hello-world
```

`Hello from Docker!` 가 나오면 됩니다.

### (Windows) Docker 가 쓸 메모리 늘리기

WSL 2 는 기본으로 PC 메모리의 절반만 씁니다. 16GB PC 면 8GB 라 7B 모델이 빠듯할 수 있습니다.
`C:\Users\<내 계정>\.wslconfig` 파일을 만들고 아래처럼 적은 뒤, PowerShell 에서 `wsl --shutdown` 하고 Docker Desktop 을 다시 켭니다.

```ini
[wsl2]
memory=12GB
```

## 2. 코드 받기

Git 이 없으면 [Git for Windows](https://git-scm.com/download/win) 를 먼저 설치합니다.

```powershell
cd $HOME
git clone https://github.com/iamheonil/spring-review-agent.git
cd spring-review-agent
```

> 저장소가 비공개면 GitHub 로그인 창이 뜹니다. 로그인하면 됩니다.
> 줄바꿈은 저장소의 `.gitattributes` 가 LF 로 고정하므로 따로 설정할 것은 없습니다.

## 3. DB 와 로컬 모델 띄우기

```powershell
docker compose up -d
docker compose ps
```

`postgres` 와 `ollama` 두 개가 `running` (postgres 는 `healthy`) 이면 됩니다.
PostgreSQL 은 PC 의 5433 포트로 열리므로, PC 에 PostgreSQL 이 이미 있어도 부딪히지 않습니다.

## 4. 모델 받기 (처음 한 번만)

```powershell
docker compose exec ollama ollama pull bge-m3
docker compose exec ollama ollama pull qwen2.5-coder:7b
docker compose exec ollama ollama list
```

- `bge-m3` (약 1.2GB): 규칙 검색용 임베딩 모델
- `qwen2.5-coder:7b` (약 4.7GB): 판정 모델

`ollama list` 에 두 모델이 보이면 설치된 것입니다. 실제로 답하는지도 한 번 확인해 볼 수 있습니다 (CPU 면 첫 답까지 수십 초).

```powershell
docker compose exec ollama ollama run qwen2.5-coder:7b "자바로 hello world 한 줄만"
```

모델은 Docker 볼륨에 저장되므로 컨테이너를 껐다 켜도 다시 받지 않습니다.

## 5. 측정 돌리기

```powershell
docker compose run --rm --build eval
```

처음에는 에이전트 이미지를 빌드하고(몇 분), 샘플 앱 테스트용 Gradle 의존성을 받습니다.
로그에 케이스마다 아래 같은 줄이 나오고, 다 끝나면 컨테이너가 알아서 종료됩니다.

```
[01-controller-calls-mapper] 컨트롤러에서 Mapper 직접 호출 → 맞힘 1 / 놓침 0 / 잘못 0 (12345 ms)
...
측정 결과: /app/eval-results/eval-20261204-153000.md
```

결과는 PC 의 `spring-review-agent\eval-results\` 폴더에 생깁니다.

```powershell
explorer eval-results
```

### 라우팅(가벼운/고성능 모델)까지 보고 싶으면

모델을 하나 더 받고, 환경 변수를 붙여서 다시 돌립니다.

```powershell
docker compose exec ollama ollama pull qwen2.5-coder:3b
$env:LIGHT_MODEL="qwen2.5-coder:3b"; $env:HEAVY_MODEL="qwen2.5-coder:7b"
docker compose run --rm eval
Remove-Item Env:LIGHT_MODEL, Env:HEAVY_MODEL
```

### 다른 모델로 비교하고 싶으면

```powershell
docker compose exec ollama ollama pull qwen2.5-coder:14b
$env:CHAT_MODEL="qwen2.5-coder:14b"
docker compose run --rm eval
Remove-Item Env:CHAT_MODEL
```

### 케이스를 늘려서 재기 (처음 보는 케이스 · 큰 PR)

처음 10개(`samples/cases`)는 1회차 결과를 보고 고칠 때 본 케이스라, 개선 효과를 말하려면 **고칠 때 안 본 케이스**로 다시 재야 합니다.
그리고 파일이 많은 PR 에서도 버티는지 보려고 큰 PR 묶음을 따로 만들었습니다.

| 묶음 | 케이스 | 바뀐 파일 | 무엇을 보나 | CPU 예상 시간 |
|---|---|---|---|---|
| `samples/cases` | 10 | 18 | 1·2회차와 같은 조건 (비교용) | 약 30분 |
| `samples/cases-holdout` | 12 | 21 | 고칠 때 안 본 위반 9개 + 정상 변경 2개 + 로직 버그 1개 | 약 35분 |
| `samples/cases-extra` | 20 | 24 | 지적 케이스를 늘린 묶음: 규칙 12개 모두 위반 1~2개씩(17개), 헷갈리는 정상 변경 3개, 버그 1개 | 약 40분 |
| `samples/cases-modern` | 14 | 28 | 요즘 Spring 규칙 5개(읽기 전용 트랜잭션, 자기 호출, N+1, RestClient, ProblemDetail) 위반 10개 + 비슷해 보이는 정상 변경 4개 | 약 45분 |
| `samples/cases-large` | 3 | 75 | 파일 25개짜리 PR 3개. 정상 변경 사이에 숨은 위반 6개, 위반 없는 큰 PR 1개 | 약 2시간 |

(예상 시간은 2회차 실측 1,722초 ÷ 18파일 ≈ 파일당 96초로 어림잡은 값입니다)

코드를 새로 받은 뒤 한 번은 `--build` 를 붙입니다.

```powershell
git pull
docker compose run --rm --build -e EVAL_CASES_DIR=samples/cases-holdout eval   # 고칠 때 안 본 12개
docker compose run --rm -e EVAL_CASES_DIR=samples/cases-extra eval             # 지적 케이스 20개
docker compose run --rm -e EVAL_CASES_DIR=samples/cases-large eval             # 큰 PR 3개 (오래 걸림)
```

- 결과 파일 맨 위 "케이스 묶음" 줄에 어떤 묶음으로 쟀는지 찍힙니다. "파일당 평균" 시간도 같이 나옵니다.
- 큰 PR 은 오래 걸리니 holdout 부터 돌리고, large 는 다른 일 하는 동안 돌리면 됩니다.
- 화면의 "정확도 측정" 탭으로 재고 싶으면 서버를 띄울 때 `EVAL_CASES_DIR` 을 같이 줍니다.
- 케이스는 `python samples/tools/make_cases.py holdout large` 로 다시 만들 수 있습니다 (샘플 앱 도메인은 `make_domains.py`).

## 6. 결과 보내기

`eval-results\` 안의 `.md` 파일을 그대로 보내 주면 됩니다. 여러 번 돌렸으면 전부 보내도 됩니다.
PC 사양(CPU, 메모리, GPU 유무)도 같이 알려 주면 처리 시간을 해석할 때 씁니다.

## 7. 끄기 / 지우기

```powershell
docker compose stop          # 잠시 끄기 (모델·DB 유지)
docker compose down          # 컨테이너 지우기 (모델·DB 볼륨은 유지)
docker compose down -v       # 볼륨까지 전부 지우기 (모델 다시 받아야 함)
```

## Mac 에서 다른 점

- Docker Desktop 은 Apple Silicon(M1~) / Intel 중 맞는 걸 받습니다. `.wslconfig` 대신 Docker Desktop → Settings → Resources 에서 Memory 를 12GB 정도로 올립니다.
- 터미널 명령은 같습니다. 환경 변수만 이렇게 씁니다.

```bash
LIGHT_MODEL=qwen2.5-coder:3b HEAVY_MODEL=qwen2.5-coder:7b docker compose run --rm eval
```

- Docker 컨테이너 안에서는 Mac GPU 를 못 써서 CPU 로 돌아갑니다. 빠르게 돌리고 싶으면 Mac 에 [Ollama 앱](https://ollama.com/download)을 직접 설치하고
  `OLLAMA_URL=http://host.docker.internal:11434 docker compose run --rm eval` 처럼 컨테이너가 Mac 의 Ollama 를 쓰게 할 수 있습니다.
  (이 경우 모델은 Mac 터미널에서 `ollama pull ...` 로 받습니다)

## (선택) NVIDIA GPU 가 있는 Windows PC

`compose.yaml` 의 `ollama` 서비스에 아래를 추가하면 GPU 로 돌아서 훨씬 빠릅니다. (NVIDIA 드라이버 최신 버전 필요)

```yaml
    deploy:
      resources:
        reservations:
          devices:
            - driver: nvidia
              count: all
              capabilities: [gpu]
```

## 막힐 때

| 증상 | 해결 |
|---|---|
| `Cannot connect to the Docker daemon` | Docker Desktop 이 켜져 있는지 확인 (왼쪽 아래 Engine running) |
| `port is already allocated` (5433 / 11434) | 그 포트를 쓰는 프로그램을 끄거나 `compose.yaml` 의 왼쪽 포트 번호를 바꿈 |
| `Failed to pull model 'bge-m3'` | 4단계 모델 받기를 안 했거나 이름이 다름. `docker compose exec ollama ollama list` 로 확인 |
| `Failed to pull model 'd1-omni:600m'` | 예전 버전 코드. `git pull` 후 `docker compose run --rm --build eval` (2026-12-04 수정) |
| 측정이 너무 느림 | 정상입니다(CPU). 3b 모델로 먼저 돌려 보거나 GPU 설정 |
| 컨테이너가 갑자기 죽음 (exit 137) | 메모리 부족. `.wslconfig` 메모리를 늘리거나 작은 모델 사용 |
| `git apply` 실패 | 저장소를 받은 뒤 줄바꿈이 바뀐 경우. `git config core.autocrlf false` 후 다시 clone |

## 웹 화면으로 쓰기

측정·리뷰·설정을 브라우저에서 하려면 서버 모드로 띄웁니다. (3·4단계까지 해 둔 상태에서)

```powershell
$env:ADMIN_PASSWORD="화면-비밀번호"; $env:GITHUB_TOKEN="ghp_..."   # GITHUB_TOKEN 은 PR 리뷰할 때만
docker compose --profile server up -d --build
```

http://localhost:8080 → `admin` / 위 비밀번호로 로그인.

- **설정** 탭에서 판정 모델을 고릅니다. GPU 가 없어 느리면 **Claude API**, **OpenAI API**, **Google AI Studio**(Gemini) 중 하나를 고르고 키를 넣은 뒤 **연결 테스트** → **저장**.
  키는 암호화해서 DB 에 저장되고, 화면에는 앞뒤 4자리만 보입니다. 규칙 검색은 계속 로컬 Ollama(bge-m3)를 쓰니 Ollama 컨테이너는 켜 둡니다.
- 키가 여러 개면(개인 키 + 회사 키, 다른 회사 키) 설정 탭 아래 **예비 키**에 넣어 둡니다. 쓰던 키가 한도(429)에 걸리면 다음 키로 바로 넘어가고, 대시보드에서 키별 오늘 호출·한도 걸림·토큰을 봅니다.
  마지막 예비로 **로컬 Ollama** 를 넣어 두면 클라우드 키가 다 막혀도 리뷰는 계속 돌아갑니다 (느릴 뿐).
- **정확도 측정** 탭의 **측정 시작**은 `docker compose run --rm eval` 과 같은 측정을 지금 설정된 모델로 돌립니다. 모델을 바꿔 가며 돌리면 그래프로 비교됩니다.
  (테스트 실패 감지까지 재려면 서버를 `$env:TESTS_MODE="process"` 로 띄웁니다)
- **리뷰** 탭에서 `owner/name` 과 PR 번호를 넣으면 웹훅 없이 바로 리뷰하고 PR 에 코멘트를 답니다.
- 화면 값이 환경 변수보다 우선합니다. 단, `docker compose run --rm eval` 명령줄 측정은 환경 변수가 우선합니다:

```powershell
$env:AI_PROVIDER="anthropic"; $env:ANTHROPIC_API_KEY="sk-ant-..."
docker compose run --rm eval
Remove-Item Env:AI_PROVIDER, Env:ANTHROPIC_API_KEY
```

GitHub 웹훅까지 받으려면 `$env:WEBHOOK_SECRET` 도 넣고, PC 는 밖에서 접속할 수 없으니 터널(예: ngrok)이 필요합니다.
