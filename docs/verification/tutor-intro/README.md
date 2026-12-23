# 튜토리얼 개념 영상 18편

[#185](https://github.com/whoisyourbias/Trade101/issues/185)에서 5개 그룹 18개 수업에 맞춰 리뉴얼 A형 영상 18편을 제작했다. 총 길이는 17분 36초다. 수업 화면에서의 재생, 건너뛰기, 다시 보기와 실습 상태 보존은 [#195](https://github.com/whoisyourbias/Trade101/issues/195)에서 다룬다.

## 제작물과 연동 기준

- [영상 목록](../../../scripts/tutor-intro/media/introVideos.json)은 수업 ID를 키로 사용한다. 예를 들어 `tutorial-1-1`의 `url`은 공개 CloudFront MP4 주소이고 `seconds`는 초 단위 길이다.
- 수업 ID에서 `tutorial-`을 뺀 값으로 [미디어 폴더](../../../scripts/tutor-intro/media)의 하위 폴더를 찾는다. `1-1/poster.jpg`는 시작 화면이고 `1-1/ko.vtt`는 한국어 자막이다.
- MP4는 비공개 S3에 두고 CloudFront로 재생한다. 저장소에는 영상 파일, 원본 녹음, 음성 생성용 데이터를 포함하지 않는다.

## 첫 실습 연동과 검증 (#195)

[수업 화면](../../../frontend/src/views/tutor/TutorTutorialView.vue)은 상세 응답의 `id`로 [게시 목록과 포스터·자막](../../../frontend/src/views/tutor/introVideo.ts)을 찾는다. Vite와 Docker가 같은 미디어 폴더를 읽으므로 저장소 루트에서 `docker build -f frontend/Dockerfile .`을 실행한다. 빌드에는 포스터와 한국어 WebVTT가 각각 18개 들어간다. MP4는 재생할 때 CloudFront에서 요청한다.

- 4-1부터 4-4까지는 기존 안내를 넘긴 뒤, 나머지는 수업을 열면 첫 실습 전에 개념 영상이 보인다. 영상이 없는 수업은 실습을 바로 연다.
- 영상 옆에서 현재 문장을 강조한다. 자막을 선택하면 그 장면부터 재생한다. 영상 안에 자막과 단계가 있어 화면에 자막을 덧씌우거나 영상 아래에 단계를 반복하지 않는다. 좁은 화면은 영상, 실습 버튼, 자막 순서다.
- 재생 중에도 **바로 실습하기**를 누르면 영상이 멈추고 실습 지문으로 초점이 이동한다. **개념 영상 다시 보기**를 닫으면 버튼으로 초점이 돌아간다. 이전 입력과 판정을 보존하기 위해 실습 폼은 화면에서만 숨긴다. 시청 여부는 서버에 전송하지 않는다.

### 2026-12-23 로컬 확인

Chrome과 로컬 Spring 서버, 별도 MySQL에서 확인했다. 테스트 회원은 이 DB에 준비하고 실제 로그인 API로 세션을 열었다. 회원가입 메일 발송, 실제 키움 계좌, 스테이징 배포는 검증 범위에서 제외했다.

| 확인 방법 | 결과 |
|---|---|
| 활성 수업별로 포스터 원본, 표시 시간, 자막 문장, 중간 문장 선택 후 재생 위치 비교 | 1,366px와 390px에서 각각 18개 수업 통과. CloudFront 구간 응답은 206 |
| 키보드 재생·일시 정지·탐색, 영상 종료 후 진입, 다시 보기에서 Esc, MP4 요청 한 번 차단 | 초점 복귀, 오류 중 실습 진입, 재시도 후 재생 확인. 영상 조작으로 추가 제출 없음 |
| 1-1과 1-2를 회원별로 시청·다시 보기와 건너뛰기로 나눠 같은 답과 주문으로 완료하고 퀴즈 제출 | 요청 본문, 시도 횟수, 판정, 잔고, 피드백이 동일. 식별자와 시각을 제외한 완료 2건, 단계 9건, 퀴즈 2건, 문항 응답 7건이 회원 간 일치 |
| `frontend`에서 `npm run lint:check`, `npm run test:unit -- --run`, `npm run build` | 모두 통과. [영상 매핑](../../../frontend/src/views/tutor/__tests__/introVideo.spec.ts)과 [화면 전환](../../../frontend/src/views/tutor/__tests__/TutorTutorialView.spec.ts) 12개를 포함해 666개 테스트 성공 |

## 영상과 대본

수업 번호를 누르면 CloudFront의 MP4가 열린다. 대본은 각 파일의 `captions`에 있고 `scenes`에 장면별 강조 문구와 그림이 있다. 영상에서는 가상 사례로 개념을 익힌다. 실습 제목의 금액, 수량, 날짜나 가격 변동 방향이 예시와 다르면 영상 상단에는 개념을 표시한다. 수업 제목과 원래 문항, 답안 및 채점 기준은 유지했다.

| 영상 | 연결 실습 | 설명하는 개념 | 길이 | 자료 |
|---|---|---|---:|---|
| [1-1](https://d3midbnymaeziq.cloudfront.net/tutorials/1-1/d5689833450e33a330725b164d88b0a3af62b898a071b9900cfb7d488c56330f.mp4) | 생애 첫 주식 거래 | 현재가·수량·매수와 매도 | 65초 | [대본](../../../scripts/tutor-intro/lessons/1-1.js) · [자막](../../../scripts/tutor-intro/media/1-1/ko.vtt) |
| [1-2](https://d3midbnymaeziq.cloudfront.net/tutorials/1-2/575772830b49ae2778522835a5fe273ae553eae75d7bcae58d58d1b47e20f3d9.mp4) | 오늘 주가가 5% 올랐다는 의미 | 전일 종가와 등락률 | 40초 | [대본](../../../scripts/tutor-intro/lessons/1-2.js) · [자막](../../../scripts/tutor-intro/media/1-2/ko.vtt) |
| [2-1](https://d3midbnymaeziq.cloudfront.net/tutorials/2-1/746e8ce1e72d717af549ab6ef2ea070f3b74d549421c2a7954e4762381bf1f12.mp4) | 원하는 가격에 살까, 지금 바로 살까? | 호가·지정가와 시장가 | 65초 | [대본](../../../scripts/tutor-intro/lessons/2-1.js) · [자막](../../../scripts/tutor-intro/media/2-1/ko.vtt) |
| [2-2](https://d3midbnymaeziq.cloudfront.net/tutorials/2-2/e775d1d351d6085cb7eecde9b2b9f4710ce1e194b9439a6f4e41a1f29aa8ce23.mp4) | 주문했는데 주식이 안 보여요 | 접수·부분 체결·미체결 | 38초 | [대본](../../../scripts/tutor-intro/lessons/2-2.js) · [자막](../../../scripts/tutor-intro/media/2-2/ko.vtt) |
| [2-3](https://d3midbnymaeziq.cloudfront.net/tutorials/2-3/a938d9f1607c99719670d284137022352762e3b5ce02d40d76da32d1870bf1f4.mp4) | 잘못 넣은 주문은 어떻게 할까? | 정정과 취소 가능 수량 | 42초 | [대본](../../../scripts/tutor-intro/lessons/2-3.js) · [자막](../../../scripts/tutor-intro/media/2-3/ko.vtt) |
| [2-4](https://d3midbnymaeziq.cloudfront.net/tutorials/2-4/6480791b004ff05696bb88beb7067d6908630906f4e2bab72e2705f61dea33a4.mp4) | 10주 있는데 왜 5주를 못 팔까? | 보유 수량과 매도 가능 수량 | 65초 | [대본](../../../scripts/tutor-intro/lessons/2-4.js) · [자막](../../../scripts/tutor-intro/media/2-4/ko.vtt) |
| [2-5](https://d3midbnymaeziq.cloudfront.net/tutorials/2-5/31105d209de95eb8bb23c65c23cb536f89c92a6a38e9495564732ce0954f0375.mp4) | 주문가격을 잘못 입력했어요 | 매수·매도 지정가와 체결 가격 | 65초 | [대본](../../../scripts/tutor-intro/lessons/2-5.js) · [자막](../../../scripts/tutor-intro/media/2-5/ko.vtt) |
| [3-1](https://d3midbnymaeziq.cloudfront.net/tutorials/3-1/8dcb894819bf1273b6a75c633b0ec2735c5f43f5384c83986c26b02811054965.mp4) | 돈은 있는데 왜 주문이 안 될까? | 예수금·증거금·주문 가능 금액 | 65초 | [대본](../../../scripts/tutor-intro/lessons/3-1.js) · [자막](../../../scripts/tutor-intro/media/3-1/ko.vtt) |
| [3-2](https://d3midbnymaeziq.cloudfront.net/tutorials/3-2/f813674cf4e0ed0f37a18a14447c0f599ec7a63b3479b45cf971c5a36529dd5e.mp4) | 더 비싸게 팔았는데 왜 손해일까? | 매매 차익과 거래 비용 | 65초 | [대본](../../../scripts/tutor-intro/lessons/3-2.js) · [자막](../../../scripts/tutor-intro/media/3-2/ko.vtt) |
| [3-3](https://d3midbnymaeziq.cloudfront.net/tutorials/3-3/4606f0cd1536ec9a4a514f34240c3d53d5eaf1e08db2c997e7509c4ee4e17766.mp4) | 금요일에 판 주식, 언제 돈이 들어올까? | 주식 매도와 대금 결제일 | 64초 | [대본](../../../scripts/tutor-intro/lessons/3-3.js) · [자막](../../../scripts/tutor-intro/media/3-3/ko.vtt) |
| [3-4](https://d3midbnymaeziq.cloudfront.net/tutorials/3-4/62724d09bb343a7843e0502bc969513847bdbaf7d12b50bb7584a233764351cc.mp4) | 판 돈으로 다른 주식을 바로 살 수 있을까? | 주문 가능 금액과 출금 가능 금액 | 44초 | [대본](../../../scripts/tutor-intro/lessons/3-4.js) · [자막](../../../scripts/tutor-intro/media/3-4/ko.vtt) |
| [4-1](https://d3midbnymaeziq.cloudfront.net/tutorials/4-1/3de803011cdaf83490385c3da14454758ea6ecac25264e45edf1d7e82fedb4b2.mp4) | 내 주식은 지금 얼마일까? | 평균 단가·평가 금액·총자산 | 48초 | [대본](../../../scripts/tutor-intro/lessons/4-1.js) · [자막](../../../scripts/tutor-intro/media/4-1/ko.vtt) |
| [4-2](https://d3midbnymaeziq.cloudfront.net/tutorials/4-2/40e12f065db3c24faba73ace40c604df6806d41018387a1d0490f8ee04e55fb5.mp4) | 수익이 났는데 내 돈이 아닌가요? | 평가손익과 실현손익 | 65초 | [대본](../../../scripts/tutor-intro/lessons/4-2.js) · [자막](../../../scripts/tutor-intro/media/4-2/ko.vtt) |
| [4-3](https://d3midbnymaeziq.cloudfront.net/tutorials/4-3/dc67f2f14b99b9001ed1b5f567ac000a881c8dcf480bdcda987c5cabdd847c43.mp4) | 반토막 난 주식은 50% 오르면 회복될까? | 하락과 반등, 원금 회복에 필요한 상승률 | 66초 | [대본](../../../scripts/tutor-intro/lessons/4-3.js) · [자막](../../../scripts/tutor-intro/media/4-3/ko.vtt) |
| [4-4](https://d3midbnymaeziq.cloudfront.net/tutorials/4-4/d41b966ded7412ab1daca398c7e57f1c01e5e980acebf9a02603fbe73436ca46.mp4) | +20%와 −20%인데 왜 손해일까? | 종목별 비중과 총수익률 | 72초 | [대본](../../../scripts/tutor-intro/lessons/4-4.js) · [자막](../../../scripts/tutor-intro/media/4-4/ko.vtt) |
| [5-1](https://d3midbnymaeziq.cloudfront.net/tutorials/5-1/8965907bb7b7aa7611e096151782e613ff512e096d47ba9d9ccb9984b0785aac.mp4) | 음봉인데 주가가 올랐다고? | 일봉과 전일 대비 등락률 | 71초 | [대본](../../../scripts/tutor-intro/lessons/5-1.js) · [자막](../../../scripts/tutor-intro/media/5-1/ko.vtt) |
| [5-2](https://d3midbnymaeziq.cloudfront.net/tutorials/5-2/0261192aa5d8a48cda880a900eeb6fd5c5331d0fe284b63f07b37c5198b3b324.mp4) | 차트에서 가격 외에 무엇을 볼 수 있을까? | 거래량과 이동평균선 | 44초 | [대본](../../../scripts/tutor-intro/lessons/5-2.js) · [자막](../../../scripts/tutor-intro/media/5-2/ko.vtt) |
| [5-3](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4) | 매일 양봉인데 주봉은 음봉? | 일봉과 주봉의 방향, 5일선의 변화 | 72초 | [대본](../../../scripts/tutor-intro/lessons/5-3.js) · [자막](../../../scripts/tutor-intro/media/5-3/ko.vtt) |

## 실습·퀴즈에서 이어지는 보강 구간

[수업 원본](../../../backend/src/main/resources/tutor/tutorials)의 독립 실습 61개와 퀴즈 41개를 같은 수업 영상의 대본과 대조했다. 안내 10개와 따라 하기 16개는 제외했다. 문제와 다른 숫자나 날짜를 쓰더라도 풀이에 필요한 기준과 적용 방법을 해당 영상에서 확인할 수 있는지 살폈다.

기존 설명으로 연결된 71문항은 유지했다. 29문항에는 적용 과정을 보강했다. 설명이 빠졌던 4-4 퀴즈 3번과 5-3 실습 5번에는 사례를 새로 넣었다. 아래 12편을 다시 만들고 1-2, 2-2, 2-3, 3-4, 4-1, 5-2는 영상과 자막을 그대로 썼다.

문항 ID를 누르면 해당 예시 구간이 열린다. 문항 ID는 수업 JSON에서 가져왔고, 하이픈으로 시작하는 버전 표시는 생략했다.

| 수업 | 보강한 실습 | 보강한 퀴즈 | 영상에서 설명하는 내용 |
|---|---|---|---|
| 1-1 | [s5](https://d3midbnymaeziq.cloudfront.net/tutorials/1-1/d5689833450e33a330725b164d88b0a3af62b898a071b9900cfb7d488c56330f.mp4#t=37.46,47.12) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/1-1/d5689833450e33a330725b164d88b0a3af62b898a071b9900cfb7d488c56330f.mp4#t=32.36,41.47) · [q2](https://d3midbnymaeziq.cloudfront.net/tutorials/1-1/d5689833450e33a330725b164d88b0a3af62b898a071b9900cfb7d488c56330f.mp4#t=37.46,47.12) | 평가금액으로 한 주 가격을 구하고, 보유량과 목표의 차이로 매수와 매도를 정한다. |
| 2-1 | [s2](https://d3midbnymaeziq.cloudfront.net/tutorials/2-1/746e8ce1e72d717af549ab6ef2ea070f3b74d549421c2a7954e4762381bf1f12.mp4#t=45.45,60.34) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/2-1/746e8ce1e72d717af549ab6ef2ea070f3b74d549421c2a7954e4762381bf1f12.mp4#t=45.45,60.34) | 시장가로 팔 때 가장 높은 매수호가부터 잔량을 확인하고 다음 가격으로 넘어간다. |
| 2-4 | [s6](https://d3midbnymaeziq.cloudfront.net/tutorials/2-4/6480791b004ff05696bb88beb7067d6908630906f4e2bab72e2705f61dea33a4.mp4#t=34.65,53.39) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/2-4/6480791b004ff05696bb88beb7067d6908630906f4e2bab72e2705f61dea33a4.mp4#t=21.79,61.92) | 매도 대기만 합산한다. 일부 취소가 확인되면 보유 수량은 같고 새로 팔 수 있는 수량이 늘어난다. |
| 2-5 | [s3](https://d3midbnymaeziq.cloudfront.net/tutorials/2-5/31105d209de95eb8bb23c65c23cb536f89c92a6a38e9495564732ce0954f0375.mp4#t=53.17,62.06) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/2-5/31105d209de95eb8bb23c65c23cb536f89c92a6a38e9495564732ce0954f0375.mp4#t=40.42,53.06) · [q2](https://d3midbnymaeziq.cloudfront.net/tutorials/2-5/31105d209de95eb8bb23c65c23cb536f89c92a6a38e9495564732ce0954f0375.mp4#t=43.42,53.06) · [q3](https://d3midbnymaeziq.cloudfront.net/tutorials/2-5/31105d209de95eb8bb23c65c23cb536f89c92a6a38e9495564732ce0954f0375.mp4#t=47.49,62.06) | 매수·매도 지정가의 의미와 먼저 낸 주문 가격을 짚고, 추가 체결 뒤 취소 수량을 다시 계산한다. |
| 3-1 | [d](https://d3midbnymaeziq.cloudfront.net/tutorials/3-1/8dcb894819bf1273b6a75c633b0ec2735c5f43f5384c83986c26b02811054965.mp4#t=48.85,59.36) | [q2](https://d3midbnymaeziq.cloudfront.net/tutorials/3-1/8dcb894819bf1273b6a75c633b0ec2735c5f43f5384c83986c26b02811054965.mp4#t=36.14,54.21) | 주문 가능액이 부족할 때 한 주, 두 주, 전량을 취소한 결과를 비교한다. |
| 3-2 | [s1](https://d3midbnymaeziq.cloudfront.net/tutorials/3-2/f813674cf4e0ed0f37a18a14447c0f599ec7a63b3479b45cf971c5a36529dd5e.mp4#t=33.47,60.68) · [s2](https://d3midbnymaeziq.cloudfront.net/tutorials/3-2/f813674cf4e0ed0f37a18a14447c0f599ec7a63b3479b45cf971c5a36529dd5e.mp4#t=33.47,56.49) | 없음 | 가상 세율을 매도 대금에 곱하고 수수료와 함께 차감한다. 손실 거래와 같은 가격에 사고판 거래도 짚는다. |
| 3-3 | [s3](https://d3midbnymaeziq.cloudfront.net/tutorials/3-3/4606f0cd1536ec9a4a514f34240c3d53d5eaf1e08db2c997e7509c4ee4e17766.mp4#t=31.38,45.13) · [s4](https://d3midbnymaeziq.cloudfront.net/tutorials/3-3/4606f0cd1536ec9a4a514f34240c3d53d5eaf1e08db2c997e7509c4ee4e17766.mp4#t=31.38,59.24) | 없음 | 기존 출금 가능액에 각각의 매도 대금이 더해지는 날짜를 따로 표시한다. |
| 4-2 | [s10](https://d3midbnymaeziq.cloudfront.net/tutorials/4-2/40e12f065db3c24faba73ace40c604df6806d41018387a1d0490f8ee04e55fb5.mp4#t=36.04,61.1) | 없음 | 두 번의 매도에서 확정된 손익을 합치고 남은 주식의 평가손익을 구분한다. |
| 4-3 | [s4](https://d3midbnymaeziq.cloudfront.net/tutorials/4-3/dc67f2f14b99b9001ed1b5f567ac000a881c8dcf480bdcda987c5cabdd847c43.mp4#t=42.66,60) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/4-3/dc67f2f14b99b9001ed1b5f567ac000a881c8dcf480bdcda987c5cabdd847c43.mp4#t=42.66,65.58) | 원금에서 현재 가치를 뺀 뒤, 그 부족분을 현재 가치로 나눠 원금 회복에 필요한 상승률을 구한다. |
| 4-4 | [s4](https://d3midbnymaeziq.cloudfront.net/tutorials/4-4/d41b966ded7412ab1daca398c7e57f1c01e5e980acebf9a02603fbe73436ca46.mp4#t=33.9,48.46) · [s10](https://d3midbnymaeziq.cloudfront.net/tutorials/4-4/d41b966ded7412ab1daca398c7e57f1c01e5e980acebf9a02603fbe73436ca46.mp4#t=48.64,71.75) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/4-4/d41b966ded7412ab1daca398c7e57f1c01e5e980acebf9a02603fbe73436ca46.mp4#t=33.9,48.46) · [q3](https://d3midbnymaeziq.cloudfront.net/tutorials/4-4/d41b966ded7412ab1daca398c7e57f1c01e5e980acebf9a02603fbe73436ca46.mp4#t=48.64,67.7) | 현금을 포함할 때와 뺄 때의 비중을 비교한다. 절반 매도 후 총자산, 주식 비중, 두 종류의 손익을 확인한다. |
| 5-1 | [s4](https://d3midbnymaeziq.cloudfront.net/tutorials/5-1/8965907bb7b7aa7611e096151782e613ff512e096d47ba9d9ccb9984b0785aac.mp4#t=39.06,67.48) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/5-1/8965907bb7b7aa7611e096151782e613ff512e096d47ba9d9ccb9984b0785aac.mp4#t=53.59,67.48) · [q2](https://d3midbnymaeziq.cloudfront.net/tutorials/5-1/8965907bb7b7aa7611e096151782e613ff512e096d47ba9d9ccb9984b0785aac.mp4#t=34.97,67.48) | 시가와 종가로 봉의 색을 판단하고, 두 거래일의 종가를 비교해 전일 대비 방향을 판단한다. |
| 5-3 | [s5](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=45.36,67.7) · [s6](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=29.75,45.06) | [q1](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=45.36,71.71) · [q2](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=29.75,45.06) | 5일선에서 교체되는 종가와, 장중 상승에도 다음 날 낮게 시작해 주봉이 하락하는 예를 보여 준다. |

3-2의 0.1%는 영상 속 가상 거래에만 적용한 세율이다. 실습에서는 각 문제에 제시한 조건으로 다시 계산한다.

## 화면과 학습 내용

A형은 왼쪽에서 [개념](../../../backend/src/main/resources/tutor/concepts.json)을 설명하고 오른쪽에서 가상 거래를 보여 준다. [공통 템플릿](../../../scripts/tutor-intro/template.js)은 [앱 CSS](../../../frontend/src/assets/main.css)의 글꼴과 색상, 앱 로고를 사용한다. [화면 캡처](../../../scripts/tutor-intro/appPanels.js)는 Chrome에서 실제 주문서, 자료 표, 가상 계좌, 캔들 차트, 자산 그래프에 가상 데이터를 넣고 강조할 요소의 위치를 읽는다. 영상별 계산 과정과 그림은 같은 화면 안에 그린다. 앱 화면이나 스타일이 바뀌면 영상을 다시 렌더링해야 한다.

[1-1 장면과 대본](../../../scripts/tutor-intro/lessons/1-1.js)에서는 가상 주식 별콩의 한 주 가격을 4,500원으로 고정한다. 거래 비용은 0원이며 주문을 전량 체결하는 예시다. 영상 속 현금은 실습 잔고를 뜻한다. 매수 체결 후 평가금액을 보유 수량으로 나눠 현재가를 구한다. 두 주를 가진 상태에서 목표가 네 주일 때와 한 주일 때 필요한 주문을 비교한다. 이어서 한 주를 매도하고 보유 수량을 여섯 주로 늘리려면 어떤 주문이 필요한지 묻는다. 제작 중 실제 주문이나 회원 API를 호출하지 않는다.

| 장면 | 현금 | 보유 수량 |
|---|---:|---:|
| 시작 | 27,000원 | 0주 |
| 26초에 2주 매수 체결 | 18,000원 | 2주 |
| 55.4초에 1주 매도 체결 | 22,500원 | 1주 |

각 수업의 대본 파일에 참고 자료를 기록했다. 1-1은 2026-12-23에 수업 원본과 한국거래소 [호가 안내](https://regulation.krx.co.kr/contents/RGL/03/03010100/RGL03010100T3.jsp) 색인을 대조했다. 매매 절차는 2026-12-22 [문항 검토 자료 R1](../tutor-curation/runs/2026-12-22-v2/sources.json)도 참고했다.

## 재현과 게시

Node.js 24.12 이상, Chrome, FFmpeg, FFprobe, Pretendard TTF를 사용한다. 글꼴을 찾지 못하면 FONT_DIR에 글꼴 폴더를 지정한다. 저장소 루트에서 다음 명령을 실행한다. 영상이 바뀌면 음성 길이도 달라진다. 이전 음원을 재사용하지 않도록 공개 MP4의 파일명에 맞춰 AAC 트랙을 보관한다.

```sh
npm --prefix frontend ci
cd scripts/tutor-intro
npm ci
mkdir -p .local
url=$(node -p "require('./media/introVideos.json')['tutorial-1-1'].url")
audio=".local/$(basename "$url" .mp4).m4a"
if [ ! -f "$audio" ]; then
  ffmpeg -i "$url" -vn -c:a copy "$audio"
fi
npm run render -- 1-1 --frames 9 14 22 29 35 39 43 46 50 57 61
npm run render -- 1-1 "$audio"
npm run check -- 1-1
```

- PNG와 MP4는 `.local/`에 남는다. 전체 렌더링은 [포스터](../../../scripts/tutor-intro/media/1-1/poster.jpg)와 [한국어 자막](../../../scripts/tutor-intro/media/1-1/ko.vtt)을 함께 갱신한다.
- WAV를 새로 넣을 때에는 [음량 처리](../../../scripts/tutor-intro/narration.js)에서 모노로 변환하고 두 차례 계측해 1-1 기준 음량으로 맞춘다. 기존 MP4에서 추출한 M4A는 AAC 트랙을 그대로 사용한다.
- AWS에 게시할 때만 같은 폴더에서 `npm run publish-video -- 1-1`을 실행한다. [게시 스크립트](../../../scripts/tutor-intro/publish.js)는 서울 리전의 [trade101-tutor-video 스택](../../../deploy/tutor-video/stack.yml)을 조회하고 MP4의 SHA-256을 파일명으로 사용한다. S3 체크섬과 CloudFront의 [부분 요청](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/RangeGETs.html)을 확인한 뒤 영상 목록을 갱신한다. 이전 링크는 유지된다. 영상 게시만으로 수업 화면이 바뀌지는 않는다.
- 전용 버킷은 공개 접근을 차단하고 암호화와 버전 관리를 사용한다. 해당 CloudFront 배포만 OAC로 `tutorials/*/*.mp4`를 읽는다. 원본 음성이나 회원 데이터는 업로드하지 않는다. 배포 계정은 스택 조회 및 해당 버킷의 목록 조회와 영상 읽기·쓰기로 권한을 제한한다.
- 스택을 삭제해도 버킷은 남는다. 보관 및 전송 비용은 [S3 요금](https://aws.amazon.com/s3/pricing/)과 [CloudFront 요금](https://aws.amazon.com/cloudfront/pricing/)을 참고한다. 접근 로그, CloudTrail 데이터 이벤트 및 CloudWatch 경보는 이 스택에 포함하지 않는다.

## 18편 일괄 검증

`scripts/tutor-intro`에서 `npm run check -- --all`을 실행한다. [검사 스크립트](../../../scripts/tutor-intro/check.js)가 수업별로 `.local/수업번호.mp4`와 게시 목록의 SHA-256, 수업 제목, 영상 길이, 포스터, 자막 원문과 시각, 프레임, 오디오를 확인한다. 게시 전 변경본 한 편은 `npm run check -- 2-3`처럼 따로 검사한다.

다음 명령은 로컬에 없는 MP4만 내려받는다. 같은 이름으로 이전 파일을 보관하고 있으면 다른 폴더에 옮겨 둔다. 18편을 모두 받으면 약 138 MB가 전송된다.

```sh
mkdir -p .local
node --input-type=module <<'JS'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { createHash } from 'node:crypto'

const videos = JSON.parse(readFileSync('./media/introVideos.json', 'utf8'))
for (const [key, { url }] of Object.entries(videos)) {
  const id = key.slice('tutorial-'.length)
  const file = '.local/' + id + '.mp4'
  if (existsSync(file)) continue
  const res = await fetch(url)
  if (!res.ok) throw new Error(key + ' HTTP ' + res.status)
  const body = Buffer.from(await res.arrayBuffer())
  const sha = createHash('sha256').update(body).digest('hex')
  if (!url.endsWith('/' + id + '/' + sha + '.mp4')) throw new Error(key)
  writeFileSync(file, body, { flag: 'wx' })
}
JS
npm run check -- --all
```

## 2026-12-23 검수 기록

### 대본과 음성

- 리뉴얼 A형의 화면과 기존 가상 화자를 유지했다. 개정 12편의 자막 200개 가운데 82개 구간을 추가하거나 교체했다. 1-1의 ‘한 주의 가격이에요’는 같은 영상의 앞부분에서 가져와 연결했다.
- 보강 음성과 최종 MP4의 해당 구간을 Whisper로 전사하고, 인식이 갈리는 문장은 small과 large-v3-turbo로 비교했다. 4-4는 일부 매도 후 남은 주식의 비중을 화면에 42,000원 ÷ 61,000원과 약 68.85%로 표시하고 음성에서 약 69%로 읽는다.
- 개정 12편의 음원과 최종 AAC를 16 kHz 모노로 디코딩해 자막별 파형을 대조했다. 기존 6편의 파일 해시와 이전 검사 결과를 합친 전체 265개 구간의 최소 코사인 유사도는 0.9984 이상이다. 이 수치는 인코딩 전후의 신호 일치도를 나타낸다. 억양, 연결부, 발음의 자연스러움은 직접 청취로 확인하지 못했다.

### 발음을 다시 확인할 구간

금액과 수량은 자막과 화면의 예시를 함께 대조했다. 아래는 자동 전사에서 표기가 갈리거나 녹음을 편집한 구간이다. 시간 링크를 누르면 해당 영상의 문장부터 들을 수 있다.

| 구간 | 대본 | 자동 전사 또는 편집 확인 |
|---|---|---|
| [1-1 · 37.46초](https://d3midbnymaeziq.cloudfront.net/tutorials/1-1/d5689833450e33a330725b164d88b0a3af62b898a071b9900cfb7d488c56330f.mp4#t=37.46,41.47) | 한 주의 가격이에요 | 기존 녹음을 이은 뒤 문장 전체가 대본과 일치했다. |
| [1-2 · 4.39초](https://d3midbnymaeziq.cloudfront.net/tutorials/1-2/575772830b49ae2778522835a5fe273ae553eae75d7bcae58d58d1b47e20f3d9.mp4#t=4.39,8.42) | 6,000원에 | 6,000원의 |
| [2-1 · 45.45초](https://d3midbnymaeziq.cloudfront.net/tutorials/2-1/746e8ce1e72d717af549ab6ef2ea070f3b74d549421c2a7954e4762381bf1f12.mp4#t=45.45,49.9) | 매수호가 | ‘매수 효과’로도 인식됐다. 호가 용어를 준 문장 단위 검사에서는 두 모델 모두 ‘매수호가’로 전사했다. |
| [2-4 · 39.47초](https://d3midbnymaeziq.cloudfront.net/tutorials/2-4/6480791b004ff05696bb88beb7067d6908630906f4e2bab72e2705f61dea33a4.mp4#t=39.47,43.69) | 넣지 않아요 | 놓지 않아요 |
| [2-4 · 62.07초](https://d3midbnymaeziq.cloudfront.net/tutorials/2-4/6480791b004ff05696bb88beb7067d6908630906f4e2bab72e2705f61dea33a4.mp4#t=62.07,64.77) | 또 한 주를 | 문장만 떼면 ‘또 한 줄을’로도 인식됐다. |
| [3-2 · 7.98초](https://d3midbnymaeziq.cloudfront.net/tutorials/3-2/f813674cf4e0ed0f37a18a14447c0f599ec7a63b3479b45cf971c5a36529dd5e.mp4#t=7.98,12.67) | 10주를 | 10줄을 |
| [4-1 · 29.46초](https://d3midbnymaeziq.cloudfront.net/tutorials/4-1/3de803011cdaf83490385c3da14454758ea6ecac25264e45edf1d7e82fedb4b2.mp4#t=29.46,33.92) | 네 주의 | 내주의 |
| [4-3 · 51초](https://d3midbnymaeziq.cloudfront.net/tutorials/4-3/dc67f2f14b99b9001ed1b5f567ac000a881c8dcf480bdcda987c5cabdd847c43.mp4#t=51,55.89) | 지금 가치 | 지금 같이 |
| [5-1 · 25.84초](https://d3midbnymaeziq.cloudfront.net/tutorials/5-1/8965907bb7b7aa7611e096151782e613ff512e096d47ba9d9ccb9984b0785aac.mp4#t=25.84,29.97) | 음봉 | 은봉으로도 전사됐다. 해당 구간만 재전사하면 ‘음봉’으로 일치한다. |
| [5-3 · 24.57초](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=24.57,29.52) | 위아래 꼬리의 끝은 한 주의 최고가와 최저가예요. | 편집 후 두 속도에서 일치 |
| [5-3 · 45.36초](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=45.36,47.23) | 다른 한 주를 | ‘한 줄을’ 또는 ‘안주를’로 인식됐다. 화면에 11월 23일부터 27일까지의 일봉을 표시했다. |
| [5-3 · 63.08초](https://d3midbnymaeziq.cloudfront.net/tutorials/5-3/fb3164a859bd2fa7b5c3be516b20e2da746aa55675db142641cacccba0f04bdd.mp4#t=63.08,67.7) | 주봉은 음봉이에요 | ‘은봉’으로도 인식됐다. 해당 문장만 전사하면 두 모델 모두 ‘음봉’으로 일치한다. |

### 영상과 공개 재생

- 18편 265장면, H.264 1920 × 1080, 30fps, 총 31,680프레임과 AAC 48 kHz 모노 1,056초를 디코딩했다. 통합 음량은 −20.8~−20.7 LUFS, 최대 피크는 −2.5 dBTP였다. −48 dB 기준 1.5초 이상 연속 무음이나 발화가 빠진 자막 구간은 검출되지 않았다.
- CloudFront에서 받은 18개 전체 파일이 검수본과 일치했다. 구간 요청은 206, 비인증 S3 직접 요청은 모두 403이었다. CloudFront 루트 및 자막·포스터·음성 파일 경로의 요청도 403이었다.
