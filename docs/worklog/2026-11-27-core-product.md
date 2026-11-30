# 상품 조회 경로 정리

## 변경

상품 단건 조회는 findProduct로, 배치 조회는 findProducts로 통합했다. 미사용 상태 판단 메서드와 판매자 조회 메서드를 제거했다. 판매자 상태 필터를 JDBC CASE 식에서 JPA Specification으로 바꾸고 SKU 판매 의도와 가용 재고를 직접 비교한다. SKU 존재·소유자·삭제 조건을 페이지·전체 건수에 동일하게 적용한다. 전체 테스트 중 H2 enum 열에 SOLD_OUT 표시 문자열을 비교하던 실패를 이 조건으로 해소했다.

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

상품 목록 조회에서 정렬·판매정보 배치 조회·페이지 구성·행 변환을 이름 있는 작업으로 분리했다. 판매 의도와 재고 조건의 변환도 각각 분리해 조회 조립 코드와 구분했다. 관련 상품·쿠폰 검사로 보완을 검증했다.

보완 검사: 단위 187건과 관련 상품·쿠폰 통합 75건 통과, 실패 0건, 외부 Kafka 조건부 1건 스킵. 최종 import 정리 후 포맷 적용과 compileJava도 성공했다.
