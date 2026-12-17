# 2026-12-17 CommerceCore·Catalog 재설계 로컬 검증

재설계한 CommerceCore와 Catalog를 합친 코드를 로컬 전체 구성에서 확인한 기록이다. 구조는 [CommerceCore 개요](../design-docs/services/commercecore/overview.md), [Catalog 동기화](../design-docs/flows/catalog-sync.md), [주문·결제 흐름](../design-docs/flows/order-payment.md)에 있다.

## 자동 테스트

`dev`를 반영한 두 작업의 병합 커밋 `18b10420`에서 전체 빌드와 외부 DB 테스트를 실행했다. 이후에는 로컬 실행 설정과 문서만 바뀌었다.

| 검사 | 결과 |
|---|---|
| `build`, `migrationTest`, `postgresTest`, `elasticsearchTest` | 전 서비스 통과, 실패·스킵 0 |
| CommerceCore | 단위 56, 통합 3, 마이그레이션 9, PostgreSQL 121 |
| Catalog | 단위 71, 통합 191, 마이그레이션 3, PostgreSQL 88, Elasticsearch 38 |
| Payment | 단위 199, 통합 158, 마이그레이션 11, PostgreSQL 314 |
| API 구조 비교 | 구현과 계약 일치 |
| 이벤트 계약 | 계약 11개, 예시 43개, 직렬화 표본 24개 통과 |

## 로컬 전체 실행

Infra의 로컬 미들웨어와 앱 5개를 별도 Docker 프로젝트로 띄웠다. DB는 재설계 전에 쓰던 로컬 DB의 복사본이다. 가격·재고 이벤트는 로컬 프로필의 relay로 보냈고, 결제 승인과 취소는 가짜 토스가 응답했다.

- 이전 `commercecore` DB에서는 Flyway 검사로 시작이 중단된다. [실행 안내](../../scripts/local/README.md#이전-core-db가-있을-때)대로 이름을 바꾸고 빈 DB를 만들면 시작한다.
- 나머지 네 DB는 그대로 사용했다. Catalog는 V9, Payment는 V8까지 올라갔고 실패한 마이그레이션은 없다.
- 앱 5개의 readiness가 모두 `UP`이다.

### API로 확인한 흐름

33개 항목이 통과했다.

1. 판매자가 상품을 등록하면 공개 목록과 검색, 내 상품에 나온다.
2. 쿠폰을 만들어 받고 주문에 적용해 결제한다. 재고가 3개에서 1개로 줄어든다.
3. 가격을 바꾸면 상세와 목록의 가격이 바뀐다.
4. 마지막 한 개가 팔리면 목록과 검색에 품절로 표시되고, 재고를 더하면 다시 판매 중이 된다.
5. 1개만 환불하면 쿠폰은 사용 상태로 남는다. 나머지도 환불하면 재고와 쿠폰이 돌아오고 가짜 토스의 잔액은 0원이 된다.
6. 처리 후 발행하지 못한 이벤트와 DLT 메시지는 0건이다.

### 화면으로 확인한 흐름

Frontend `efb299a`를 같은 서버에 연결해 브라우저로 확인했다. 장바구니, 주문, 환불, 쿠폰, 판매자 상품 관리까지 25단계가 통과했다. 결제창은 테스트 대역을 사용했다.

재입고 알림 신청은 404로 실패한다. 알림 서버가 상품을 알려면 `commerce.sales-info.v1`이 필요한데 새 CommerceCore는 이 이벤트를 보내지 않는다. 주문·결제 알림도 새 CommerceCore가 해당 이벤트를 보내지 않아 오지 않는다. 쿠폰 발급 알림은 왔다.

## 확인하지 못한 것

- 실제 토스 결제창과 승인·환불
- CDC Connect를 거친 이벤트 전달을 포함한 전체 화면 흐름
- 배포 환경
