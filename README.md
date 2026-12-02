# PenFit Backend

사회초년생이 가상의 연금계좌로 생애 변화와 시장 하락을 미리 겪어 보고, AI 분석으로 유지할 수 있는 연금계획과 맞는 상품 후보를 찾는 서비스의 백엔드다. 2026 금융 AI Challenge 제출작이다.

## 서비스 흐름

```
금융정보 입력 → 가상 연금계좌 선택 → 6개 상황 리허설 → AI 행동 분석
→ 연금 패스포트 → 연금계획 → 상품 추천 → 소비 분석과 행동 미션
```

리허설에서는 이직과 독립, 결혼, 주택 구입, 출산, 시장 하락 여섯 상황마다 납입을 어떻게 할지 고른다. AI 는 그 선택에서 성향을 읽어 연금 패스포트를 만들고, 이후 연금계획과 상품 추천, 주간 행동 미션이 이 패스포트를 바탕으로 이어진다.

금액 계산은 백엔드가 하고 AI 는 판정과 문장을 맡는다.

## 기술 스택

| 구분 | 사용 |
|---|---|
| 언어와 프레임워크 | Java 17, Spring Boot 3.5.16 |
| 데이터 | PostgreSQL 16, Spring Data JPA, Flyway |
| 인증 | Spring Security, JWT, 카카오 OAuth |
| API 문서 | springdoc-openapi |
| 인프라 | OCI, Docker Compose, Caddy 2 |
| CI/CD | GitHub Actions, GHCR |
| 검증 | JUnit 5, k6, Micrometer |

선택한 이유와 포기한 것은 [기술 결정 기록](docs/decisions.md)에 남겼다.

## 인프라 구조

```mermaid
flowchart LR
    user([사용자])
    front[프론트엔드<br/>Vercel]

    subgraph oci["OCI VM.Standard.E2.1.Micro (1 OCPU, 1GB)"]
        caddy[Caddy 2<br/>TLS와 보안 헤더]
        app[Spring Boot<br/>Tomcat 스레드 50]
        db[(PostgreSQL 16)]
        caddy --> app --> db
    end

    subgraph ext["외부 서비스"]
        ai[AI 서버<br/>FastAPI] --> llm[LLM]
        kakao[카카오 OAuth]
        mail[SMTP]
    end

    user --> front
    front -- 인증 경로는 rewrites 로 프록시 --> caddy
    user -- 그 외 API 는 직접 호출 --> caddy
    app -- 내부 API 키 --> ai
    app --> kakao
    app -- 주간 리포트 --> mail

    gha[GitHub Actions] -- 테스트 후 이미지 푸시 --> ghcr[GHCR]
    ghcr -- SSH 배포 --> oci
```

서버 한 대에 Caddy 와 Spring Boot, PostgreSQL 을 함께 올린다. 메모리가 1GB 라 컨테이너마다 상한을 두고 실측했다.

| 구성요소 | 실측 피크 | 컨테이너 제한 |
|---|---|---|
| Spring Boot | 259MB | 420MB |
| PostgreSQL | 143MB | 192MB |
| Caddy | 27MB | 48MB |

- JVM 은 `-Xmx256m` 에 SerialGC 를 쓴다. 코어가 하나라 G1 은 부담이 크다
- Tomcat 스레드는 200에서 50으로, 커넥션 풀은 10으로 줄였다
- AI 서버는 이 서버에 올리지 않고 따로 호스팅한다. 남는 메모리로는 안전 마진이 없다
- Caddy 가 `/actuator` 를 밖에서 막고, 비밀값은 서버 디스크에 파일로 남기지 않는다
- `develop` 은 테스트까지만 돌고 `main` 에 들어가야 이미지 빌드와 배포가 이어진다

자세한 내용은 [배포 가이드](deploy/README.md)에 있다.

## AI 호출이 서비스를 멈추지 않게

AI 응답은 평소 3초지만 외부 LLM 한도에 걸리면 70초까지 늘어난다. 이 대기가 일반 조회까지 막지 않도록 API 성격에 따라 다르게 다룬다.

| API | 방식 | 보호 장치 |
|---|---|---|
| 리허설 완료와 분석 재시도 | 202 로 접수하고 클라이언트가 폴링 | 전용 스레드풀. 기본 2, 최대 4, 대기열 6 |
| 연금계획, 상품 추천, 소비 분석 | 요청 스레드에서 응답 대기 | 동시 호출 상한 10. 넘으면 즉시 AI4291 |

- 분석은 `@TransactionalEventListener(AFTER_COMMIT)` 로 커밋 뒤에만 대기열에 넣는다
- 대기열이 차서 거절된 분석은 전용 스레드에서 FAILED 로 기록한다
- 같은 리허설에 완료 요청이 겹치면 행 잠금으로 하나만 접수한다

로컬에서 AI 응답을 10초로 두고 부하를 걸어 고치기 전과 후를 쟀다.

| 측정 | 전 | 후 |
|---|---|---|
| 동기 요청 60건이 몰릴 때 일반 조회 최대 응답 | 9,990ms | 29ms |
| 분석 40건 중 거절된 뒤 분석 중으로 남은 건수 | 16건 | 0건 |

측정 조건과 과정은 [성능 검증 기록](docs/perf/async-isolation.md)에, 거절 기록이 사라진 원인을 추적한 과정은 [블로그 글](https://velog.io/@daun_jung/AFTERCOMMIT%EC%97%90%EC%84%9C-%EC%A0%80%EC%9E%A5%ED%95%9C-%EB%8D%B0%EC%9D%B4%ED%84%B0%EA%B0%80-%EC%82%AC%EB%9D%BC%EC%A1%8C%EB%8B%A4)에 있다.

## 프로젝트 구조

```
src/main/java/com/penfit/penfit
├── domain
│   ├── auth              카카오 로그인, 토큰 재발급, 데모 로그인
│   ├── user              회원정보, 이메일 수신 동의
│   ├── financialprofile  금융정보
│   ├── pensionsetup      가상 연금계좌와 월 납입액
│   ├── rehearsal         리허설 진행과 답변, 분석 접수
│   ├── passport          AI 분석 실행과 연금 패스포트
│   ├── pensionplan       연금계획
│   ├── product           상품 추천과 담아두기
│   ├── mission           소비 분석과 행동 미션
│   ├── email             주간 리포트 메일
│   └── home              메인 화면
└── global
    ├── client            AI 서버와 카카오 클라이언트
    ├── calculator        연금자산 계산
    ├── config            보안, 비동기, 설정 바인딩
    ├── security          JWT 필터
    ├── error             에러 코드와 예외 처리
    ├── enums
    └── common
```

스키마와 시드 데이터는 `src/main/resources/db/migration` 의 Flyway 스크립트로만 바꾼다. JPA 는 `ddl-auto: validate` 다.

## 로컬 실행

JDK 17 과 Docker 가 필요하다.

```bash
cp .env.example .env
docker compose up -d
```

`src/main/resources/application-dev.yml` 을 만들어 아래 값을 채운다. 이 파일은 커밋하지 않는다.

```yaml
DB_URL: jdbc:postgresql://localhost:5432/penfit
DB_USERNAME: penfit
DB_PASSWORD: penfit
AI_BASE_URL: http://localhost:8000
AI_INTERNAL_API_KEY:
JWT_SECRET:
JWT_ACCESS_EXPIRATION:
JWT_REFRESH_EXPIRATION:
KAKAO_CLIENT_ID:
KAKAO_CLIENT_SECRET:
KAKAO_REDIRECT_URIS:
```

AI 서버 없이도 모의 서버로 전체 흐름을 돌릴 수 있다.

```bash
python3 tools/mock-ai-server.py
./gradlew bootRun
```

Swagger UI 는 http://localhost:8080/swagger-ui.html 에서 열린다. 카카오 설정 없이 써 보려면 `POST /api/v1/auth/demo-login` 으로 토큰을 받는다.

## 테스트

```bash
./gradlew test
```

로컬 PostgreSQL 이 떠 있어야 한다. 테스트는 199개다.

API 테스트는 대부분 `@Transactional` 로 롤백하는데, 이 방식으로는 커밋이 일어나지 않아 `AFTER_COMMIT` 리스너가 실행되지 않는다. 그래서 커밋이 있어야만 드러나는 동작은 실제로 커밋하고 끝나면 데이터를 지우는 테스트로 따로 검증한다. `RehearsalAnalysisConcurrencyTest` 가 그 테스트다.

부하 테스트는 k6 스크립트로 돌린다.

```bash
MOCK_DELAY_SECONDS=10 python3 tools/mock-ai-server.py
ANALYSIS_VUS=40 k6 run tools/load/async-isolation.js
SYNC_VUS=60 k6 run tools/load/sync-pressure.js
```

## 코드 리뷰

백엔드를 혼자 맡아 리뷰어가 없었다. 그래서 PR 마다 리뷰어 셋을 동시에 돌린다.

| 리뷰어 | 주는 것 | 보는 것 |
|---|---|---|
| review-spec | diff, API 명세, 기술 결정 기록 | 명세대로 구현됐는가 |
| review-correctness | diff 와 코드만 | 실제로 올바르게 동작하는가 |
| review-security | diff 와 코드만 | 보안과 운영 사고로 이어지는가 |

둘에게는 일부러 명세를 주지 않는다. 명세를 알면 명세대로 됐는지만 확인하고 넘어가기 쉽기 때문이다. 판정은 머지 가능과 사람 확인 필요 둘로 나오고 셋 중 가장 높은 등급을 따른다.

이미 머지된 PR 에 돌려 보니 석 달 뒤 부하 테스트에서야 드러난 버그를 세 리뷰어가 모두 짚었다. 과정과 결과는 [소급 검증 기록](docs/review/2026-12-retro.md)에 있다.

정의는 `.claude/agents/` 에 있다.

## 문서

| 문서 | 내용 |
|---|---|
| [기술 결정 기록](docs/decisions.md) | 스택과 구조를 고른 이유와 포기한 것 |
| [API 명세 스냅샷](docs/spec/api.md) | 엔드포인트 목록과 에러 코드 규칙 |
| [성능 검증 기록](docs/perf/async-isolation.md) | 부하 측정 조건과 결과, 수정 내용 |
| [소급 검증 기록](docs/review/2026-12-retro.md) | 리뷰어 셋을 기존 변경에 돌린 결과 |
| [배포 가이드](deploy/README.md) | 서버 준비와 배포 절차, 리소스 예산 |

## 브랜치와 커밋

- `main` 은 배포 대상이고 직접 푸시하지 않는다
- `develop` 에서 `feat/{이슈번호}-{기능명}` 으로 갈라 작업하고 PR 로 합친다
- 커밋 메시지는 `타입: 작업 내용 #이슈번호` 형식이다
