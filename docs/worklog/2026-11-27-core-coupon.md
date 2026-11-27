# 쿠폰 생성 규칙 정리

## 변경

쿠폰 생성 팩터리에서 입력 검증·DB 마이크로초 정밀도 변환·재검증·초기 값 설정을 수행한다. 생성 서비스의 중복 초기화와 지역 변수를 제거했다. 원본 시간 제약과 정밀도 변환 뒤 시작·종료 역전 검사는 유지했다. 생성 정밀도·초기 상태와 기간 소실 거절 테스트 2건을 추가했다.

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

쿠폰의 긴 검증 조건을 기본정보·행사 기간·적용 대상 규칙으로 분리했다. 검증 진입점은 이 규칙의 호출만 담당하고 오류 응답과 검증 순서는 유지했다. 관련 상품·쿠폰 검사로 보완을 검증했다.

보완 검사: 단위 187건과 관련 상품·쿠폰 통합 75건 통과, 실패 0건, 외부 Kafka 조건부 1건 스킵. 최종 import 정리 후 포맷 적용과 compileJava도 성공했다.
