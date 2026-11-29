# Live DB ERD

<!-- visual: relations -->

기준: `e5a1b66bf3b06a971b1242dd02bd623e717c2902`의 코드·계약 조사. #330의 미커밋 문서 변경을 포함하며 업무 코드 변경은 없다. 실제 DB·HTTP·Kafka·PG 실행 검증은 별도다.

[시각 자료](erd.html)

전체 CREATE/ALTER 순서를 대조한 테이블·핵심 키·관계 요약이다. 전체 열 타입·인덱스·CHECK와 데이터 이관 SQL은 아래 원본을 따른다. 운영 DB에 적용된 실제 스키마를 조회한 결과는 아니다.

## 테이블

| 테이블 | 핵심 키·열 | DDL 근거 |
|---|---|---|
| broadcast | PK id; UQ request_key; channel_arn; status; version; thumbnail_id; host_name; description; seller_id(NULL 허용) | [V1](../../../../services/live-service/src/main/resources/db/migration/V1__broadcast.sql) · [V9](../../../../services/live-service/src/main/resources/db/migration/V9__broadcast_metadata.sql) · [V12](../../../../services/live-service/src/main/resources/db/migration/V12__broadcast_owner.sql) |
| broadcast_product | PK id; UQ (broadcast_id,product_id); sales_id; position | [V2](../../../../services/live-service/src/main/resources/db/migration/V2__broadcast_product.sql) |
| broadcast_chat | PK id; broadcast_id; member_id; display_name; content | [V4](../../../../services/live-service/src/main/resources/db/migration/V4__broadcast_chat.sql) |
| broadcast_like_snapshot | PK/FK broadcast_id; total; updated_at | [V5](../../../../services/live-service/src/main/resources/db/migration/V5__broadcast_like_snapshot.sql) |
| broadcast_like_aggregate | PK/FK broadcast_id; total; version | [V6](../../../../services/live-service/src/main/resources/db/migration/V6__member_likes.sql) |
| broadcast_member_like | PK (broadcast_id,member_id); liked; state_version | [V6](../../../../services/live-service/src/main/resources/db/migration/V6__member_likes.sql) |
| broadcast_like_request | PK (broadcast_id,member_id,request_id); desired; liked; state_version; total; version | [V6](../../../../services/live-service/src/main/resources/db/migration/V6__member_likes.sql) |
| event_outbox | PK id; UQ event_id; payload; published_at; attempts; last_error | [V7](../../../../services/live-service/src/main/resources/db/migration/V7__event_outbox.sql) |
| broadcast_promotion | PK id; UQ request_key; broadcast_id; status; opened_at/closes_at/closed_at; close_reason | [V8](../../../../services/live-service/src/main/resources/db/migration/V8__broadcast_promotion.sql) |
| broadcast_thumbnail | PK id; seller_id; content_type; content | [V9](../../../../services/live-service/src/main/resources/db/migration/V9__broadcast_metadata.sql) |
| viewer_watch_minute | PK (broadcast_id,viewer_id,minute_offset); member_id; recorded_at | [V10](../../../../services/live-service/src/main/resources/db/migration/V10__engagement_metrics.sql) |
| broadcast_interaction | PK id; broadcast_id; viewer_id; member_id; type; product_id; promotion_id; occurred_at | [V10](../../../../services/live-service/src/main/resources/db/migration/V10__engagement_metrics.sql) |
| broadcast_attributed_order | PK order_number; broadcast_id; member_id; product_id; amount; quantity; payment_group_number; clicked_at; paid_at | [V10](../../../../services/live-service/src/main/resources/db/migration/V10__engagement_metrics.sql) · [V11](../../../../services/live-service/src/main/resources/db/migration/V11__seller_analytics.sql) |
| broadcast_promotion_coupon_use | PK (promotion_id,member_id); payment_group_number; used_at | [V10](../../../../services/live-service/src/main/resources/db/migration/V10__engagement_metrics.sql) |
| broadcast_window_order | PK (broadcast_id,order_number); payment_group_number; member_id; product_id; amount; quantity; paid_at | [V11](../../../../services/live-service/src/main/resources/db/migration/V11__seller_analytics.sql) |

## 관계

| 출발 | 도착 | 구분·조건 |
|---|---|---|
| broadcast_product.broadcast_id | broadcast.id | 물리 FK |
| broadcast_chat.broadcast_id | broadcast.id | 물리 FK |
| broadcast_like_snapshot.broadcast_id | broadcast.id | 물리 FK · 과거 스냅샷 테이블도 마이그레이션에 남음 |
| broadcast_like_aggregate.broadcast_id | broadcast.id | 물리 FK · 현재 좋아요 집계 |
| broadcast_member_like.broadcast_id | broadcast.id | 물리 FK · 회원별 상태 |
| broadcast_like_request.broadcast_id | broadcast.id | 물리 FK · 멱등 요청 결과 |
| broadcast_promotion.broadcast_id | broadcast.id | 물리 FK |
| broadcast.thumbnail_id | broadcast_thumbnail.id | 물리 FK · nullable 대표 이미지 |
| viewer_watch_minute.broadcast_id | broadcast.id | 물리 FK · 시청 1분 기록 |
| broadcast_interaction.broadcast_id | broadcast.id | 물리 FK · 노출·클릭·닫기·쿠폰 발급·입장·공유·알림 설정 |
| broadcast_interaction.promotion_id | broadcast_promotion.id | 물리 FK · PROMOTION_* 유형만 |
| broadcast_attributed_order.broadcast_id | broadcast.id | 물리 FK · 결제 성공 귀속 |
| broadcast_promotion_coupon_use.promotion_id | broadcast_promotion.id | 물리 FK · 쿠폰 사용 귀속 |
| broadcast_window_order.broadcast_id | broadcast.id | 물리 FK · 방송 시간 중 결제 |
| broadcast_window_order.order_number | Core.orders.order_number | 서비스 간 ID · `commerce.payment-group.v1` 사본 |
| broadcast_window_order.product_id | Core.product.id | 서비스 간 ID · FK 없음 |
| broadcast_attributed_order.payment_group_number | broadcast_promotion_coupon_use.payment_group_number | 논리 관계 · FK 없음 · 쿠폰 사용 주문 판별 |
| broadcast_product.product_id | Core.product.id | 서비스 간 ID · FK 없음 |
| broadcast_interaction.product_id | Core.product.id | 서비스 간 ID · FK 없음 · PRODUCT_* 유형만 |
| broadcast_attributed_order.order_number | Core.orders.order_number | 서비스 간 ID · `commerce.payment-group.v1` 사본 |
| broadcast_chat.member_id | Member.members.id | 서비스 간 ID · FK 없음 |
| broadcast.seller_id | Member.members.id | 서비스 간 ID · FK 없음 · 등록 판매자 · 기존 행은 NULL |

## 제약과 이관

동일 channel_arn에서 LIVE는 부분 유일 인덱스로 하나만 허용한다. V12는 방송 소유자 seller_id를 기본값·backfill 없이 더하고 (seller_id, started_at DESC, id DESC) 인덱스를 만든다. V10 분석 테이블은 CHECK로 PRODUCT_* 는 product_id만·PROMOTION_* 는 promotion_id만 갖게 하며 viewer_id·member_id 중 하나를 요구한다. V11은 상호작용 유형 CHECK를 11개(BROADCAST_ENTER·SHARE·ALERT_SUBSCRIBE·ALERT_UNSUBSCRIBE 추가)로 바꾸고, 귀속 주문에 quantity(기본 1, 양수)·payment_group_number(기존 행은 NULL)를 더한다. 판매자 통계 조회용 인덱스는 broadcast_product(product_id), broadcast_window_order(product_id,paid_at), broadcast_promotion_coupon_use(payment_group_number), viewer_watch_minute(broadcast_id,viewer_id,member_id)다. 중복 기록은 기본 키와 `ON CONFLICT DO NOTHING`으로 버린다. broadcast_like_snapshot은 삭제 마이그레이션이 없으므로 현재 스키마 목록에 포함했다. Live Outbox에는 Core/Payment의 claim 열을 임의로 추가해 설명하지 않는다.

## 원본과 매핑

- [V1__broadcast.sql](../../../../services/live-service/src/main/resources/db/migration/V1__broadcast.sql)
- [V2__broadcast_product.sql](../../../../services/live-service/src/main/resources/db/migration/V2__broadcast_product.sql)
- [V3__single_live_per_channel.sql](../../../../services/live-service/src/main/resources/db/migration/V3__single_live_per_channel.sql)
- [V4__broadcast_chat.sql](../../../../services/live-service/src/main/resources/db/migration/V4__broadcast_chat.sql)
- [V5__broadcast_like_snapshot.sql](../../../../services/live-service/src/main/resources/db/migration/V5__broadcast_like_snapshot.sql)
- [V6__member_likes.sql](../../../../services/live-service/src/main/resources/db/migration/V6__member_likes.sql)
- [V7__event_outbox.sql](../../../../services/live-service/src/main/resources/db/migration/V7__event_outbox.sql)
- [V8__broadcast_promotion.sql](../../../../services/live-service/src/main/resources/db/migration/V8__broadcast_promotion.sql)
- [V9__broadcast_metadata.sql](../../../../services/live-service/src/main/resources/db/migration/V9__broadcast_metadata.sql)
- [V10__engagement_metrics.sql](../../../../services/live-service/src/main/resources/db/migration/V10__engagement_metrics.sql)
- [V11__seller_analytics.sql](../../../../services/live-service/src/main/resources/db/migration/V11__seller_analytics.sql)
- [V12__broadcast_owner.sql](../../../../services/live-service/src/main/resources/db/migration/V12__broadcast_owner.sql)

JPA 매핑: [BroadcastThumbnail.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/thumbnail/BroadcastThumbnail.java) · [BroadcastPromotion.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/promotion/entity/BroadcastPromotion.java) · [MemberLike.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/MemberLike.java) · [LikeAggregate.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/LikeAggregate.java) · [BroadcastChat.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/BroadcastChat.java) · [LikeRequest.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/LikeRequest.java) · [BroadcastProduct.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/BroadcastProduct.java) · [BroadcastLikeSnapshot.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/BroadcastLikeSnapshot.java) · [Broadcast.java](../../../../services/live-service/src/main/java/com/shoppinglive/live/broadcast/entity/Broadcast.java).

V10·V11 분석 테이블은 H2 테스트 스키마 생성용 엔티티([analytics/entity](../../../../services/live-service/src/main/java/com/shoppinglive/live/analytics/entity))만 두고 저장은 JDBC SQL로 한다. JPA로 매핑하지 않는 테이블은 JDBC 저장 코드와 DDL을 함께 본다. 상태·제약을 변경할 때 이 문서와 HTML을 재생성하고 실제 DB 검증 여부를 별도로 기록한다.
