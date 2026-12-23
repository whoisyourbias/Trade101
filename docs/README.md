# 문서 목차

코드와 함께 바뀌어야 하는 문서만 이 저장소에 둡니다.
기획, 회의록, 일정은 Notion에서 관리하며 여기에는 링크만 남깁니다.

- Notion 팀스페이스: https://app.notion.com/p/PJT-fce2f7e9de6e823db086818f58b5b77f

## 최종 보고서

- [Trade101 보고서 원고와 검토 순서](report/README.md) · 50쪽 구성, [AI 문항 검증과 수정 전후 비교](report/questions.md), 구현·검증 근거

## 폴더 설명

| 폴더 | 내용 |
|---|---|
| [convention/](convention/) | 협업 규칙. `git.md`(이슈, 브랜치, 커밋, PR 흐름). `backend.md`, `frontend.md`는 각 세팅 이슈에서 추가 |
| [design/](design/) | 기능·구조 설계 문서. 파일명 `YYYY-MM-DD-<주제>-design.md` |
| [plans/](plans/) | 구현 계획. 파일명 `YYYY-MM-DD-<주제>-plan.md` |
| [verification/](verification/) | 기능별 검증 방법과 실행 결과, 남은 확인 사항 |
| [api/](api/) | 우리 API 규약(`api-spec.md`, 백엔드 세팅 이슈에서 추가)과 키움 API 정리(`kiwoom/`) |
| [db/](db/) | ERD와 테이블 설명. [DB 및 ERD 컨벤션](convention/db.md). 스키마 원본은 Flyway 마이그레이션 |
| [setup/](setup/) | 로컬 실행 방법([local.md](setup/local.md))과 스테이징 운영([staging.md](setup/staging.md)) |

## 서비스 API 명세

- [공통 API 규약](api/api-spec.md)

## 외부 API 명세

- [키움증권 API 탐색 가이드](api/kiwoom/README.md) · [전체 API 색인](api/kiwoom/INDEX.md)

## 기능 설계

- [계좌·주문 API 요구사항 결정](design/2026-12-08-account-order-requirements-design.md): 이슈 #28의 주문 유형, 거래소, 잔고·예수금, 조회 페이징과 주문 로그 정책. HTTP 계약 설계 참고는 부록에 보관

- [미체결 주문 가격 정정·취소 설계](design/2026-12-17-order-amend-cancel-design.md) · #103 API, 주문 로그·멱등성, 키움 결과 판정과 검증 계획

- [모의투자 매수·매도 주문 기능 설계](design/2026-12-18-stock-order-placement-design.md): 이슈 #138의 주문 패널, API 연동, 재시도 정책 및 인수 테스트 시나리오.

- [AI 튜터 MVP 설계](design/2026-12-19-ai-tutor-design.md): 튜토리얼·퀴즈·추천·질의응답 구조와 #157 완료·퀴즈 구현 결정.

- [AI 학습 리포트 전환 설계](design/2026-12-21-ai-tutor-redesign.md) · #164 학습 목표, 튜토리얼 18개 구성, 개념별 학습 평가, 리포트 발행 정책과 화면 흐름
- [튜토리얼 실습과 완료 판정 명세](design/2026-12-22-tutorial-answer-steps-design.md) · #170 자료 10종, 답변 제출과 재시도, 회차별 결과 및 화면 검증 기준

- [튜토리얼 가상 계좌 손익 지표](design/2026-12-22-tutorial-portfolio-pnl-design.md) · #171 체결 기준, 평가 시점, 잔고와 답변의 표시 단위 제안

- [튜토리얼 가상 계좌 손익 구현 계획](plans/2026-12-22-tutorial-portfolio-pnl-plan.md) · #171 체결·평가·잔고 응답·채점 연동 순서와 검증 기준

- [기본 용어·주문·결제·차트 콘텐츠 설계](design/2026-12-22-tutorial-content-design.md) · #166 수업 14개의 학습 목표와 문항 배정, 퀴즈 통과와 개념 숙달, 기존 수업 보관
- [튜토리얼 콘텐츠 전환과 검증 계획](plans/2026-12-22-tutorial-content-plan.md) · #166 적용 순서, 공개 자료와 문구 리뷰, 회원 API 재현 및 경계 사례
- [튜토리얼 단계 안내와 콘텐츠 가독성 설계안](design/2026-12-22-tutorial-step-guidance-design.md) · 시연 후속 제안. #168 화면 안내와 #181 지문 가독성, #182 문항 큐레이션의 범위
- [AI 튜터 학습·리포트 화면 설계](design/2026-12-22-ai-tutor-screens-design.md) · #168 화면 구성, 실습 기록과 오류 처리, API 연결, 리포트 임시 계약과 남은 작업
- [스테이징 1단계 배포 설계](design/2026-12-22-staging-deploy-design.md) · #89 앱 서버 한 대와 RDS 구성, 비밀값 전달과 배포 방식
- [AI 학습 리포트 발행 설계](design/2026-12-22-ai-learning-report-design.md) · #167 발행 정책, 이력 변경 판정, `learning_reports` 저장 구조, LLM 입출력 형식과 검증
- [GMS 구조화 응답 확장 설계](design/2026-12-22-gms-structured-response-design.md) · #167 `GmsTextClient` 확장 결정(Spring AI 비교), 지시문·JSON 스키마 요청, 호출별 입력 상한, 파싱 책임

## 검증 기록

- [모의투자 주문 패널](verification/stock-order-placement.md) · #138 인수 시나리오 및 회귀 검증

- [키움 모의투자 잔고 변경 이벤트](verification/kiwoom-holding-update.md) · #124 매수·보유·매도 구간의 `04` 관찰
- [미체결·체결 조회](verification/kiwoom-order-query.md): 이슈 #101 자동 검증과 실제 모의투자 미검증 항목
- [종목 검색 목록 수집](verification/stock-search.md) · #137 코스피·코스닥 수집 건수와 ETF 포함 여부

- [튜토리얼 완료·퀴즈](verification/tutor-completion-quiz.md) · #157 저장·채점·동시 제출·Swagger·로컬 HTTP 확인
- [기본 용어·주문·결제·차트 수업 검증](verification/tutor-content.md) · #166 활성 수업 14개, 기존 수업 3개 보관, 평가·화면 연동 결과
- [개념별 학습 평가](verification/concept-learning-evaluation.md) · #172 평가 계약, 실제 콘텐츠 기대 결과와 회귀 검증
- [AI 튜터 학습·리포트 화면](verification/ai-tutor-screens.md) · #168 자동 검사, 로컬 연동과 표시 시간, 남은 확인
- [AI 튜터 문항 큐레이션](verification/tutor-curation/README.md) · #184 수업 18개, 독립 문항 102개, 가상 학습자 12종의 평가 기록과 대시보드
- [스테이징 배포 파일](verification/staging-deploy.md) · #89 가짜 서버와 실제 AWS에서 배포, 복구, 키움 연결 확인
- [AI 학습 리포트](verification/ai-learning-report.md) · #167 생성·조회, 실패 처리와 저장본 재사용, 자동 검증 및 후속 범위
- [AI 학습 리포트 문장 품질](verification/ai-learning-report-quality.md) · #167 실제 GMS 리포트의 LLM 평가 결과와 비슷한 문항 혼동 한계
- [튜토리얼 개념 영상 18편](verification/tutor-intro/README.md) · #185 수업별 영상·대본·자막과 A형 제작 및 재생 검증

## 연동 검증 도구

- [모의투자 주문 응답 수집](verification/kiwoom-order-probe.md): 이슈 #102. 케이스 선택 실행, 응답 기록과 자동 중단
- [모의투자 정정·취소 거절 응답](verification/kiwoom-amend-cancel-probe.md): 이슈 #103·#139. 장중 거절 응답과 서비스 오류 매핑 근거

- [매수·매도 주문 실행](verification/kiwoom-order-placement.md): #102 주문 로그·중복 제출·결과 판정 검증과 별도 모의투자 실행
