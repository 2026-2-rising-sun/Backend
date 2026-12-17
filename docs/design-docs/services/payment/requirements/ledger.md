# 원장 수용 기준

상태: 진행 중
검증: [Payment 실행 검증 요약](../../../../worklog/payment-verification.md)

돈이 움직이는 상태 변경마다 복식 분개를 남긴다([ADR 0337-4](../../../../adr/0337-4-ledger-double-entry.md)). 계정과 분개 규칙의 근거는 구현 전 Payment 목표 설계(2026-12에 삭제. `916bf3f9`의 `docs/design-docs/services/payment/design.md`)의 `#f9`다. 정산·지급 분개는 해당 단계를 시작할 때 추가한다.

## 공통

- [x] **LED-01** 분개 하나의 차변 합과 대변 합은 같다. 다르거나 줄이 없으면 아무것도 저장하지 않는다.
- [x] **LED-02** 한 줄은 차변이나 대변 한쪽만 0보다 크다. 판매자 미지급금 줄에는 판매자 ID가 있다.
- [x] **LED-03** 같은 사건(ref_type, ref_id)의 분개는 1번만 남는다. 두 번째 요청은 아무 일도 하지 않는다.
- [x] **LED-04** 분개는 호출한 상태 변경과 같은 트랜잭션이다. 상태 변경이 롤백되면 분개도 없다.
- [x] **LED-05** 분개는 고치거나 지우지 않는다. 정정은 반대 분개로 한다.
- [x] **LED-06** PG 보관금(`PG_CUSTODY`) 줄에는 돈이 있는 PG(`pg_provider`, 그 결제의 `pg_provider`와 같은 값)가 반드시 있다. 다른 계정 줄에는 채우지 않는다. 코드 검증과 DB CHECK로 막고, TOSS를 기본값으로 채우는 생성자는 두지 않는다. V6는 기존 PG_CUSTODY 줄을 TOSS로 채운다. 계정은 PG별로 나누지 않는다([ADR 0337-6](../../../../adr/0337-6-pg-circuit-breaker-routing.md)). (#452)

## 사건별 분개

- [x] **LED-APPROVE-01** 결제 승인: 차변 PG 보관금(`PG_CUSTODY`) / 대변 구매자 예수금(`BUYER_DEPOSIT`), 결제 금액. 사건 키 (`PAYMENT_APPROVED`, payment.id).
- [x] **LED-REFUND-01** 환불 성공: 차변 `BUYER_DEPOSIT` / 대변 `PG_CUSTODY`, 환불 금액. 사건 키 (`REFUND_SUCCEEDED`, refund.id). 구매확정 전후 모두 같다.
