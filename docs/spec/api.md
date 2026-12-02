# API 명세서 스냅샷

원본은 Notion 의 API 명세서다. 리뷰 때 대조하려고 목록과 목적을 옮겨 둔다. 원본이 바뀌면 같이 고친다.

## 인증

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 카카오 로그인 | /api/v1/auth/kakao/login | POST | 프론트엔드가 카카오 로그인 후 받은 인가 코드를 전달한다. 백엔드는 카카오 서버에서 사용자를 확인하고, 최초 로그인이라면 USERS 레코드를 생성한다. |
| Access Token 재발급 | /api/v1/auth/reissue | POST | HttpOnly 쿠키에 담긴 유효한 Refresh Token을 검증한 뒤 새로운 Access Token을 발급한다. |
| 로그아웃 | /api/v1/auth/logout | POST | |

## 사용자

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 내 회원정보 조회 | /api/v1/users/me | GET | |
| 닉네임 수정 | /api/v1/users/me/nickname | PATCH | |
| 이메일 등록 및 수정 | /api/v1/users/me/email | PUT | 행동 미션 이메일 리포트를 받을 이메일 주소를 등록하거나 기존 주소를 변경한다. 이메일을 등록하는 것만으로 수신 동의가 활성화되지는 않는다. |
| 등록 이메일 삭제 | /api/v1/users/me/email | DELETE | 등록된 이메일을 삭제한다. 이메일을 삭제하면 email_consent도 자동으로 0(false)로 변경한다. 이미 이메일이 없는 경우에도 성공을 반환하는 멱등 API로 처리한다. |
| 행동 미션 이메일 수신 동의 변경 | /api/v1/users/me/email-consent | PATCH | 주간 행동 미션 리포트 이메일 수신 여부를 변경한다. emailConsent=true 요청 시 사용자에게 등록된 이메일이 반드시 있어야 한다. 동의를 거부해도 등록된 이메일 주소는 삭제하지 않는다. |

## 금융정보

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 내 금융정보 조회 | /api/v1/users/me/financial-profile | GET | 인증된 사용자가 저장한 금융정보를 조회한다. 최초 금융정보를 아직 입력하지 않은 사용자는 FP4041을 반환하며, 프론트엔드는 사용자 정보 입력 페이지로 이동시킨다. |
| 내 금융정보 최초 등록 | /api/v1/users/me/financial-profile | POST | 사용자의 금융정보를 최초 1회 저장한다. 이미 금융정보가 등록된 사용자가 다시 요청하면 기존 값을 변경하지 않고 409 Conflict를 반환한다. 모든 필수 필드를 한 번에 전달해야 한다. |

## 가상 연금 설정

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 리허설용 연금계좌 종류 조회 | /api/v1/pension-setups/account-types | GET | 가상 연금계좌 선택 화면에 표시할 3개 계좌의 코드와 설명을 반환한다. 이 데이터는 정적 데이터로 관리할 수 있으며 DB 테이블에 저장하지 않아도 된다. |
| 가상 연금계좌 및 월 납입액 최초 등록 | /api/v1/users/me/pension-setup | POST | 사용자가 선택한 가상 연금계좌 종류와 월 납입액을 최초 1회 저장한다. 백엔드는 동일한 월 납입액을 30년간 납입한다고 가정한 예시 예상금액을 계산해 함께 반환한다. |
| 내 가상 연금 설정 조회 | /api/v1/users/me/pension-setup | GET | 사용자가 최초 리허설에서 선택한 계좌 종류와 월 납입액을 조회한다. 연금 계획 화면에서 현재 가상 설정을 보여줄 때 사용한다. |

## 연금 리허설

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 최초 연금 리허설 시작 | /api/v1/users/me/rehearsals | POST | 인증된 사용자의 금융정보와 가상 연금 설정 존재 여부를 확인하고 IN_PROGRESS 상태의 리허설을 생성한다. 가상 연금 설정에서 계산한 관심 유도용 예상금액을 preview_future_asset에 저장한다. |
| 연금 리허설 상황 6개 조회 | /api/v1/rehearsals/{rehearsalId}/scenarios | GET | 리허설 화면에 표시할 6개 상황과 선택지를 정해진 순서대로 반환한다. currentMonthlyContribution은 사용자의 PENSION_SETUP.monthly_contribution 값을 사용하며, 선택지의 금액 표현도 해당 값에 맞게 서버에서 구성할 수 있다. |
| 리허설 답변 저장 | /api/v1/rehearsals/{rehearsalId}/answers/{scenarioCode} | POST | IN_PROGRESS 상태의 리허설에서 하나의 상황에 대한 선택을 최초 1회 저장한다. 같은 상황의 답변이 이미 존재하면 기존 값을 변경하지 않고 409 Conflict를 반환한다. |
| 리허설 진행 상태와 저장된 답변 조회 | /api/v1/rehearsals/{rehearsalId} | GET | 화면 복귀, 새로고침, AI 분석 대기 중 폴링에 사용한다. ANALYZING 상태에서는 2초 간격으로 조회하고, COMPLETED 또는 FAILED가 되면 폴링을 중단한다. |
| 리허설 답변 제출 및 AI 분석 시작 | /api/v1/rehearsals/{rehearsalId}/complete | POST | 6개 상황의 답변이 모두 존재하는지 검증하고 리허설 상태를 ANALYZING으로 변경한 뒤 AI 서버 분석을 시작한다. 요청 스레드에서 AI 결과를 기다리지 않고 202 Accepted를 반환한다. AI 분석이 완료되면 백엔드는 PENSION_PASSPORT를 저장하고 리허설을 COMPLETED로 변경한다. 실패하면 오류 정보를 기록하고 상태를 FAILED로 변경한다. |
| AI 분석 재시도 | /api/v1/rehearsals/{rehearsalId}/analysis/retry | POST | FAILED 상태의 리허설 분석을 다시 요청한다. 저장된 금융정보, 가상 연금 설정, 리허설 답변을 다시 불러오므로 Request Body에서 분석 데이터를 재전송하지 않는다. 재시도 요청을 정상 접수하면 retry_count를 1 증가시키고 상태를 ANALYZING으로 변경한다. |

## 연금 패스포트

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| 내 연금 패스포트 조회 | /api/v1/users/me/pension-passport | GET | 인증된 사용자의 리허설을 기반으로 생성된 연금 패스포트를 조회한다. 사용자당 하나의 패스포트만 존재하므로 passportId를 요청 Path로 받지 않는다. |

## 연금계획

| API | Endpoint | Method | 목적 |
|---|---|---|---|
| AI 맞춤 연금 계획 생성 및 저장 | /api/v1/users/me/pension-plan | POST | 인증된 사용자의 금융정보, 가상 연금 설정, 완성된 연금 패스포트를 사용해 맞춤 연금 계획 1개를 생성한다. 요청 Body로 분석값을 다시 받지 않으며 서버에 저장된 최신 확정 데이터를 사용한다. 이 API는 AI 호출을 포함하는 동기식 요청이다. MVP에서는 요청 완료까지 화면에 로딩 상태를 표시한다. 타임아웃이나 AI 분석 실패 시 계획을 저장하지 않으며, 사용자는 동일한 API를 다시 호출한다. 이미 연금 계획이 존재하면 새 계획을 생성하지 않고 PN4092를 반환한다. |
| 내 연금 계획 조회 | /api/v1/users/me/pension-plan | GET | 인증된 사용자에게 저장된 연금 계획 1개를 조회한다. 메인 화면의 현재 진행 중인 연금계획 카드와 연금 계획 결과 화면에서 함께 사용한다. |

## 상품 추천

| API | Endpoint | Method |
|---|---|---|
| 맞춤 연금 상품 3개 추천 생성 | /api/v1/users/me/product-recommendations | POST |
| 내 추천 상품 목록 조회 | /api/v1/users/me/product-recommendations | GET |
| 추천 상품 3개 비교 | /api/v1/users/me/product-recommendations/comparison | GET |
| 연금 상품 상세 조회 | /api/v1/pension-products/{productId} | GET |
| 상품 담아두기 | /api/v1/users/me/saved-products/{productId} | POST |
| 내가 담은 상품 목록 조회 | /api/v1/users/me/saved-products | GET |
| 담아둔 상품 취소 | /api/v1/users/me/saved-products/{productId} | DELETE |

## 행동 미션

| API | Endpoint | Method |
|---|---|---|
| 가상 소비내역 분석 및 행동 미션 생성 | /api/v1/users/me/spending-analysis | POST |
| 내 소비 분석 결과 조회 | /api/v1/users/me/spending-analysis | GET |
| 현재 행동 미션 조회 | /api/v1/users/me/behavior-missions/current | GET |
| 행동 미션 시작 | /api/v1/users/me/behavior-missions/{missionId}/start | POST |
| 행동 미션 완료 | /api/v1/users/me/behavior-missions/{missionId}/complete | POST |
| 행동 미션 완료 이력 조회 | /api/v1/users/me/behavior-missions/completions?year=2026 | GET |

## 메인

| API | Endpoint | Method |
|---|---|---|
| 메인페이지 조회 | /api/v1/users/me/home | GET |

## 에러 코드 규칙

`{도메인 2자}{HTTP 상태 3자리}{일련번호 1자리}` 형식이다. 예를 들어 FP4041 은 금융정보 도메인의 404 첫 번째 코드다. 코드의 가운데 세 자리는 실제 응답의 HTTP 상태와 같아야 한다.
