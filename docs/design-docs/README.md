# 흐름과 서비스 설계

## 서비스 간 흐름

| 주제 | 문서 |
|---|---|
| 결제 시점 예약·승인·결과 불명·만료 | [주문·결제](flows/order-payment.md) |
| 환불 접수·실행·결과 반영 | [환불](flows/refund.md) |
| 상품 등록과 가격·재고 전달 | [Catalog 동기화](flows/catalog-sync.md) |
| JWT·서버 세션 확인 | [인증](flows/authentication.md) |
| Core 환불 결과 소비 실패(DLT) 처리 | [Kafka DLT](flows/kafka-dlt.md) |
| 방문·상품 상세·구매 클릭 기록 | [행동 로그](flows/behavior-log.md) |
| 알림·지표에 쓰는 이벤트(목표 설계) | [알림과 분석 이벤트](flows/notification-analytics.md) |
| 로컬 미들웨어·서비스별 DB·테스트 격리 | [로컬 실행 환경](flows/local-environment.md) |

## 서비스별 설계

| 서비스 | 책임과 문서 |
|---|---|
| [CommerceCore](services/commercecore/overview.md) | SKU·Cart·Coupon·Order 원본과 모듈별 ERD·API |
| [Payment](services/payment/overview.md) | 결제·환불 실행, 원장, PG 라우팅 |
| [Catalog](services/catalog/overview.md) | 상품 정보 원본과 버전별 이력, 공개 목록·검색 |
| [Member](services/member/overview.md) | 회원·인증·세션 |
| [Live](services/live/overview.md) | 방송·채팅·실시간 전달 |
| [Notification](services/notification/overview.md) | 알림·구독·조회 사본 |
| [common-module](services/common-module/overview.md) | 인증·응답·감사·Outbox 공통 구현 |

[프로젝트 소개](../../README.md) · [공통 용어](glossary.md) · [전체 서비스 경계](../../ARCHITECTURE.md) · [문서 관리 기준](../README.md)

흐름은 서비스 간 연결, 모듈 문서는 해당 모듈의 데이터·업무 규칙을 설명한다. 일반 설계는 MD로 작성한다. 결정 이유는 ADR에, 실제 검증 결과는 해당 PR이나 실행 기록에 연결한다.
