# Catalog

책임: 상품·판매·쿠폰 공개 조회 사본, 판매자가 Catalog에 등록한 상품의 표시 정보와 버전별 이력.

판매·쿠폰과 이전 Core 상품의 원본은 CommerceCore다. Catalog에 등록한 상품은 이름·설명·사진·옵션의 원본이 Catalog이고 가격·재고의 원본은 Core다. 사본의 버전과 원본의 확정을 구분한다.

기준: 2026-11-20 dev `d42c3b787f12b716789d35c8df37dd63a2b42ddc`의 #379 병합 상태. Catalog V5의 독립 버전 사본과 단일 SKU 공개 호환 모델을 설명한다. [상위 CDC 흐름](../../flows/catalog-sync.md)과 [최종 로컬 검증·미실행 범위](../../../worklog/2026-11-20-cdc-refund-status.md)를 함께 본다.

## 문서

- [API HTML](api.html) · [계약 YAML](../../../../contracts/api/catalog-service.yaml)
- [DB ERD 설명](erd.md) · [관계도](erd.html)
- [판매 사본·표시 상태](overview.md) · [시각 자료](overview.html)

## 원본·갱신

[구현](../../../../services/catalog-service/src/main/java) · [마이그레이션](../../../../services/catalog-service/src/main/resources/db) · [서비스 경계](../../../../ARCHITECTURE.md)

API 계약 변경 후 HTML을 재생성한다. DB·상태 변경은 MD의 근거·조건·실패 경로를 확인하고 HTML도 재생성한다. MD에 없는 전이를 시각 자료에만 추가하지 않는다.

현재 CDC·독립 버전·조회 변경과 환경별 검사는 [B 실행 기록](../../../worklog/2026-11-19-catalog-cdc-sync.md)을 따른다. 이전 SKU 검증은 [2026-11-15 기록](../../../worklog/2026-11-15-sku.md)에 보존한다.

## 상품 등록과 Core SKU 연결

판매자가 Catalog에 상품을 등록하면 상품·옵션·SKU와 버전 1의 이력을 한 트랜잭션으로 저장하고, 커밋한 뒤 Core에 SKU를 등록한다. Core를 호출하는 동안에는 DB 트랜잭션을 열지 않는다.

| 상황 | 처리 |
|---|---|
| Core 등록 성공 | display_sku.core_synced=true. 모든 SKU를 등록하면 PREPARING에서 PUBLIC(재고가 모두 0이면 SOLD_OUT)으로 바꾼다. |
| 연결 실패·시간 초과·401·403 | 등록은 유지하고 남은 SKU도 멈춘다. 1분마다 이어서 처리한다. |
| Core 5xx | 그 SKU만 건너뛰고 다음 회차에 다시 보낸다. |
| Core가 거절(그 밖의 4xx) | ERROR 로그를 남긴다. 다시 보내도 같은 결과일 수 있어 원인을 확인해야 한다. |
| 같은 등록 재전송 | 이미 저장한 상품을 반환하고 등록하지 못한 SKU만 다시 보낸다. |
| 상품 삭제 | 상태를 PRIVATE로 바꾸고 모든 SKU를 다시 처리한다. Core에 등록을 먼저 보낸 다음 판매를 끝낸다. 늦게 도착한 등록이 삭제한 상품을 다시 팔게 만드는 일을 막기 위해서다. |

여러 서버가 떠 있어도 1분 주기 작업은 하나만 실행한다(shedlock). Core의 두 요청은 다시 보내도 결과가 같다.

Core는 `POST /v1/internal/product-displays`로 주문 품목의 상품 버전을 확인하고 당시 이름과 사진을 받는다. 최대 100개를 쿼리 두 번(이력, 옵션)으로 조회한다. 같은 SKU의 여러 버전도 한 번에 조회하며 응답은 SKU와 버전으로 구분한다. 없는 버전은 응답에서 빼고, DB 장애는 5xx로 구분한다.

장바구니는 SKU ID와 수량만 저장하므로 `POST /v1/internal/product-displays/current`로 현재 버전과 이름·사진을 찾는다. 응답 형식은 같고, 버전·이름·사진은 상품 한 행에서 함께 읽는다. 숨기거나 삭제한 상품도 `orderable=false`로 반환하고 없는 SKU만 뺀다. 고객은 여기서 받은 버전으로 주문한다.

숨긴 상품의 새 주문은 Core가 같은 응답의 `orderable`로 막는다(#507). 숨김 상태는 Catalog만 저장한다. 값은 요청한 버전이 아니라 상품의 현재 상태로 정하며 어느 버전을 조회해도 같다.

| 상품의 현재 상태 | orderable |
|---|---|
| PUBLIC, SOLD_OUT | true. 재고는 Core가 판단하므로 품절이어도 true다. |
| PRIVATE, PREPARING, 삭제 | false. 지난 주문에 보여줄 이름과 사진은 그대로 반환한다. |

Core는 주문서를 만들거나 품목을 바꿀 때만 이 값을 확인한다. 이미 만든 주문서의 결제와 지난 주문의 조회·환불에는 쓰지 않는다.

사진은 파일 내용의 SHA-256으로 만든 키로 `catalog.image.dir`에 저장한다. 사진을 바꾸면 주소도 바뀌고 이전 파일은 남는다. DB 저장에 실패하면 쓰이지 않는 파일이 남을 수 있다.

공개 상세와 구매 사전확인은 Catalog에 등록한 상품이면 product와 display_sku를 읽고, 그 밖의 상품이면 product_sales 사본을 읽는다. 상세는 주문에 필요한 현재 버전과 SKU별 옵션·가격을 함께 반환한다. 이름·사진·버전은 상품 한 행을 한 번에 읽어 서로 다른 버전이 섞이지 않는다. 이전 Core 사본의 version은 이전 Core가 매긴 변경 번호라 이력의 버전과 뜻이 다르므로 상세에는 null로, SKU는 빈 목록으로 반환한다. 가격과 재고는 Core의 변경 이벤트를 받아 갱신한 값이며 재고는 주문보다 1분 남짓 늦을 수 있다.

판매자는 `GET /v1/seller/products`로 본인이 Catalog에 등록한 상품을 최근 등록한 순서로 조회한다. 상품 관리 목록과 쿠폰 대상 SKU 선택에 쓴다. 삭제한 상품은 빼고 품절·등록 중인 상품은 포함한다. 상품 수와 관계없이 쿼리 네 번(상품, SKU, 옵션, 전체 개수)으로 조회한다.

가격과 재고의 원본은 Core이므로 판매자의 변경 요청은 소유자를 확인한 뒤 Core에 전달한다. Core 등록을 마치지 않은 SKU는 409로 거절한다. Core를 호출하는 동안에는 DB 트랜잭션을 열지 않는다.

| 변경 | 성공 | 결과를 알 수 없음(시간 초과, 연결 실패, Core 5xx·인증 실패) |
|---|---|---|
| 가격 | Core를 바꾼 뒤 display_sku.unit_price를 저장하고 검색에 반영한다. 버전과 이력은 바꾸지 않는다. | 503. 같은 가격으로 다시 보내면 된다. Core만 바뀌고 Catalog 저장이 실패했을 때도 같은 방법으로 맞춘다. |
| 재고 | Core만 바꾼다. 화면의 재고와 품절 상태는 Core의 재고 이벤트를 받은 뒤 바뀐다. | 503. 다시 보내면 두 번 적용될 수 있어 자동으로 재시도하지 않고 현재 재고를 확인하도록 안내한다. |

같은 SKU의 가격을 동시에 다르게 바꾸면 마지막 가격 이벤트로 맞춰진다. 먼저 보낸 요청의 저장이 마지막 이벤트보다도 늦으면 Catalog에 이전 가격이 남을 수 있다. 주문 금액은 Core가 계산하며, 가격을 다시 저장하면 맞춰진다.

공개 목록과 검색은 Catalog에 등록한 상품 중 상태가 PUBLIC·SOLD_OUT인 것만 보여 준다. 공개 상태·이름·설명·사진·카테고리·가격·품절 여부가 바뀌거나 삭제할 때 같은 트랜잭션에서 index_task를 남기고, 부분 색인(5초 주기)이 검색에 반영한다. 목록의 이름·사진·가격은 응답할 때 DB에서 읽는다. 이전 Core 상품은 목록에 나오지 않으며 product_sales는 상세와 이벤트 수신에만 쓴다. 숨기기·다시 공개 API는 아직 없다.

### Core의 가격·재고 변경 반영

`commerce.catalog.sku-changes.v1` 토픽 하나로 가격 변경(SkuPriceChanged)과 주문 가능 재고(SkuInventorySnapshotChanged)를 받는다. Core는 가격은 바뀔 때마다, 재고는 60초마다 바뀐 SKU의 최신 수량만 보낸다. 계약 원본은 Core가 관리하는 `contracts/events/commerce-catalog-sku-changes.yaml`이다.

| 받은 이벤트 | 처리 |
|---|---|
| 가격 | display_sku.unit_price를 덮어쓴다. 값이 달라졌으면 검색에 반영한다. |
| 재고 | display_sku.available을 덮어쓴다. 재고가 0이 되거나 0에서 벗어나면 상품의 PUBLIC·SOLD_OUT을 다시 정하고 검색에 반영한다. 수량만 바뀌면 다시 색인하지 않는다. |
| 등록 중인 상품(PREPARING) | 값은 저장하고 모든 SKU의 등록을 마칠 때까지 공개하지 않는다. |
| 숨긴 상품(PRIVATE) | 값은 저장하고 숨긴 상태를 유지한다. |
| 삭제한 상품, 모르는 SKU | 바꾸지 않고 넘어간다. 모르는 SKU는 WARN 로그를 남긴다. |
| 계약과 다른 메시지 | 재시도하지 않고 `commerce.catalog.sku-changes.v1.catalog.dlt`로 보낸 뒤 다음 메시지를 처리한다. |
| DB 장애 | 복구될 때까지 같은 메시지를 다시 처리한다. |

같은 SKU의 메시지는 키(`sku:{skuId}`)가 같아 순서대로 오고 변화량이 아닌 현재 값을 담는다. 그래서 버전을 저장하지 않고 받은 순서대로 덮어쓰며, 다시 받아도 마지막 값이 남는다. 가격과 재고는 서로 다른 컬럼이라 둘 사이의 순서는 상관없다. 상품 행을 잠근 뒤 바꾸므로 한 상품의 여러 SKU가 동시에 바뀌어도 상태가 어긋나지 않는다.

구현: [등록](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/ProductRegistrationService.java) · [수정·삭제](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/ProductEditService.java) · [판매자 목록](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/SellerProductQueryService.java) · [가격·재고](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/SellerSkuService.java) · [가격·재고 이벤트 수신](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/event/SkuChangeEventListener.java) · [반영](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/SkuChangeService.java) · [Core 연결](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/service/CoreSkuSync.java) · [저장](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/product/repository/ManagedProductRepository.java). 테스트: [HTTP 회귀](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/product/controller/ManagedProductHttpTest.java) · [PostgreSQL 동일 회귀](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/product/controller/ManagedProductPostgresTest.java) · [이벤트 수신(Kafka)](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/product/event/SkuChangeEventKafkaTest.java).

## Catalog 판매 사본·표시 상태

<!-- visual: relations -->

현재 사본 적용은 아래 독립 revision 경로를 따른다. 이전 Product V2·SKU V3 단일 사본 감사는 [과거 기록](../../../worklog/2026-11-15-sku.md)에 보존한다.

[시각 자료](overview.html)

### 범위와 불변조건

이는 Core 판매 상태를 변경하는 상태 기계가 아니라 사본 갱신과 화면 표시 규칙이다. 원본 재고를 Catalog가 예약하지 않는다. replica/HTTP 조회 설정과 구매 시점 원본 검증을 구분한다.

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 행 없음 | 독립 revision 사본 | 새 초기 적재는 Core Outbox의 상품·SKU·재고 전체 봉투를 사용한다. SKU·재고 선도착은 영속 대기한다. |
| 행 없음 | 독립 revision 사본 | commerce.catalog.snapshots.v1의 eventType별 handler가 상품/SKU metadataVersion과 inventoryVersion을 따로 비교한다. |
| 사본 revision N | 사본 revision M | M>N만 반영한다. 같은 revision·같은 원문은 무변경, 다른 원문은 충돌이다. eventId 원문도 대조한다. |
| 조회 성공 | 원본 상태 표시 | READY·ON_SALE·SOLD_OUT·PRIVATE를 그대로 매핑한다. 미삭제 상품의 단일 SKU 공개 노출은 ON_SALE/SOLD_OUT이다. purchasable은 saleEnabled=true인 공개 판매 상품의 Core 확인 진입 표시다. 지연 재고로 구매를 승인하거나 수량을 거절하지 않는다. 전체 중지는 purchase-check의 SALE_SUSPENDED로 구분한다. |
| 조회 결과 없음 | NOT_REGISTERED | 정상 조회에서 판매정보가 없는 경우. |
| 조회 실패 | UNKNOWN | 외부 조회 실패를 품절이나 미등록으로 치환하지 않는다. |

### 구현과 검증 근거

- [ProductSalesRepository.java](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/sales/repository/ProductSalesRepository.java)
- [ProductSalesBackfill.java](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/sales/service/ProductSalesBackfill.java)
- [SalesDisplayStatus.java](../../../../services/catalog-service/src/main/java/com/shoppinglive/catalog/client/commercecore/SalesDisplayStatus.java)

관련 기존 테스트: [ProductSalesRepositoryTest.java](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/sales/repository/ProductSalesRepositoryTest.java) · [ProductSalesBackfillTest.java](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/sales/service/ProductSalesBackfillTest.java).

현재 전체 중지 중 공개 유지와 재고0 판매 시작 성공은 직접 사용자 답변 대기 중인 기술 동작이다. 이번 수정에서 바꾸거나 사용자 승인으로 재분류하지 않았다. 이전 Core 상품의 다중 SKU는 상세에서 503이다. 규칙은 [ERD의 단일값 경계](erd.md#단일-sku-공개-호환)를 따른다. 실제 실행 여부와 Frontend 후속은 [최신 검증 기록](../../../worklog/2026-11-20-cdc-refund-status.md)에서 확인한다.

## 통합 등록의 부분 수신 보호 (#372)

Product snapshot의 선택적 initialSkuCount는 통합 등록 당시 SKU 수다. 기존 이벤트의 null/생략은 유지하고 새 이벤트는 1~100 정수만 허용한다. 상품 replica가 이를 보존하므로 최초 상품 이벤트보다 높은 버전이 먼저 도착해도 같다. 상세는 initialSkuCount>1인 상품을 SKU 사본이 1개만 도착해도 503으로 거절한다. 상품 이벤트가 없으면 상품을 공개하지 않으며, 단일 SKU 등록은 상품과 판매 사본이 모두 있을 때 기존 구매 조건을 적용한다. 새 경로는 SKU 메타데이터와 재고를 독립 revision으로 비교한다.

이 보호는 옵션 구매 지원이 아니다. 상세는 기존 단일 판매 계약의 실패 동작을 유지한다. 공개 목록의 대표 가격과 합산 재고는 표시용이며 주문 가격과 수량은 Core가 확정한다.

## Catalog 통합 스냅샷 수신

`CatalogSnapshotListener`는 `commerce.catalog.snapshots.v1`만 공통 수신한다. 봉투의 source/schemaVersion/eventType/UUID/키와 payload ID·타입·필수 필드를 검사한다. `catalog_snapshot_state`의 aggregate 행을 잠가 세 종류를 직렬 적용하고 `catalog_snapshot_receipt`와 조회 모델을 같은 트랜잭션에 저장한다. DB 장애는 기존 무제한 재시도 경로로 넘기고, 잘못된 원문은 정상 성공으로 표시하지 않는다.

- ProductSnapshotChanged: 상품 metadataVersion으로 상품명·설명·이미지·판매자·전체 제어를 반영한다. 최초0도 유효하다.
- SkuSnapshotChanged: SKU metadataVersion으로 가격·옵션·판매의도를 반영한다. 수량은 변경하지 않는다.
- InventorySnapshotChanged: inventoryVersion으로 수량만 바꾼다. 가격·판매의도는 보존한다. ON_SALE+available=0이면 SOLD_OUT으로 표시한다.

SKU/재고는 상품보다 먼저 도착해도 보관한다. 두 SKU 영역이 모두 있어야 product_sales를 만들며 상품이 없으면 상세에서 404다. Product/SKU 삭제는 영속 fence로 유지하고 같은 ID의 높은 생존 버전으로 복원하지 않는다. initialSkuCount>1의 단일값 API503 보호를 유지한다. 쿠폰 소비·기존 동기화는 범위를 늘리지 않는다.

main 설정은 구 상품·판매 리스너의 `catalog.legacy-events.enabled=false`로 단일 생산·소비 경로를 선택한다. 구 코드는 과거 적체 대조용으로 남기며 신규 CDC와 동시에 켜서 원문을 혼합하지 않는다. 새 초기 적재는 Core의 명시적 `commercecore.catalog.backfill.enabled=true` 기동으로 수행한다. 무버전 HTTP backfill을 새 이벤트보다 우선하지 않는다.

PurchaseCheck는 공개 상품의 사본 재고0/수량 초과를 SOLD_OUT/EXCEEDS_STOCK으로 확정하지 않는다. maxQuantity는 입력 형식 상한999999999이며 실제 재고는 Core 주문 생성에서 검증한다. available과 salesStatus는 지연된 표시 정보로 보존한다. Frontend 읽기 점검에서는 `ProductDetailPage.tsx`가 status와 stock>0으로 직접 버튼을 막는 것을 확인했으며, Frontend 수정은 이번 소유 범위 밖이다. 서버 변경이 그 화면까지 해결했다는 의미가 아니다.
