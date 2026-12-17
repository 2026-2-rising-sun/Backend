# Live

책임: 방송·방송 상품·프로모션·채팅·좋아요·실시간 전달.

상품·판매 원본은 Core, 회원 원본은 Member다. 방송 종료가 주문·재고·송출 종료를 직접 처리하는 것은 아니다.

현재 상태: Live는 현재 범위에서 빠져 로컬 실행 구성에 없다. 2026-12 재설계한 Core에는 Live가 호출하던 상품·판매 API가 없어 연결되지 않는다.

## 문서

- [API 계약 YAML](../../../../contracts/api/live-service.yaml)
- [DB ERD 설명](erd.md)

## 원본·갱신

[구현](../../../../services/live-service/src/main/java) · [마이그레이션](../../../../services/live-service/src/main/resources/db) · [서비스 경계](../../../../ARCHITECTURE.md)

API·DB·상태를 바꾸면 계약과 이 문서의 조건·실패 경로를 함께 고친다.

## Live 방송 상태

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

## Live 프로모션 상태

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

