# 주문 미사용 API 정리

## 변경

사용처가 없는 개별 할인 변경, 최종 상태 판단, 요청 키 getter, 전체 만료 후보 조회를 제거했다. 쓰이지 않는 PurchaseGuard.lockSales와 그것에만 필요하던 이벤트 추적기 필드·생성자 의존성을 제거했다. 요청 키 저장과 멱등성 조회, 실제 단건 주문 만료 조회·스케줄러는 유지한다.

사용처는 Backend Java 소스와 Core 테스트에서 확인했다. DB 필드는 저장·잠금·계약 의미가 남아 있으면 제거하지 않았다. API·이벤트 계약과 DB 마이그레이션은 변경하지 않았다.

## 검증

`refactor/#429-core-structure`, 기준 `cb17abbf`, Java 21에서 6개 도메인 변경과 기존 SKU 미커밋 변경을 함께 둔 상태로 검증했다. 도메인별 커밋만 독립 적용한 실행 증거는 아니다.

- `./gradlew :services:commercecore-service:spotlessApply :services:commercecore-service:build --console=plain`: 성공.
- 단위 187건 통과·실패 0건·스킵 0건. 통합 286건 통과·실패 0건·조건부 Kafka 2건 스킵.
- 실제 PostgreSQL·외부 Kafka·Payment 연동은 미실행. 기존 Mock·H2 검증을 외부 서비스 연동 검증으로 보지 않는다.
- 문서 MD·HTML을 재생성하고 링크·생성 최신성 및 diff 공백을 검사한다.

## 저장

이 도메인의 변경만 1커밋으로 저장한다. 기존 SKU 변경은 커밋에서 제외하며 원격 푸시·PR은 수행하지 않는다.

## 리팩토링 참고 기준

사용자가 지정한 Christian Clausen의 [Five Lines of Code](https://www.manning.com/books/five-lines-of-code)와 출판사 공개 발췌 [Call or Pass](https://manningbooks.medium.com/call-or-pass-6842cf701fdf)를 참고했다. 함수의 크기와 추상화 수준, 규칙을 소유하는 객체, 미사용 코드 제거를 기준으로 재검토했다.
