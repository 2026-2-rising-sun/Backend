# Payment 작업 주의점

현재 동작은 코드와 [Payment API](../../contracts/api/payment-service.yaml)에, 결정 이유는 [ADR 0337 묶음](../../docs/adr/README.md)에, 멈춘 환불 처리는 [런북](../../docs/runbooks/payment-stuck-refund.md)에 있다. 수용 기준은 테스트 `@DisplayName`의 ID(`PAY-*`·`LED-*`·`REF-*`)로 찾는다. 기준을 추가하면 같은 형식으로 새 ID를 붙이고, 있던 ID는 바꾸지 않는다.

- 토스 호출은 DB 트랜잭션 밖에서 한다. 호출 전에 APPROVING과 pg_call을 먼저 커밋한다.
- 상태 변경은 이전 상태 조건부 UPDATE다. 0행이면 다시 읽어 판단한다.
- 중복 감지는 `ON CONFLICT DO NOTHING` + 영향 행 수로 한다. UNIQUE 예외를 잡지 않는다(PostgreSQL 트랜잭션이 중단된다).
- 애매한 PG 실패는 UNKNOWN이다. 실패나 재결제로 바꾸지 않는다.

줄은 같은 실수가 두 번 나올 때만 추가하고, 테스트·CI로 근본 원인을 막으면 지운다. 10줄을 넘기지 않는다.
