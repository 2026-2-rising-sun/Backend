# Live

책임: 방송·방송 상품·프로모션·채팅·좋아요·실시간 전달.

상품·판매 원본은 Core, 회원 원본은 Member다. 방송 종료가 주문·재고·송출 종료를 직접 처리하는 것은 아니다.

기준: `e5a1b66bf3b06a971b1242dd02bd623e717c2902`의 계약·마이그레이션·주요 상태 변경 코드. 현재 #330 문서 변경은 미커밋이며 업무 코드는 변경하지 않았다. 운영 환경 검증 자료와 구분한다.

## 문서

- [API HTML](api.html) · [계약 YAML](../../../../contracts/api/live-service.yaml)
- [DB ERD 설명](erd.md) · [관계도](erd.html)
- [방송 상태](overview.md) · [시각 자료](overview.html)
- [프로모션 상태](overview.md) · [시각 자료](overview.html)
- [방송 분석 기록](overview.md#live-방송-분석-기록) · [시각 자료](overview.html)
- [판매자 방송 통계](overview.md#live-판매자-방송-통계) · [시각 자료](overview.html)
- [방송 소유자와 관리 범위](overview.md#live-방송-소유자와-관리-범위) · [시각 자료](overview.html)

## 원본·갱신

[구현](../../../../services/live-service/src/main/java) · [마이그레이션](../../../../services/live-service/src/main/resources/db) · [서비스 경계](../../../../ARCHITECTURE.md)

API 계약 변경 후 HTML을 재생성한다. DB·상태 변경은 MD의 근거·조건·실패 경로를 확인하고 HTML도 재생성한다. MD에 없는 전이를 시각 자료에만 추가하지 않는다.

## Live 방송 상태

<!-- visual: relations -->

기준: `e5a1b66bf3b06a971b1242dd02bd623e717c2902`의 코드·계약 조사. #330의 미커밋 문서 변경을 포함하며 업무 코드 변경은 없다. 실제 DB·HTTP·Kafka·PG 실행 검증은 별도다.

[시각 자료](overview.html)

### 범위와 불변조건

PREPARING에서 종료하거나 ENDED를 다시 시작하면 충돌이다. 준비 정보 수정은 PREPARING과 expectedVersion 일치가 필요하다. 방송 종료 자체가 주문·결제·재고·외부 송출을 종료하지 않는다.

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 신규 | PREPARING | 등록 원문과 멱등 키를 검증해 준비 상태로 저장한다. |
| PREPARING | LIVE | 외부 준비 확인 이후 버전·동일 채널 LIVE 유일성 조건을 검사하고 시작 시각을 기록한다. |
| LIVE | LIVE | 시작 재요청은 기존 시작 시각을 보존한다. 멱등 판정이 버전 검사보다 먼저다. |
| LIVE | ENDED | 종료 시각을 기록하고 관련 종료 이벤트·연결 처리를 수행한다. |
| ENDED | ENDED | 반복 종료는 최초 종료 시각을 보존한다. |

### 구현과 검증 근거

- [Broadcast.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/Broadcast.java)
- [BroadcastService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/service/BroadcastService.java)

관련 기존 테스트: [BroadcastStartTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/broadcast/service/BroadcastStartTest.java) · [BroadcastEndTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/broadcast/service/BroadcastEndTest.java) · [BroadcastLifecycleEventTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/broadcast/service/BroadcastLifecycleEventTest.java).

테스트 링크는 검증 경로다. 이번 문서 작업에서는 업무 테스트를 재실행하지 않았으며, 실제 실행 여부는 워크로그에서 확인한다.

## Live 프로모션 상태

<!-- visual: relations -->

기준: `e5a1b66bf3b06a971b1242dd02bd623e717c2902`의 코드·계약 조사. #330의 미커밋 문서 변경을 포함하며 업무 코드 변경은 없다. 실제 DB·HTTP·Kafka·PG 실행 검증은 별도다.

[시각 자료](overview.html)

### 범위와 불변조건

CLOSED를 다시 열 수 없다. READY에서 바로 닫힌 항목은 wasOpen=false여서 실제 열렸던 프로모션의 종료 이벤트와 구분한다. 자동 만료·방송 종료 경로는 서비스 테스트를 함께 확인한다.

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 신규 | READY | 방송에 속한 프로모션을 등록한다. |
| READY | OPEN | 방송 행 잠금 안에서 LIVE 상태를 확인한 뒤 opened_at과 선택적인 closes_at을 기록한다. |
| OPEN | OPEN | 재열기는 최초 시각을 유지하는 멱등 처리다. |
| READY | CLOSED | 판매자 close는 CANCELED로 교정한다. 방송 종료 등은 전달된 사유를 유지한다. |
| OPEN | CLOSED | 판매자 종료·만료·방송 종료 사유와 시각을 저장한다. |
| CLOSED | CLOSED | 반복 종료는 기존 상태를 유지한다. |

### 구현과 검증 근거

- [PromotionService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/promotion/service/PromotionService.java)
- [BroadcastPromotion.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/promotion/entity/BroadcastPromotion.java)

관련 기존 테스트: [PromotionLifecycleTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/promotion/service/PromotionLifecycleTest.java) · [PromotionExpiryTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/promotion/service/PromotionExpiryTest.java) · [PromotionBroadcastEndTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/promotion/service/PromotionBroadcastEndTest.java).

테스트 링크는 검증 경로다. 이번 문서 작업에서는 업무 테스트를 재실행하지 않았으며, 실제 실행 여부는 워크로그에서 확인한다.

## Live 방송 분석 기록

<!-- visual: relations -->

기준: `feat/business-metrics`(origin/dev `003305bb` 기준)의 미커밋 구현. 시청 이탈·상품 반응·구매 전환·프로모션 효과를 방송 ID 단위 SQL로 보기 위한 기록이다. Prometheus 라벨에는 회원·상품·방송 ID를 넣지 않는다.

[시각 자료](overview.html) · [DB ERD](erd.md) · [API](api.md)

### 범위와 불변조건

분석 기록은 업무 응답을 바꾸지 않는다. heartbeat 시청 분과 쿠폰 발급 기록이 실패하면 응답은 그대로 두고 `shoppinglive.live.analytics.write.failures{kind="watch_minute"|"promotion_claim"}`만 올린다. 상호작용 수집 API는 기록 자체가 목적이므로 저장 실패를 503으로 돌려준다. 상품 노출·클릭(PRODUCT_*)은 깔때기와 결제 귀속의 근거라 LIVE 방송만 저장하며, PREPARING·ENDED에서는 검증 뒤 저장 없이 202다. 다른 유형은 방송 상태를 제한하지 않는다.

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| heartbeat 집계 성공 | viewer_watch_minute | started_at 기준 경과 분(floor)으로 브라우저당 1분 한 행. 유효한 토큰이면 member_id. started_at이 없으면 기록하지 않는다. |
| 시청 화면 노출·클릭·닫기 | broadcast_interaction | `POST /v1/broadcasts/{id}/interactions`. 상품은 그 방송의 broadcast_product, 프로모션은 그 방송의 프로모션만 받는다. PRODUCT_*는 LIVE에서만 저장한다. PROMOTION_CLAIM은 400. 응답 202. |
| 시청 화면 입장·공유·알림 설정 | broadcast_interaction | 같은 API의 BROADCAST_ENTER·SHARE·ALERT_SUBSCRIBE·ALERT_UNSUBSCRIBE. productId·promotionId가 있으면 400이고 ALERT_*는 비로그인이면 400. |
| 쿠폰 발급 201 | broadcast_interaction | PROMOTION_CLAIM, viewer_id 없음, 회원 ID. 기존 발급 결과(200)와 실패 응답은 기록하지 않는다. |
| Core PaymentSucceeded | broadcast_attributed_order | `orders[].productId`가 있으면 같은 회원·상품의 `live.analytics.attribution-window`(기본 PT24H) 안 마지막 상세·구매 클릭 방송에 주문을 귀속하고 수량(`orders[].quantity`, 없으면 1)·결제 묶음 번호를 남긴다. |
| Core PaymentSucceeded | broadcast_window_order | 결제 시각(이벤트 occurredAt)에 started_at 이상·ended_at 이하(진행 중이면 상한 없음)이고 그 상품을 연결한 모든 방송에 한 행씩 남긴다. 시청·클릭과 무관하며 처리 시점의 연결 상태를 본다. |
| Core PaymentSucceeded | broadcast_promotion_coupon_use | `couponId`가 있으면 같은 회원의 PROMOTION_CLAIM 중 attributes.couponPolicyId가 같은 가장 최근 프로모션에 연결한다. |
| 다른 결제 묶음 이벤트 | 소비 위치 커밋 | PaymentSucceeded 외 eventType은 저장 없이 넘긴다. |

### 소비 실패와 중복

consumer group은 `live-payment-attribution-v1`로 Notification과 분리한다. 오류 처리는 [ConsumerErrorHandlers](../../../../common-module/src/main/java/com/shoppinglive/common/kafka/ConsumerErrorHandlers.java)를 쓴다. DB 연결 장애는 복구까지 재시도하고, 잘못된 JSON·귀속 필수 필드 누락은 재시도 없이 `commerce.payment-group.v1.live.dlt`로 보낸다. productId·couponId가 없는 이전 형식은 귀속 없이 정상 처리한다. quantity가 1 미만이거나 정수가 아니면 DLT로 보낸다. 재전달은 주문 번호·(방송, 주문 번호)·(프로모션, 회원) 기본 키와 `ON CONFLICT DO NOTHING`으로 한 번만 반영한다.

### 구현과 검증 근거

- [EngagementRecorder.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/service/EngagementRecorder.java)
- [PaymentAttributionService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/service/PaymentAttributionService.java)
- [PaymentAttributionListener.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/event/PaymentAttributionListener.java)

관련 테스트: [WatchMinuteHttpTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/service/WatchMinuteHttpTest.java) · [InteractionHttpTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/controller/InteractionHttpTest.java) · [PaymentAttributionListenerTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/event/PaymentAttributionListenerTest.java) · [PostgresEngagementTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/service/PostgresEngagementTest.java). 실제 실행 결과는 [워크로그](../../../worklog/2026-11-27-business-metrics.md)에서 확인한다.

## Live 방송 소유자와 관리 범위

<!-- visual: relations -->

기준: `feat/business-metrics`(origin/dev `c8e3b01a` 기준)의 미커밋 구현.

[시각 자료](overview.html) · [DB ERD](erd.md) · [API](api.md)

### 범위와 불변조건

| 항목 | 규칙 |
|---|---|
| 소유자 | 등록 요청 JWT의 회원 ID(`broadcast.seller_id`). 바뀌지 않는다. |
| 등록 멱등 | 다른 판매자가 같은 Idempotency-Key를 쓰면 409. 동시 등록에서 진 쪽의 재조회도 같다. |
| 관리 API | `/v1/seller/broadcasts/{id}` 아래 상세·수정·시작·종료·상품·프로모션은 소유자만. 남의 방송은 없는 방송과 같은 404. |
| 관리 목록 | 본인 방송과 소유자 없는 기존 방송. |
| 소유자 없는 방송 | 컬럼 추가 전 행. 추정해 채우지 않고 판매자가 공동 관리한다(못 끄는 LIVE 방송 방지). 통계에는 나오지 않는다. |
| 노출 | 공개·관리 응답과 이벤트에 소유자를 싣지 않는다. |
| 범위 밖 | 상품 연결 때 상품 소유를 검사하지 않는다. 채팅의 SELLER 예외는 소유 여부와 무관하다. |

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 판매자 관리 요청 | 처리 | 소유자이거나 소유자 없는 방송. 컨트롤러가 변환된 방송 ID로 먼저 확인한다. |
| 판매자 관리 요청 | 404 | 방송이 없거나 남의 방송. 아무것도 바꾸지 않고 외부 호출도 하지 않는다. |
| 소유자 없는 방송 | 공동 관리 | 소유자를 새로 정하는 경로는 없다. |

### 구현과 검증 근거

- [BroadcastService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/service/BroadcastService.java)
- [V12__broadcast_owner.sql](../../../../services/live-service/src/main/resources/db/migration/V12__broadcast_owner.sql)

관련 테스트: [BroadcastOwnershipHttpTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/broadcast/controller/BroadcastOwnershipHttpTest.java) · [BroadcastRegistrationRaceTest.java](../../../../services/live-service/src/test/java/com/shoppinglive/live/broadcast/service/BroadcastRegistrationRaceTest.java) · [SellerAnalyticsPostgresTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/controller/SellerAnalyticsPostgresTest.java). 실행 결과는 [워크로그](../../../worklog/2026-11-29-seller-analytics.md)에서 확인한다.

## Live 판매자 방송 통계

<!-- visual: relations -->

기준: `feat/business-metrics`(origin/dev `003305bb` 기준)의 미커밋 구현. 판매자 콘솔의 방송 통계 조회이며 저장·상태 변경은 없다.

[시각 자료](overview.html) · [DB ERD](erd.md) · [API](api.md)

### 범위와 불변조건

| 항목 | 규칙 |
|---|---|
| 인가 | SELLER. 요청 Bearer를 CommerceCore `GET /v1/seller/products`(size=100, 전 페이지)에 그대로 전달한다. |
| 본인 방송 | 시작한 적 있고(LIVE·ENDED) `broadcast.seller_id`가 요청 판매자인 방송. 상품 연결과 무관하며 소유자 없는 기존 방송은 제외한다. 상품이 없어도 방송은 나오고 매출은 0이다. |
| 방송 상품 | 현재 연결(broadcast_product)과 귀속·방송 시간 내 주문에 남은 상품. 연결을 해제해도 기록된 매출이 상세 상품 표·상품 묶음·필터에 남는다. |
| 기본 기간 | 본인 방송의 최신 시작일까지 30일(KST). |
| 날짜 제한 | from·to 연도 2000~2100, 기간 2년 이내. 벗어나면 400. |
| 시청 지표 | 방송 전체 값. 방송 소유자만 본다. |
| 매출 | 본인 상품만. 환불·취소는 빼지 않는다. |
| 실패 | 상품 목록의 어느 페이지든 실패하면 503. 부분 목록으로 계산하지 않는다. |
| 한계 | 삭제한 상품은 Core 목록에서 빠져 그 매출이 보이지 않는다. 남의 상품을 연결한 방송의 그 상품 매출은 방송 주인에게도 상품 주인에게도 보이지 않는다. |
| 트랜잭션 | 열지 않는다. CommerceCore 호출 중 DB 연결을 쥐지 않으며, 진행 중 방송의 지표는 질의 사이에 조금 달라질 수 있다. |

### 지표 정의

| 지표 | 계산 |
|---|---|
| 누적 시청수 | BROADCAST_ENTER 건수 |
| 누적 시청자 수 | viewer_watch_minute의 회원 ID(없으면 브라우저 ID) 고유 수 |
| 평균 지속 시청 시간(초) | 시청 분 행 수 × 60 / max(입장 수, 고유 브라우저 수), 반올림 |
| 좋아요·채팅·공유 | liked=true 회원 수 · 채팅 행 수 · SHARE 건수 |
| 알림 설정 수 | 회원별 마지막 ALERT_* 가 ALERT_SUBSCRIBE인 회원 수 |
| 방송 거래액·건수·수량 | broadcast_attributed_order(24시간 last-click). 건수는 주문 항목 수 |
| 상품 총 거래액·건수·수량 | broadcast_window_order(방송 시간 중 결제) |
| 시청 유지 | k=0~60분마다 시청 분 행이 k개보다 많은 브라우저 수 |
| 관계 분석의 단위 | (방송, 시청자) 한 건. 시청 시간·참여(채팅 > 좋아요만 > 없음)별 구매 전환, 쿠폰 사용 여부별 객단가 |

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 판매자 콘솔 | CommerceCore 본인 상품 | 조회마다 전 페이지를 읽는다. 연결 1초·응답 3초 제한, 재시도·캐시 없음. |
| CommerceCore 본인 상품 | Live 통계 응답 | 본인 방송·상품으로 좁혀 SQL로 집계한다. 남의 방송·상품 ID는 404. |
| CommerceCore 본인 상품 | 503 | 호출 실패·형식 오류. |

### 구현과 검증 근거

- [SellerAnalyticsController.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/controller/SellerAnalyticsController.java)
- [SellerBroadcastStatsService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/service/SellerBroadcastStatsService.java)
- [SellerInsightsService.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/service/SellerInsightsService.java)
- [SellerProductClient.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/client/commercecore/SellerProductClient.java)

관련 테스트: [SellerAnalyticsPostgresTest.java](../../../../services/live-service/src/integrationTest/java/com/shoppinglive/live/analytics/controller/SellerAnalyticsPostgresTest.java). 성능 측정 조건과 결과는 [워크로그](../../../worklog/2026-11-29-seller-analytics.md)에서 확인한다.
