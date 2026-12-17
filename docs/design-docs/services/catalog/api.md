# Catalog 공개 상품 조회 API

<!-- generated: OpenAPI -->

[계약 YAML](../../../../contracts/api/catalog-service.yaml) · OpenAPI 3.1.0 · 계약 2.2.0

계약에 선언된 API입니다. 실제 응답·인증·외부 서비스 실행 결과는 워크로그에서 확인합니다.

Catalog는 공개 상품 목록·검색·상세·구매 사전확인·쿠폰 조회를 제공한다. 판매자가 Catalog에 등록한 상품은 이름·설명·사진·옵션과 버전별 이력을 Catalog가 소유하고, 가격·재고의 원본은 CommerceCore다. 공개 목록과 검색에는 Catalog에 등록한 상품만 나온다. 이전 Core 상품은 사본으로 상세만 조회한다. 가격·재고의 최종 검증은 Core 주문 생성 시 수행한다. 홈 배너와 게시 일정은 Catalog가 직접 소유한다.

## 공통 인증과 서버

```yaml
security:
- BearerAuth: []
securitySchemes:
  BearerAuth:
    $ref: ./common.yaml#/components/securitySchemes/BearerAuth
  ServiceToken:
    type: apiKey
    in: header
    name: X-Service-Token
    description: 호출 서비스를 구분하는 토큰. 사용자 JWT와 분리한다.
servers:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/products

공개 상품 목록

검색 인덱스(Elasticsearch)에서 조건에 맞는 상품을 정렬된 순서로 찾고, 이름, 사진, 가격, 재고, 판매 상태는 응답 때 Catalog DB에서 붙인다. 판매자가 Catalog에 등록해 Core 등록까지 마친 상품만 나온다. Core가 응답하지 않아도 200을 반환한다. 검색 인덱스는 상품 변경 뒤 몇 초 늦게 반영되며, 그 사이 삭제되거나 공개 대상이 아니게 된 상품은 응답에서 뺀다. 상세·주문 가격 확정은 기존 경로를 유지한다.
q는 상품명을 한국어 형태소 단위로 검색한다. 조사나 띄어쓰기가 달라도 찾으며(무선이어폰, 무선 이어폰) 검색어의 단어가 모두 들어간 상품을 반환한다. 자주 쓰는 동의어와 영어 표기도 찾는다(셔츠, shirts). 대소문자를 구분하지 않고 특수문자는 무시한다. 가격 동률은 ID로 정렬한다. cursor는 같은 q/status/category/minPrice/maxPrice/sort 조건에서만 재사용하며 조건 변경 시 생략한다. 조회 도중 가격·상태 변경 시 실시간 목록 특성상 페이지 간 위치가 바뀔 수 있다.
category는 해당 분류 상품만 반환하며 생략하면 미분류(null)를 포함한 전체다. 미분류만 고르는 값은 없다.
minPrice, maxPrice는 대표 가격이 양 끝 값을 포함해 범위 안인 상품만 반환한다. 하나만 보내면 그쪽 경계만 적용한다.
sort=RANKING은 최근 7일 상품 상세 조회수가 많은 순이며 같으면 최신 상품이 먼저다. 순위는 1시간마다 다시 계산한다.
q/status/category/sort를 모두 생략하면 sort=LATEST와 같은 결과를 반환한다. 이전 형식의 cursor는 400 INVALID_REQUEST다. SKU가 여러 개인 상품은 한 줄로 반환한다. price는 재고가 있는 SKU의 최저가이고 모두 품절이면 전체 SKU의 최저가다. available은 모든 SKU의 합이다. 가격 정렬과 가격 기준도 이 대표 가격이다. available과 SOLD_OUT은 Core가 주기적으로 알려 주는 재고 기준이라 주문과 재고 변경이 1분 남짓 늦게 보일 수 있다. 검색 인덱스에 연결할 수 없으면 사본으로 대신 검색하지 않고 503 SERVICE_UNAVAILABLE이다.

**인증:** `[]`
**태그:** Public Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| q | query | 선택 | string |  |
| status | query | 선택 | string |  |
| category | query | 선택 | string | 목록에 없는 값은 400 INVALID_REQUEST. |
| minPrice | query | 선택 | integer | 대표 가격 하한(포함). 음수이거나 maxPrice보다 크면 400 INVALID_REQUEST. |
| maxPrice | query | 선택 | integer | 대표 가격 상한(포함). 음수이면 400 INVALID_REQUEST. |
| sort | query | 선택 | string |  |
| cursor | query | 선택 | string | 이전 응답의 nextCursor. 형식은 내부 구현이므로 변경 가능하다. |
| size | query | 선택 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 200 | 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다. 실제 가격·판매 가능량은 Core 주문 생성에서 검증한다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 503 | 상품 검색 인덱스에 연결할 수 없음 |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 | 종료 여부는 hasNext로 판단한다. 비공개 상품을 건너뛰면 items가 비어도 hasNext=true일 수 있다. | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.items&#91;&#93;.name | string | 필수 |  | — |
| data.items&#91;&#93;.mainImageUrl | string | 필수 |  | {&quot;format&quot;: &quot;uri-reference&quot;} |
| data.items&#91;&#93;.price | integer | 필수 | 대표 가격. SKU가 여러 개면 판매 중 SKU 최저가, 모두 품절이면 품절 SKU 최저가다. | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.available | integer | 필수 | 결제 대기 예약분을 제외한 주문 가능 재고. SKU가 여러 개면 salesStatus와 같은 상태인 SKU 재고의 합이다. 판매 상태와 별개이며 ON_SALE에서 0이어도 상태를 변경하지 않는다. | {&quot;minimum&quot;: 0} |
| data.items&#91;&#93;.salesStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;&#93;} |
| data.items&#91;&#93;.purchasable | boolean | 필수 | 공개 판매 상태와 상품 전체 판매 허용에 따른 Core 확인 진입 가능 표시. 재고 사본을 사용한 구매 확정이 아니다. | — |
| data.items&#91;&#93;.category | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 1단계 상품 분류. null은 미분류(기존 상품 포함)다. 요청에서 목록에 없는 값은 400 INVALID_REQUEST. | {&quot;enum&quot;: &#91;&quot;FASHION&quot;, &quot;BEAUTY&quot;, &quot;FOOD&quot;, &quot;LIVING&quot;, &quot;DIGITAL&quot;, &quot;KIDS&quot;, &quot;ETC&quot;, null&#93;} |
| data.items&#91;&#93;.originalPrice | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 | 할인 전 원래 가격(원). 모르면 null이며 화면은 세일 문구를 숨긴다. price보다 크지 않으면 화면이 세일로 보지 않는다. | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.freeShipping | &#91;&#x27;boolean&#x27;, &#x27;null&#x27;&#93; | 필수 | 무료배송 여부. 모르면 null이며 화면은 무료배송 문구를 숨긴다. | — |
| data.items&#91;&#93;.deliveryType | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 배송 유형. DAWN은 새벽도착, TODAY는 오늘출발이다. 모르면 null이며 화면은 배송 유형 문구를 숨긴다. | {&quot;enum&quot;: &#91;&quot;DAWN&quot;, &quot;TODAY&quot;, null&#93;} |
| data.nextCursor | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| data.hasNext | boolean | 필수 |  | — |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security: []
tags:
- Public Product
summary: 공개 상품 목록
operationId: listPublicProducts
description: '검색 인덱스(Elasticsearch)에서 조건에 맞는 상품을 정렬된 순서로 찾고, 이름, 사진, 가격, 재고, 판매 상태는
  응답 때 Catalog DB에서 붙인다. 판매자가 Catalog에 등록해 Core 등록까지 마친 상품만 나온다. Core가 응답하지 않아도 200을
  반환한다. 검색 인덱스는 상품 변경 뒤 몇 초 늦게 반영되며, 그 사이 삭제되거나 공개 대상이 아니게 된 상품은 응답에서 뺀다. 상세·주문 가격
  확정은 기존 경로를 유지한다.

  q는 상품명을 한국어 형태소 단위로 검색한다. 조사나 띄어쓰기가 달라도 찾으며(무선이어폰, 무선 이어폰) 검색어의 단어가 모두 들어간 상품을 반환한다.
  자주 쓰는 동의어와 영어 표기도 찾는다(셔츠, shirts). 대소문자를 구분하지 않고 특수문자는 무시한다. 가격 동률은 ID로 정렬한다. cursor는
  같은 q/status/category/minPrice/maxPrice/sort 조건에서만 재사용하며 조건 변경 시 생략한다. 조회 도중 가격·상태
  변경 시 실시간 목록 특성상 페이지 간 위치가 바뀔 수 있다.

  category는 해당 분류 상품만 반환하며 생략하면 미분류(null)를 포함한 전체다. 미분류만 고르는 값은 없다.

  minPrice, maxPrice는 대표 가격이 양 끝 값을 포함해 범위 안인 상품만 반환한다. 하나만 보내면 그쪽 경계만 적용한다.

  sort=RANKING은 최근 7일 상품 상세 조회수가 많은 순이며 같으면 최신 상품이 먼저다. 순위는 1시간마다 다시 계산한다.

  q/status/category/sort를 모두 생략하면 sort=LATEST와 같은 결과를 반환한다. 이전 형식의 cursor는 400 INVALID_REQUEST다.
  SKU가 여러 개인 상품은 한 줄로 반환한다. price는 재고가 있는 SKU의 최저가이고 모두 품절이면 전체 SKU의 최저가다. available은
  모든 SKU의 합이다. 가격 정렬과 가격 기준도 이 대표 가격이다. available과 SOLD_OUT은 Core가 주기적으로 알려 주는 재고
  기준이라 주문과 재고 변경이 1분 남짓 늦게 보일 수 있다. 검색 인덱스에 연결할 수 없으면 사본으로 대신 검색하지 않고 503 SERVICE_UNAVAILABLE이다.'
parameters:
- name: q
  in: query
  schema:
    type: string
    maxLength: 100
- name: status
  in: query
  schema:
    type: string
    enum:
    - ON_SALE
    - SOLD_OUT
- name: category
  in: query
  description: 목록에 없는 값은 400 INVALID_REQUEST.
  schema:
    type: string
    enum:
    - FASHION
    - BEAUTY
    - FOOD
    - LIVING
    - DIGITAL
    - KIDS
    - ETC
- name: minPrice
  in: query
  description: 대표 가격 하한(포함). 음수이거나 maxPrice보다 크면 400 INVALID_REQUEST.
  schema:
    type: integer
    format: int64
    minimum: 0
- name: maxPrice
  in: query
  description: 대표 가격 상한(포함). 음수이면 400 INVALID_REQUEST.
  schema:
    type: integer
    format: int64
    minimum: 0
- name: sort
  in: query
  schema:
    type: string
    enum:
    - LATEST
    - PRICE_ASC
    - PRICE_DESC
    - RANKING
    default: LATEST
- name: cursor
  in: query
  description: 이전 응답의 nextCursor. 형식은 내부 구현이므로 변경 가능하다.
  schema:
    type: string
- name: size
  in: query
  schema:
    type: integer
    minimum: 1
    maximum: 50
    default: 20
responses:
  '401':
    $ref: '#/components/responses/Unauthorized'
  '200':
    description: 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다.
      실제 가격·판매 가능량은 Core 주문 생성에서 검증한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/PublicProductListEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
                items:
                - productId: 1
                  name: 가을 니트
                  mainImageUrl: /api/commercecore/v1/product-images/10
                  price: 39000
                  available: 5
                  salesStatus: ON_SALE
                  purchasable: true
                  category: FASHION
                  originalPrice: 49000
                  freeShipping: true
                  deliveryType: DAWN
                nextCursor: null
                hasNext: false
              error: null
          zeroStock:
            value:
              success: true
              data:
                items:
                - productId: 1
                  name: 가을 니트
                  mainImageUrl: /api/commercecore/v1/product-images/10
                  price: 39000
                  available: 0
                  salesStatus: ON_SALE
                  purchasable: true
                  category: null
                  originalPrice: null
                  freeShipping: null
                  deliveryType: null
                nextCursor: null
                hasNext: false
              error: null
          empty:
            value:
              success: true
              data:
                items: []
                nextCursor: null
                hasNext: false
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '503':
    $ref: '#/components/responses/SearchUnavailable'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/products/{productId}

공개 상품 상세

Catalog에 등록한 상품은 version과 skus를 함께 반환한다. 주문할 때는 고른 옵션의 skuId와 이 version을 보낸다. 이름·사진·version은 같은 시점의 값이다. 이전 Core 상품은 version이 null이고 skus가 빈 목록이며 새 주문을 만들 수 없다.

**인증:** `[]`
**태그:** Public Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 200 | 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다. 실제 가격·판매 가능량은 Core 주문 생성에서 검증한다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 503 | 판매정보를 조회할 수 없음 |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.version | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 | 현재 상품 버전. 주문 요청의 productVersion으로 보낸다. 이전 Core 상품은 null이다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.name | string | 필수 |  | — |
| data.description | string | 필수 |  | — |
| data.mainImageUrl | string | 필수 |  | {&quot;format&quot;: &quot;uri-reference&quot;} |
| data.price | integer | 필수 | 대표 가격. 재고가 있는 SKU의 최저가이며 모두 품절이면 전체 SKU의 최저가다. 고른 옵션의 가격은 skus에 있다. | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.salesStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;&#93;} |
| data.available | integer | 필수 |  | {&quot;minimum&quot;: 0} |
| data.purchasable | boolean | 필수 | 공개 판매 상태와 상품 전체 판매 허용에 따른 Core 확인 진입 가능 표시. 재고 사본을 사용한 구매 확정이 아니다. | — |
| data.maxQuantity | integer | 필수 | 수량 입력 형식 상한 999999999. 상품 전체 판매 중지이면 0이며 실제 구매 가능량은 Core에서 검증한다. | {&quot;minimum&quot;: 0} |
| data.category | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 1단계 상품 분류. null은 미분류(기존 상품 포함)다. 요청에서 목록에 없는 값은 400 INVALID_REQUEST. | {&quot;enum&quot;: &#91;&quot;FASHION&quot;, &quot;BEAUTY&quot;, &quot;FOOD&quot;, &quot;LIVING&quot;, &quot;DIGITAL&quot;, &quot;KIDS&quot;, &quot;ETC&quot;, null&#93;} |
| data.originalPrice | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 | 할인 전 원래 가격(원). 모르면 null이며 화면은 세일 문구를 숨긴다. price보다 크지 않으면 화면이 세일로 보지 않는다. | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.freeShipping | &#91;&#x27;boolean&#x27;, &#x27;null&#x27;&#93; | 필수 | 무료배송 여부. 모르면 null이며 화면은 무료배송 문구를 숨긴다. | — |
| data.deliveryType | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 배송 유형. DAWN은 새벽도착, TODAY는 오늘출발이다. 모르면 null이며 화면은 배송 유형 문구를 숨긴다. | {&quot;enum&quot;: &#91;&quot;DAWN&quot;, &quot;TODAY&quot;, null&#93;} |
| data.skus | array | 필수 | 고른 옵션으로 SKU ID를 찾는 목록. 옵션이 없는 상품도 options가 빈 SKU 하나가 있다. 이전 Core 상품은 빈 목록이다. | — |
| data.skus&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.skus&#91;&#93;.options | array | 필수 |  | — |
| data.skus&#91;&#93;.price | integer | 필수 | 표시용 가격. 주문 금액은 Core가 계산한다. | {&quot;format&quot;: &quot;int64&quot;} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security: []
tags:
- Public Product
summary: 공개 상품 상세
operationId: getPublicProduct
description: Catalog에 등록한 상품은 version과 skus를 함께 반환한다. 주문할 때는 고른 옵션의 skuId와 이 version을
  보낸다. 이름·사진·version은 같은 시점의 값이다. 이전 Core 상품은 version이 null이고 skus가 빈 목록이며 새 주문을 만들
  수 없다.
responses:
  '401':
    $ref: '#/components/responses/Unauthorized'
  '200':
    description: 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다.
      실제 가격·판매 가능량은 Core 주문 생성에서 검증한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/PublicProductDetailEnvelope'
        examples:
          registered:
            summary: Catalog에 등록한 상품
            value:
              success: true
              data:
                productId: 100000
                version: 2
                name: 반팔 티셔츠
                description: 면 100%
                mainImageUrl: /api/catalog/v1/product-images/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08.png
                price: 19000
                salesStatus: ON_SALE
                available: 5
                purchasable: true
                maxQuantity: 999999999
                category: FASHION
                originalPrice: null
                freeShipping: null
                deliveryType: null
                skus:
                - skuId: 100000
                  options:
                  - type: COLOR
                    value: 흰색
                  price: 19000
                - skuId: 100001
                  options:
                  - type: COLOR
                    value: 검정
                  price: 21000
              error: null
          normal:
            value:
              success: true
              data:
                productId: 1
                version: null
                name: 가을 니트
                description: 울 혼방 니트
                mainImageUrl: /api/commercecore/v1/product-images/10
                price: 39000
                salesStatus: ON_SALE
                available: 5
                purchasable: true
                maxQuantity: 999999999
                category: FASHION
                originalPrice: 49000
                freeShipping: true
                deliveryType: DAWN
                skus: []
              error: null
          soldOut:
            value:
              success: true
              data:
                productId: 1
                version: null
                name: 가을 니트
                description: 울 혼방 니트
                mainImageUrl: /api/commercecore/v1/product-images/10
                price: 39000
                salesStatus: SOLD_OUT
                available: 0
                purchasable: true
                maxQuantity: 999999999
                category: null
                originalPrice: null
                freeShipping: null
                deliveryType: null
                skus: []
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    $ref: '#/components/responses/SalesUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/products/{productId}/purchase-check

주문 전 구매 가능 수량 확인



**인증:** `[]`
**태그:** Public Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |
| quantity | query | 필수 | integer | 부호·선행 0·소수점 없이 1~999999999를 전송한다. |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 200 | 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다. 실제 가격·판매 가능량은 Core 주문 생성에서 검증한다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 503 | 판매정보를 조회할 수 없음 |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.quantity | integer | 필수 |  | — |
| data.orderable | boolean | 필수 | 상품 전체 판매가 허용된 공개 상품이면 true. 사본 수량과 품절만으로 거절하지 않으며 실제 주문 승인은 Core가 판단한다. | — |
| data.reason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 상품 전체 중지는 SALE_SUSPENDED. SOLD_OUT/EXCEEDS_STOCK은 구 응답 호환 enum이며 새 사전 확인에서는 사본 재고를 이유로 반환하지 않는다. | {&quot;enum&quot;: &#91;&quot;SALE_SUSPENDED&quot;, &quot;SOLD_OUT&quot;, &quot;EXCEEDS_STOCK&quot;, null&#93;} |
| data.maxQuantity | integer | 필수 | 수량 입력 형식 상한 999999999. 상품 전체 판매 중지이면 0이며 실제 구매 가능량은 Core에서 검증한다. | — |
| data.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security: []
tags:
- Public Product
summary: 주문 전 구매 가능 수량 확인
operationId: checkPurchase
parameters:
- name: quantity
  in: query
  required: true
  description: 부호·선행 0·소수점 없이 1~999999999를 전송한다.
  schema:
    type: integer
    minimum: 1
    maximum: 999999999
responses:
  '401':
    $ref: '#/components/responses/Unauthorized'
  '200':
    description: 지연된 재고 사본은 표시 정보다. 공개 판매 상품의 주문 화면 진입을 허용하며 재고를 예약하거나 구매를 승인하지 않는다.
      실제 가격·판매 가능량은 Core 주문 생성에서 검증한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/PurchaseCheckEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
                productId: 1
                quantity: 1
                orderable: true
                reason: null
                maxQuantity: 999999999
                unitPrice: 39000
              error: null
          soldOut:
            value:
              success: true
              data:
                productId: 1
                quantity: 1
                orderable: true
                reason: null
                maxQuantity: 999999999
                unitPrice: 39000
              error: null
          exceedsStock:
            value:
              success: true
              data:
                productId: 1
                quantity: 6
                orderable: true
                reason: null
                maxQuantity: 999999999
                unitPrice: 39000
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    $ref: '#/components/responses/SalesUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/products/{productId}/coupons

상품에 적용 가능한 쿠폰

Commerce 쿠폰 이벤트로 채운 replica를 읽는다. 요청마다 Commerce를 호출하지 않는다. startsAt &lt;= 지금 &lt; endsAt인 쿠폰만 endsAt 오름차순으로 준다. 소진된 쿠폰도 soldOut=true로 준다. 회원별 보유·사용 여부는 주지 않는다. 받기와 최종 적용 판정은 Commerce가 한다. 쿠폰이 없거나 모르는 상품이면 빈 목록이다. 쿠폰 적용 예상가는 클라이언트가 판매가 - fixedDiscount(0 미만은 0)로 계산한다. 표시정보는 Commerce보다 늦을 수 있다. 보통 이벤트 전달 시간만큼 늦고, 이벤트를 놓치면 다음 주기 동기화(기본 10분)에 맞춰진다. 이 API가 실패해도 상품 상세 API에는 영향이 없다. 화면은 쿠폰 영역만 숨기고 상품은 그대로 보여 준다.

**인증:** `[]`
**태그:** Public Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.couponId | string | 필수 | Commerce 쿠폰 ID. UUID로 한정하지 않는 opaque 문자열 | {&quot;maxLength&quot;: 36} |
| data&#91;&#93;.name | string | 필수 |  | {&quot;maxLength&quot;: 100} |
| data&#91;&#93;.fixedDiscount | integer | 필수 | 정액 할인 금액(원) | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.startsAt | string | 필수 | 발급 시작 | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.endsAt | string | 필수 | 발급 종료 | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.expiresAt | string | 필수 | 발급받은 쿠폰의 사용 만료 | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.soldOut | boolean | 필수 | 발급 수량 소진 여부 | — |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security: []
tags:
- Public Product
summary: 상품에 적용 가능한 쿠폰
operationId: listProductCoupons
description: Commerce 쿠폰 이벤트로 채운 replica를 읽는다. 요청마다 Commerce를 호출하지 않는다. startsAt <=
  지금 < endsAt인 쿠폰만 endsAt 오름차순으로 준다. 소진된 쿠폰도 soldOut=true로 준다. 회원별 보유·사용 여부는 주지 않는다.
  받기와 최종 적용 판정은 Commerce가 한다. 쿠폰이 없거나 모르는 상품이면 빈 목록이다. 쿠폰 적용 예상가는 클라이언트가 판매가 - fixedDiscount(0
  미만은 0)로 계산한다. 표시정보는 Commerce보다 늦을 수 있다. 보통 이벤트 전달 시간만큼 늦고, 이벤트를 놓치면 다음 주기 동기화(기본
  10분)에 맞춰진다. 이 API가 실패해도 상품 상세 API에는 영향이 없다. 화면은 쿠폰 영역만 숨기고 상품은 그대로 보여 준다.
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ProductCouponListEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
              - couponId: coupon-opaque-id
                name: 상품 할인 쿠폰
                fixedDiscount: 1000
                startsAt: '2026-10-15T09:00:00Z'
                endsAt: '2026-10-16T09:00:00Z'
                expiresAt: '2026-10-17T09:00:00Z'
                soldOut: false
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/experiments/{experimentKey}/assignment

문구 실험 그룹 배정

상품 카드 혜택 문구 실험에서 이 사람이 볼 그룹을 준다. 로그인했으면 회원 ID, 아니면 visitorId로 배정하며 로그인했으면 visitorId는 무시한다. 같은 실험 키와 같은 사람은 항상 같은 그룹이다. SHA-256(experimentKey + &quot;:&quot; + 사람 ID) 앞 8바이트를 10000으로 나눈 나머지가 A 비율(%) x 100보다 작으면 A다. 기본 비율은 50:50이며 결과를 저장하지 않는다. 규칙은 ADR 0482 초안을 따른다.

**인증:** `[{}, {"BearerAuth": []}]`
**태그:** Copy Experiment

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| experimentKey | path | 필수 | string |  |
| visitorId | query | 선택 | string | 로그인하지 않았을 때 필수인 방문자 ID. 화면이 만들어 보관한다. |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.experimentKey | string | 필수 |  | — |
| data.group | string | 필수 | A는 지금 문구, B는 바꾼 문구다. | {&quot;enum&quot;: &#91;&quot;A&quot;, &quot;B&quot;&#93;} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security:
- {}
- BearerAuth: []
tags:
- Copy Experiment
summary: 문구 실험 그룹 배정
operationId: getCopyExperimentAssignment
description: 상품 카드 혜택 문구 실험에서 이 사람이 볼 그룹을 준다. 로그인했으면 회원 ID, 아니면 visitorId로 배정하며 로그인했으면
  visitorId는 무시한다. 같은 실험 키와 같은 사람은 항상 같은 그룹이다. SHA-256(experimentKey + ":" + 사람 ID)
  앞 8바이트를 10000으로 나눈 나머지가 A 비율(%) x 100보다 작으면 A다. 기본 비율은 50:50이며 결과를 저장하지 않는다. 규칙은
  ADR 0482 초안을 따른다.
parameters:
- name: experimentKey
  in: path
  required: true
  schema:
    type: string
    pattern: ^[a-z0-9][a-z0-9-]{0,63}$
- name: visitorId
  in: query
  required: false
  description: 로그인하지 않았을 때 필수인 방문자 ID. 화면이 만들어 보관한다.
  schema:
    type: string
    pattern: ^[A-Za-z0-9-]{1,64}$
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/CopyAssignmentEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
                experimentKey: benefit-label-v1
                group: B
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## POST /v1/behavior-events

행동 기록 묶음 수집

구매자 화면의 방문(PAGE_VIEW), 상품 상세 조회(PRODUCT_DETAIL_VIEW), 구매 클릭(PURCHASE_CLICK), 홈 배너 노출(BANNER_IMPRESSION)과 클릭(BANNER_CLICK), 상품 카드 문구 실험 노출(COPY_IMPRESSION)과 클릭(COPY_CLICK)을 묶어서 받는다. 비회원도 보낼 수 있다. Authorization이 있고 유효하면 그 회원 ID를 memberId로 붙이고, 틀리거나 만료된 토큰은 다른 공개 API처럼 401이다. 본문의 memberId는 무시한다. 한 번에 최대 50건, 본문 64KB까지이며 넘거나 본문이 JSON 객체와 events 배열이 아니면 400이다. 항목마다 검사해 틀린 항목만 버리고(rejected) 나머지는 저장한다. 필수 항목 누락, eventId·visitorId·sessionId가 UUID 형식이 아님, 모르는 eventType·screen·referrerScreen·entry·action, productId가 양의 정수가 아님, quantity가 1~99 밖, 배너 기록의 screen이 HOME이 아님, bannerId 형식이나 slot이 틀림, position이 1~99 밖, 문구 기록의 experimentKey나 copyId 형식이 틀림, group이 A나 B가 아님, occurredAt이 받은 시각보다 5분 넘게 미래이거나 24시간 넘게 과거면 버린다. 같은 요청 안의 같은 eventId는 한 번만 저장하고, 이미 저장된 eventId는 건너뛰며 둘 다 accepted로 센다. 정해진 항목만 저장하며 이름·이메일·연락처, IP, User-Agent는 저장하지 않는다. 저장한 기록은 Kafka catalog.behavior.v1(contracts/events/catalog-behavior.yaml)로 나간다.

**인증:** `[{}, {"BearerAuth": []}]`
**태그:** Behavior Event

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| events | array | 필수 | 형식이 틀린 항목은 요청 전체를 막지 않고 rejected로 센다. 본문 전체는 64KB 이하. | {&quot;maxItems&quot;: 50} |
| events&#91;&#93;.eventId | string | 필수 | 화면이 만든 UUID. 재전송해도 같은 값이며 중복 제거 기준이다. | {&quot;format&quot;: &quot;uuid&quot;} |
| events&#91;&#93;.eventType | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PAGE_VIEW&quot;, &quot;PRODUCT_DETAIL_VIEW&quot;, &quot;PURCHASE_CLICK&quot;, &quot;BANNER_IMPRESSION&quot;, &quot;BANNER_CLICK&quot;, &quot;COPY_IMPRESSION&quot;, &quot;COPY_CLICK&quot;&#93;} |
| events&#91;&#93;.occurredAt | string | 필수 | 사용자가 행동한 시각(ISO-8601 UTC). | {&quot;format&quot;: &quot;date-time&quot;} |
| events&#91;&#93;.visitorId | string | 필수 | 브라우저마다 하나인 방문자 ID. | {&quot;format&quot;: &quot;uuid&quot;} |
| events&#91;&#93;.sessionId | string | 필수 | 방문 한 번의 ID. | {&quot;format&quot;: &quot;uuid&quot;} |
| events&#91;&#93;.screen | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;HOME&quot;, &quot;PRODUCT_DETAIL&quot;, &quot;CART&quot;, &quot;CHECKOUT&quot;, &quot;COUPONS&quot;, &quot;LIVE&quot;, &quot;OTHER&quot;&#93;} |
| events&#91;&#93;.referrerScreen | schema | 선택 | PAGE_VIEW 선택 항목. 직전 화면 이름. | — |
| events&#91;&#93;.productId | integer | 선택 | PRODUCT_DETAIL_VIEW, PURCHASE_CLICK, COPY_IMPRESSION, COPY_CLICK 필수. | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| events&#91;&#93;.entry | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 | PRODUCT_DETAIL_VIEW 선택 항목. 어디서 들어왔나. | {&quot;enum&quot;: &#91;&quot;HOME&quot;, &quot;LIVE&quot;, &quot;CART&quot;, &quot;DIRECT&quot;, &quot;OTHER&quot;, null&#93;} |
| events&#91;&#93;.action | string | 선택 | PURCHASE_CLICK 필수. | {&quot;enum&quot;: &#91;&quot;BUY_NOW&quot;, &quot;ADD_TO_CART&quot;&#93;} |
| events&#91;&#93;.quantity | integer | 선택 | PURCHASE_CLICK 필수. 고른 수량. | {&quot;minimum&quot;: 1, &quot;maximum&quot;: 99} |
| events&#91;&#93;.bannerId | string | 선택 | BANNER_IMPRESSION, BANNER_CLICK 필수. 홈 배너는 GET /v1/banners의 bannerId, HOME_EXHIBITION은 기획전 ID를 문자열로 보낸다. | {&quot;pattern&quot;: &quot;^&#91;a-z0-9&#93;&#91;a-z0-9-&#93;{0,63}$&quot;} |
| events&#91;&#93;.slot | string | 선택 | BANNER_IMPRESSION, BANNER_CLICK 필수. 배너 자리. HOME_EXHIBITION은 Today&#x27;s Brand 기획전 카드다. 두 배너 기록의 screen은 HOME이어야 한다. | {&quot;enum&quot;: &#91;&quot;HOME_HERO&quot;, &quot;HOME_BRAND_TOP&quot;, &quot;HOME_BRAND_BOTTOM&quot;, &quot;HOME_EXHIBITION&quot;&#93;} |
| events&#91;&#93;.position | integer | 선택 | BANNER_IMPRESSION, BANNER_CLICK 필수. 자리 안에서 화면에 보인 순서(1부터). | {&quot;minimum&quot;: 1, &quot;maximum&quot;: 99} |
| events&#91;&#93;.experimentKey | string | 선택 | COPY_IMPRESSION, COPY_CLICK 필수. GET /v1/experiments/{experimentKey}/assignment의 실험 키. | {&quot;pattern&quot;: &quot;^&#91;a-z0-9&#93;&#91;a-z0-9-&#93;{0,63}$&quot;} |
| events&#91;&#93;.group | string | 선택 | COPY_IMPRESSION, COPY_CLICK 필수. 배정 API가 준 그룹. A는 지금 문구, B는 바꾼 문구다. | {&quot;enum&quot;: &#91;&quot;A&quot;, &quot;B&quot;&#93;} |
| events&#91;&#93;.copyId | string | 선택 | COPY_IMPRESSION, COPY_CLICK 필수. 실험 대상 문구 요소(예를 들어 free-shipping). 문구 기록의 screen은 상품 카드가 있는 어느 화면이든 된다. | {&quot;pattern&quot;: &quot;^&#91;a-z0-9&#93;&#91;a-z0-9-&#93;{0,63}$&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 202 | 받음. accepted 건수는 이번에 저장했거나 이미 저장되어 있던 기록이다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |

#### 202 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.accepted | integer | 필수 | 저장했거나 이미 저장되어 있던 건수. 같은 요청 안의 중복도 포함한다. | {&quot;minimum&quot;: 0} |
| data.rejected | integer | 필수 | 검사를 통과하지 못해 버린 건수. | {&quot;minimum&quot;: 0} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security:
- {}
- BearerAuth: []
tags:
- Behavior Event
summary: 행동 기록 묶음 수집
operationId: collectBehaviorEvents
description: 구매자 화면의 방문(PAGE_VIEW), 상품 상세 조회(PRODUCT_DETAIL_VIEW), 구매 클릭(PURCHASE_CLICK),
  홈 배너 노출(BANNER_IMPRESSION)과 클릭(BANNER_CLICK), 상품 카드 문구 실험 노출(COPY_IMPRESSION)과 클릭(COPY_CLICK)을
  묶어서 받는다. 비회원도 보낼 수 있다. Authorization이 있고 유효하면 그 회원 ID를 memberId로 붙이고, 틀리거나 만료된 토큰은
  다른 공개 API처럼 401이다. 본문의 memberId는 무시한다. 한 번에 최대 50건, 본문 64KB까지이며 넘거나 본문이 JSON 객체와
  events 배열이 아니면 400이다. 항목마다 검사해 틀린 항목만 버리고(rejected) 나머지는 저장한다. 필수 항목 누락, eventId·visitorId·sessionId가
  UUID 형식이 아님, 모르는 eventType·screen·referrerScreen·entry·action, productId가 양의 정수가
  아님, quantity가 1~99 밖, 배너 기록의 screen이 HOME이 아님, bannerId 형식이나 slot이 틀림, position이
  1~99 밖, 문구 기록의 experimentKey나 copyId 형식이 틀림, group이 A나 B가 아님, occurredAt이 받은 시각보다
  5분 넘게 미래이거나 24시간 넘게 과거면 버린다. 같은 요청 안의 같은 eventId는 한 번만 저장하고, 이미 저장된 eventId는 건너뛰며
  둘 다 accepted로 센다. 정해진 항목만 저장하며 이름·이메일·연락처, IP, User-Agent는 저장하지 않는다. 저장한 기록은 Kafka
  catalog.behavior.v1(contracts/events/catalog-behavior.yaml)로 나간다.
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/BehaviorEventBatch'
      examples:
        purchaseClick:
          value:
            events:
            - eventId: 7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21
              eventType: PURCHASE_CLICK
              occurredAt: '2026-12-09T03:12:45.120Z'
              visitorId: 0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c
              sessionId: c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e
              screen: PRODUCT_DETAIL
              productId: 501
              action: BUY_NOW
              quantity: 1
        bannerClick:
          value:
            events:
            - eventId: 8c1f3d2b-5a2e-4d3f-8b62-4e8a7d1c9f32
              eventType: BANNER_CLICK
              occurredAt: '2026-12-09T03:12:35.500Z'
              visitorId: 0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c
              sessionId: c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e
              screen: HOME
              bannerId: promo-today
              slot: HOME_HERO
              position: 1
        copyImpression:
          value:
            events:
            - eventId: 6f4c7a5e-8d5b-4a6c-9e95-7b1d0a4f2c65
              eventType: COPY_IMPRESSION
              occurredAt: '2026-12-09T03:12:31.400Z'
              visitorId: 0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c
              sessionId: c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e
              screen: HOME
              experimentKey: benefit-label-v1
              group: A
              copyId: free-shipping
              productId: 501
responses:
  '202':
    description: 받음. accepted 건수는 이번에 저장했거나 이미 저장되어 있던 기록이다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/BehaviorEventResultEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
                accepted: 1
                rejected: 0
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/banners

지금 걸린 홈 배너

게시 일정의 startsAt &lt;= 지금 &lt; endsAt인 배너를 모든 자리 한꺼번에 준다. 기간이 지났거나 아직 시작하지 않은 배너는 주지 않는다. slot 오름차순, 같은 slot 안에서는 displayOrder 오름차순(같으면 bannerId 오름차순)이다. 같은 배너가 여러 자리에 걸리면 자리마다 한 건씩 온다. 브랜드 광고의 주간 자리 바꿈은 주마다 다른 slot의 일정으로 적어 두므로 응답의 slot이 주마다 바뀐다. 걸린 배너가 없으면 빈 목록이다. 로그인 여부와 관계없이 같은 결과다. 배너 등록, 수정 API는 없고 Catalog DB 마이그레이션으로 관리한다.

**인증:** `[{}, {"BearerAuth": []}]`
**태그:** Home Banner

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.bannerId | string | 필수 | 배너 고정 ID. 바뀌지 않으므로 배너 노출, 클릭 행동 로그에 그대로 싣는다. | {&quot;pattern&quot;: &quot;^&#91;a-z0-9&#93;&#91;a-z0-9-&#93;{0,63}$&quot;} |
| data&#91;&#93;.slot | string | 필수 | 배너 자리. HOME_HERO는 메인 배너(방송 슬라이드 뒤), HOME_BRAND_TOP은 추천 상품 아래 브랜드 띠 배너, HOME_BRAND_BOTTOM은 Today&#x27;s Brand 아래 브랜드 띠 배너다. 행동 로그에 bannerId와 함께 싣는다. | {&quot;enum&quot;: &#91;&quot;HOME_HERO&quot;, &quot;HOME_BRAND_TOP&quot;, &quot;HOME_BRAND_BOTTOM&quot;&#93;} |
| data&#91;&#93;.displayOrder | integer | 필수 | 같은 자리 안의 순서. 작을수록 먼저 보인다. | {&quot;minimum&quot;: 0} |
| data&#91;&#93;.eyebrow | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 제목 앞 작은 문구. 메인 배너는 머리말(예 오특), 브랜드 배너는 브랜드 앞 문구(예 단계별 피부 보습,)다. | {&quot;maxLength&quot;: 50} |
| data&#91;&#93;.headline | array | 필수 | 제목. 원소 하나가 화면의 한 줄이다. 브랜드 배너는 브랜드 이름이다. | {&quot;minItems&quot;: 1} |
| data&#91;&#93;.description | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;maxLength&quot;: 200} |
| data&#91;&#93;.tags | array | 필수 | 해시태그(# 없이). 없으면 빈 목록 | — |
| data&#91;&#93;.art | array | 필수 | 그림 대신 쓰는 이모지. 없으면 빈 목록 | — |
| data&#91;&#93;.imageUrl | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 배너 그림 주소. 지금 기본 배너는 모두 null이고 화면은 art를 쓴다. | {&quot;maxLength&quot;: 500} |
| data&#91;&#93;.linkUrl | string | 필수 | 누르면 가는 화면 경로. 브랜드 배너는 그 브랜드의 상품 검색(/?q=브랜드, URL 인코딩)이다. | {&quot;maxLength&quot;: 500} |
| data&#91;&#93;.ctaLabel | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 버튼 문구. 버튼이 없는 배너는 null | {&quot;maxLength&quot;: 50} |
| data&#91;&#93;.tone | string | 필수 | 화면이 정한 바탕색 이름. 지금 값은 메인 배너 berry, raspberry, plum, 브랜드 배너 sand, fog다. 화면이 모르는 값이면 기본색을 쓴다. | {&quot;maxLength&quot;: 32} |
| error | null | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security:
- {}
- BearerAuth: []
tags:
- Home Banner
summary: 지금 걸린 홈 배너
operationId: listCurrentBanners
description: 게시 일정의 startsAt <= 지금 < endsAt인 배너를 모든 자리 한꺼번에 준다. 기간이 지났거나 아직 시작하지 않은
  배너는 주지 않는다. slot 오름차순, 같은 slot 안에서는 displayOrder 오름차순(같으면 bannerId 오름차순)이다. 같은 배너가
  여러 자리에 걸리면 자리마다 한 건씩 온다. 브랜드 광고의 주간 자리 바꿈은 주마다 다른 slot의 일정으로 적어 두므로 응답의 slot이 주마다
  바뀐다. 걸린 배너가 없으면 빈 목록이다. 로그인 여부와 관계없이 같은 결과다. 배너 등록, 수정 API는 없고 Catalog DB 마이그레이션으로
  관리한다.
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/BannerListEnvelope'
        examples:
          normal:
            value:
              success: true
              data:
              - bannerId: cozyhome
                slot: HOME_BRAND_BOTTOM
                displayOrder: 1
                eyebrow: 포근한 겨울 침실,
                headline:
                - 코지홈
                description: null
                tags:
                - 극세사이불
                - 무드등
                - 수면양말
                art:
                - 🛏️
                - 🕯️
                - 🧸
                imageUrl: null
                linkUrl: /?q=%EC%BD%94%EC%A7%80%ED%99%88
                ctaLabel: null
                tone: fog
              - bannerId: sugyeol
                slot: HOME_BRAND_TOP
                displayOrder: 1
                eyebrow: 단계별 피부 보습,
                headline:
                - 수분결
                description: null
                tags:
                - 수분케어
                - 보습케어
                - 시카케어
                art:
                - 🧴
                - 🌿
                - 🧼
                imageUrl: null
                linkUrl: /?q=%EC%88%98%EB%B6%84%EA%B2%B0
                ctaLabel: null
                tone: sand
              - bannerId: promo-today
                slot: HOME_HERO
                displayOrder: 1
                eyebrow: 오특
                headline:
                - 오늘만 만나는
                - 라이브 특가
                description: 오늘 진행하는 라이브를 한곳에 모았어요.
                tags: []
                art: []
                imageUrl: null
                linkUrl: /today
                ctaLabel: 오늘의 라이브 보기
                tone: berry
              error: null
  '401':
    $ref: '#/components/responses/Unauthorized'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/products/

누락된 ID 요청 거절

끝의 /는 목록 경로와 별도 매핑이다. ID가 비어 있는 요청에 400 INVALID_REQUEST를 반환한다.

**인증:** `[]`
**태그:** Public Product

### 응답

| 상태 코드 | 설명 |
|---|---|
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 503 | 판매정보를 조회할 수 없음 |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
operationId: missingPublicProductId
summary: 누락된 ID 요청 거절
description: 끝의 /는 목록 경로와 별도 매핑이다. ID가 비어 있는 요청에 400 INVALID_REQUEST를 반환한다.
tags:
- Public Product
security: []
responses:
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '503':
    $ref: '#/components/responses/SalesUnavailable'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/seller/products

본인 상품 목록

로그인한 판매자가 Catalog에 등록한 상품만 최근 등록한 순서로 조회한다. 품절 상품과 Core에 등록 중인 상품(READY)은 포함하고 삭제한 상품과 이전 Core 상품은 뺀다. items 한 건은 등록·수정 응답과 같은 형식이다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| page | query | 선택 | integer |  |
| size | query | 선택 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 본인 상품 페이지. 마지막 페이지를 넘으면 items가 빈 목록이다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.items&#91;&#93;.version | integer | 필수 | 이름·설명·사진이 바뀔 때마다 1 오른다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.name | string | 필수 |  | — |
| data.items&#91;&#93;.description | string | 필수 |  | — |
| data.items&#91;&#93;.category | schema | 필수 |  | — |
| data.items&#91;&#93;.mainImageUrl | string | 필수 |  | — |
| data.items&#91;&#93;.status | string | 필수 | READY면 Core에 SKU를 등록하는 중이라 아직 주문할 수 없다. | {&quot;enum&quot;: &#91;&quot;READY&quot;, &quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;, &quot;PRIVATE&quot;&#93;} |
| data.items&#91;&#93;.skus | array | 필수 |  | — |
| data.page | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.size | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 100} |
| data.totalElements | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: 본인 상품 목록
operationId: listSellerProducts
description: 로그인한 판매자가 Catalog에 등록한 상품만 최근 등록한 순서로 조회한다. 품절 상품과 Core에 등록 중인 상품(READY)은
  포함하고 삭제한 상품과 이전 Core 상품은 뺀다. items 한 건은 등록·수정 응답과 같은 형식이다.
parameters:
- name: page
  in: query
  schema:
    type: integer
    format: int32
    minimum: 0
    default: 0
- name: size
  in: query
  schema:
    type: integer
    format: int32
    minimum: 1
    maximum: 100
    default: 20
responses:
  '200':
    description: 본인 상품 페이지. 마지막 페이지를 넘으면 items가 빈 목록이다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/SellerProductPageEnvelope'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## POST /v1/seller/products/registrations

상품·사진·옵션·SKU 등록

상품과 SKU를 저장하고 버전 1의 표시 이력을 남긴 뒤 Core에 SKU를 등록한다. Core가 응답하지 않아도 201이며 status가 READY다. 이때는 1분마다 다시 등록하고, 모든 SKU를 등록하면 ON_SALE 또는 SOLD_OUT이 된다. 같은 판매자가 같은 키로 다시 보내면 내용을 비교하지 않고 이미 등록한 상품의 현재 값을 반환한다. SKU가 둘 이상이면 모든 SKU가 같은 종류의 옵션을 가져야 하고 조합이 서로 달라야 한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| X-Idempotency-Key | header | 필수 | string | 등록 화면이 만든 키. 재시도할 때 같은 값을 보낸다. |

### 요청 본문

본문: 필수

**multipart/form-data**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| request | object | 필수 | 이름·설명·옵션 값은 앞뒤 공백을 뺀 값을 저장하고 길이도 그 값으로 검사한다. | — |
| request.name | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 100} |
| request.description | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 2000} |
| request.category | schema | 선택 | 생략하거나 null이면 미분류다. | — |
| request.skus | array | 필수 |  | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| request.skus&#91;&#93;.options | array | 선택 | 옵션 종류마다 값 하나. SKU가 하나면 생략할 수 있다. | — |
| request.skus&#91;&#93;.price | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| request.skus&#91;&#93;.initialStock | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| file | string | 필수 | 대표 사진. 5MB 이하 JPEG 또는 PNG. | {&quot;format&quot;: &quot;binary&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 201 | 등록한 상품. 같은 키로 다시 보낸 요청도 201이다. |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |

#### 201 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.version | integer | 필수 | 이름·설명·사진이 바뀔 때마다 1 오른다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.name | string | 필수 |  | — |
| data.description | string | 필수 |  | — |
| data.category | schema | 필수 |  | — |
| data.mainImageUrl | string | 필수 |  | — |
| data.status | string | 필수 | READY면 Core에 SKU를 등록하는 중이라 아직 주문할 수 없다. | {&quot;enum&quot;: &#91;&quot;READY&quot;, &quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;, &quot;PRIVATE&quot;&#93;} |
| data.skus | array | 필수 |  | — |
| data.skus&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.skus&#91;&#93;.options | array | 필수 |  | — |
| data.skus&#91;&#93;.price | integer | 필수 | 등록하거나 마지막으로 바꾼 가격 | {&quot;format&quot;: &quot;int64&quot;} |
| data.skus&#91;&#93;.available | integer | 필수 | Core가 마지막으로 알려 준 재고. 주문과 재고 변경이 1분 남짓 늦게 보일 수 있다. | {&quot;format&quot;: &quot;int32&quot;} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: 상품·사진·옵션·SKU 등록
operationId: registerProduct
description: 상품과 SKU를 저장하고 버전 1의 표시 이력을 남긴 뒤 Core에 SKU를 등록한다. Core가 응답하지 않아도 201이며
  status가 READY다. 이때는 1분마다 다시 등록하고, 모든 SKU를 등록하면 ON_SALE 또는 SOLD_OUT이 된다. 같은 판매자가
  같은 키로 다시 보내면 내용을 비교하지 않고 이미 등록한 상품의 현재 값을 반환한다. SKU가 둘 이상이면 모든 SKU가 같은 종류의 옵션을 가져야
  하고 조합이 서로 달라야 한다.
parameters:
- name: X-Idempotency-Key
  in: header
  required: true
  description: 등록 화면이 만든 키. 재시도할 때 같은 값을 보낸다.
  schema:
    type: string
    minLength: 1
    maxLength: 64
requestBody:
  required: true
  content:
    multipart/form-data:
      schema:
        type: object
        required:
        - request
        - file
        properties:
          request:
            $ref: '#/components/schemas/RegisterProductRequest'
          file:
            type: string
            format: binary
            description: 대표 사진. 5MB 이하 JPEG 또는 PNG.
      encoding:
        request:
          contentType: application/json
responses:
  '201':
    description: 등록한 상품. 같은 키로 다시 보낸 요청도 201이다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/SellerProductEnvelope'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## PATCH /v1/seller/products/{productId}

상품 이름·설명·사진·카테고리 수정

보낸 항목만 바꾼다. 이름·설명·사진 중 실제로 바뀐 것이 있으면 버전이 1 오르고 같은 트랜잭션에서 이력을 남긴다. 카테고리만 바꾸거나 같은 내용을 보내면 버전은 그대로다. 옵션·가격·재고는 바꾸지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |

### 요청 본문

본문: 필수

**multipart/form-data**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| request | object | 필수 | 보내지 않은 항목은 그대로 둔다. | — |
| request.version | integer | 필수 | 화면이 마지막으로 읽은 상품 버전. 현재 버전과 다르면 409다. | {&quot;format&quot;: &quot;int32&quot;} |
| request.name | string | 선택 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 100} |
| request.description | string | 선택 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 2000} |
| request.category | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 | 1단계 상품 분류. null은 미분류(기존 상품 포함)다. 요청에서 목록에 없는 값은 400 INVALID_REQUEST. | {&quot;enum&quot;: &#91;&quot;FASHION&quot;, &quot;BEAUTY&quot;, &quot;FOOD&quot;, &quot;LIVING&quot;, &quot;DIGITAL&quot;, &quot;KIDS&quot;, &quot;ETC&quot;, null&#93;} |
| file | string | 선택 | 새 대표 사진. 바꾸지 않으면 보내지 않는다. | {&quot;format&quot;: &quot;binary&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 수정한 상품 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 409 | 다른 수정이 먼저 반영됨. 최신 상품을 확인한 뒤 다시 시도한다. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.version | integer | 필수 | 이름·설명·사진이 바뀔 때마다 1 오른다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.name | string | 필수 |  | — |
| data.description | string | 필수 |  | — |
| data.category | schema | 필수 |  | — |
| data.mainImageUrl | string | 필수 |  | — |
| data.status | string | 필수 | READY면 Core에 SKU를 등록하는 중이라 아직 주문할 수 없다. | {&quot;enum&quot;: &#91;&quot;READY&quot;, &quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;, &quot;PRIVATE&quot;&#93;} |
| data.skus | array | 필수 |  | — |
| data.skus&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.skus&#91;&#93;.options | array | 필수 |  | — |
| data.skus&#91;&#93;.price | integer | 필수 | 등록하거나 마지막으로 바꾼 가격 | {&quot;format&quot;: &quot;int64&quot;} |
| data.skus&#91;&#93;.available | integer | 필수 | Core가 마지막으로 알려 준 재고. 주문과 재고 변경이 1분 남짓 늦게 보일 수 있다. | {&quot;format&quot;: &quot;int32&quot;} |
| error | null | 필수 |  | — |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 409 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: 상품 이름·설명·사진·카테고리 수정
operationId: updateProduct
description: 보낸 항목만 바꾼다. 이름·설명·사진 중 실제로 바뀐 것이 있으면 버전이 1 오르고 같은 트랜잭션에서 이력을 남긴다. 카테고리만
  바꾸거나 같은 내용을 보내면 버전은 그대로다. 옵션·가격·재고는 바꾸지 않는다.
requestBody:
  required: true
  content:
    multipart/form-data:
      schema:
        type: object
        required:
        - request
        properties:
          request:
            $ref: '#/components/schemas/UpdateProductRequest'
          file:
            type: string
            format: binary
            description: 새 대표 사진. 바꾸지 않으면 보내지 않는다.
      encoding:
        request:
          contentType: application/json
responses:
  '200':
    description: 수정한 상품
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/SellerProductEnvelope'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/VersionConflict'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## DELETE /v1/seller/products/{productId}

상품 삭제

상품을 삭제하고 Core에서 모든 SKU의 판매를 끝낸다. Core가 응답하지 않으면 1분마다 다시 시도한다. 이전 주문이 참조하는 버전별 이력과 사진은 남긴다. 이미 삭제한 상품도 204다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |
| version | query | 필수 | integer | 화면이 마지막으로 읽은 상품 버전 |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 삭제함 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 409 | 다른 수정이 먼저 반영됨. 최신 상품을 확인한 뒤 다시 시도한다. |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 409 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: 상품 삭제
operationId: deleteProduct
description: 상품을 삭제하고 Core에서 모든 SKU의 판매를 끝낸다. Core가 응답하지 않으면 1분마다 다시 시도한다. 이전 주문이
  참조하는 버전별 이력과 사진은 남긴다. 이미 삭제한 상품도 204다.
parameters:
- name: version
  in: query
  required: true
  description: 화면이 마지막으로 읽은 상품 버전
  schema:
    type: integer
    format: int32
    minimum: 1
responses:
  '204':
    description: 삭제함
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/VersionConflict'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## PUT /v1/seller/products/{productId}/skus/{skuId}/price

SKU 판매 가격 변경

Core의 가격을 바꾼 뒤 상품 상세와 목록에 보이는 가격도 바꾼다. 상품 버전은 그대로다. 같은 가격으로 다시 보내도 결과가 같으므로 5xx를 받으면 같은 요청을 다시 보낸다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |
| skuId | path | 필수 | integer |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| price | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 변경함 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 409 | 상품을 Core에 등록하는 중이거나 Core의 판매자와 다름. 아무것도 바꾸지 않았다. |
| 503 | Core의 처리 결과를 확인하지 못함. 같은 가격으로 다시 보낸다. |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 409 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: SKU 판매 가격 변경
operationId: changeSkuPrice
description: Core의 가격을 바꾼 뒤 상품 상세와 목록에 보이는 가격도 바꾼다. 상품 버전은 그대로다. 같은 가격으로 다시 보내도 결과가
  같으므로 5xx를 받으면 같은 요청을 다시 보낸다.
requestBody:
  required: true
  content:
    application/json:
      schema:
        type: object
        required:
        - price
        properties:
          price:
            type: integer
            format: int64
            minimum: 1
            example: 12000
responses:
  '204':
    description: 변경함
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/SkuConflict'
  '503':
    $ref: '#/components/responses/PriceChangeUnknown'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
  - $ref: '#/components/parameters/SkuId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## POST /v1/seller/products/{productId}/skus/{skuId}/stock-adjustments

SKU 재고 증감

Core의 주문 가능 재고에 수량을 더하거나 뺀다. 재고가 0보다 작아지는 요청은 400이다. 같은 요청을 다시 보내면 두 번 적용되므로 5xx를 받아도 자동으로 다시 보내지 않는다. 상세·목록에 보이는 재고와 품절 상태는 Core가 바뀐 재고를 알려 준 뒤(1분 남짓) 바뀐다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Product

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | path | 필수 | integer |  |
| skuId | path | 필수 | integer |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| quantityDelta | integer | 필수 | 더할 수량. 음수면 줄인다. | {&quot;format&quot;: &quot;int32&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 적용함 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |
| 404 | 대상이 없거나 공개 대상이 아님 |
| 409 | 상품을 Core에 등록하는 중이거나 Core의 판매자와 다름. 아무것도 바꾸지 않았다. |
| 503 | Core의 처리 결과를 확인하지 못함. 이미 적용됐을 수 있으므로 자동으로 다시 보내지 않는다. |

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 409 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 503 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
x-required-roles:
- SELLER
tags:
- Seller Product
summary: SKU 재고 증감
operationId: adjustSkuStock
description: Core의 주문 가능 재고에 수량을 더하거나 뺀다. 재고가 0보다 작아지는 요청은 400이다. 같은 요청을 다시 보내면 두
  번 적용되므로 5xx를 받아도 자동으로 다시 보내지 않는다. 상세·목록에 보이는 재고와 품절 상태는 Core가 바뀐 재고를 알려 준 뒤(1분 남짓)
  바뀐다.
requestBody:
  required: true
  content:
    application/json:
      schema:
        type: object
        required:
        - quantityDelta
        properties:
          quantityDelta:
            type: integer
            format: int32
            description: 더할 수량. 음수면 줄인다.
            example: 5
responses:
  '204':
    description: 적용함
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/SkuConflict'
  '503':
    $ref: '#/components/responses/StockAdjustmentUnknown'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/ProductId'
  - $ref: '#/components/parameters/SkuId'
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## GET /v1/product-images/{imageKey}

상품 사진 파일 조회

파일 내용으로 만든 키라 같은 주소의 내용은 바뀌지 않는다. 상품을 수정하거나 삭제해도 이전 사진을 계속 조회할 수 있다.

**인증:** `[]`
**태그:** Product Image

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| imageKey | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 저장된 원본 파일. 1년 immutable cache와 nosniff 헤더를 포함한다. |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 404 | 대상이 없거나 공개 대상이 아님 |

#### 200 · image/png

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|

#### 200 · image/jpeg

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 404 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security: []
tags:
- Product Image
summary: 상품 사진 파일 조회
operationId: getProductImage
description: 파일 내용으로 만든 키라 같은 주소의 내용은 바뀌지 않는다. 상품을 수정하거나 삭제해도 이전 사진을 계속 조회할 수 있다.
parameters:
- name: imageKey
  in: path
  required: true
  schema:
    type: string
    pattern: ^[0-9a-f]{64}\.(jpg|png)$
responses:
  '200':
    description: 저장된 원본 파일. 1년 immutable cache와 nosniff 헤더를 포함한다.
    content:
      image/png:
        schema:
          type: string
          format: binary
      image/jpeg:
        schema:
          type: string
          format: binary
  '401':
    $ref: '#/components/responses/Unauthorized'
  '404':
    $ref: '#/components/responses/NotFound'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## POST /v1/internal/product-displays

상품 버전별 이름·사진·옵션 일괄 조회

이름과 사진은 요청한 버전의 값이고 옵션은 현재 표기다. 없는 버전과 상품에 속하지 않는 SKU는 items에서 빼고 200으로 응답한다. 숨기거나 삭제한 상품도 이력이 있으면 orderable=false로 포함한다. 새 주문을 받을 때만 orderable을 확인하고 지난 주문을 보여줄 때는 쓰지 않는다. 같은 SKU의 여러 버전을 함께 조회할 수 있으며 응답은 skuId와 version으로 구분한다. items의 순서는 요청 순서와 다를 수 있다. 5xx와 시간 초과는 조회 실패이며 없는 버전으로 처리하면 안 된다.

**인증:** `[{"ServiceToken": []}]`
**태그:** Internal Product

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 필수 | 같은 SKU의 서로 다른 버전은 함께 보낼 수 있다. skuId와 version이 모두 같은 항목을 두 번 보내면 400이다. | {&quot;maxItems&quot;: 100} |
| items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.version | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |

```json
{
  "items": [
    {
      "skuId": 101,
      "productId": 10,
      "version": 1
    }
  ]
}
```

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 찾은 상품 표시 정보 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.items&#91;&#93;.version | integer | 필수 | name과 imageUrl이 속한 상품 버전 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.name | string | 필수 |  | — |
| data.items&#91;&#93;.imageUrl | string | 필수 |  | — |
| data.items&#91;&#93;.orderable | boolean | 필수 | 상품이 지금 새 주문을 받을 수 있는지. 요청한 버전이 아니라 상품의 현재 상태로 정한다. 공개·품절이면 true, 숨김·삭제했거나 Core에 SKU를 등록하는 중이면 false다. 재고는 Core가 판단한다. | — |
| data.items&#91;&#93;.options | array | 필수 |  | — |
| error | null | 필수 |  | — |

```json
{
  "success": true,
  "data": {
    "items": [
      {
        "skuId": 101,
        "version": 1,
        "name": "반팔 티셔츠",
        "imageUrl": "/api/catalog/v1/product-images/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08.png",
        "orderable": true,
        "options": [
          {
            "type": "COLOR",
            "value": "흰색"
          }
        ]
      }
    ]
  },
  "error": null
}
```

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security:
- ServiceToken: []
x-allowed-callers:
- commercecore
tags:
- Internal Product
summary: 상품 버전별 이름·사진·옵션 일괄 조회
operationId: findProductDisplays
description: 이름과 사진은 요청한 버전의 값이고 옵션은 현재 표기다. 없는 버전과 상품에 속하지 않는 SKU는 items에서 빼고 200으로
  응답한다. 숨기거나 삭제한 상품도 이력이 있으면 orderable=false로 포함한다. 새 주문을 받을 때만 orderable을 확인하고 지난
  주문을 보여줄 때는 쓰지 않는다. 같은 SKU의 여러 버전을 함께 조회할 수 있으며 응답은 skuId와 version으로 구분한다. items의
  순서는 요청 순서와 다를 수 있다. 5xx와 시간 초과는 조회 실패이며 없는 버전으로 처리하면 안 된다.
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/ProductDisplayRequest'
      example:
        items:
        - skuId: 101
          productId: 10
          version: 1
responses:
  '200':
    description: 찾은 상품 표시 정보
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ProductDisplayEnvelope'
        example:
          success: true
          data:
            items:
            - skuId: 101
              version: 1
              name: 반팔 티셔츠
              imageUrl: /api/catalog/v1/product-images/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08.png
              orderable: true
              options:
              - type: COLOR
                value: 흰색
          error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## POST /v1/internal/product-displays/current

SKU별 현재 상품 이름·사진·옵션 일괄 조회

장바구니처럼 SKU ID만 아는 곳에서 사용한다. version·name·imageUrl은 같은 시점의 현재 값이며 주문할 때 이 version을 보낸다. 숨기거나 삭제한 상품도 orderable=false로 포함한다. 없는 SKU는 items에서 빼고 200으로 응답한다. items의 순서는 요청 순서와 다를 수 있다. 5xx와 시간 초과는 조회 실패이며 없는 SKU로 처리하면 안 된다.

**인증:** `[{"ServiceToken": []}]`
**태그:** Internal Product

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| skuIds | array | 필수 | 같은 skuId를 두 번 보내면 400이다. | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |

```json
{
  "skuIds": [
    101,
    102
  ]
}
```

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 찾은 상품 표시 정보 |
| 400 | 요청 형식 또는 값이 올바르지 않음 |
| 401 | 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401. |
| 403 | 역할이나 호출 서비스가 다르거나 본인 상품이 아님 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data.items&#91;&#93;.version | integer | 필수 | name과 imageUrl이 속한 상품 버전 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.name | string | 필수 |  | — |
| data.items&#91;&#93;.imageUrl | string | 필수 |  | — |
| data.items&#91;&#93;.orderable | boolean | 필수 | 상품이 지금 새 주문을 받을 수 있는지. 요청한 버전이 아니라 상품의 현재 상태로 정한다. 공개·품절이면 true, 숨김·삭제했거나 Core에 SKU를 등록하는 중이면 false다. 재고는 Core가 판단한다. | — |
| data.items&#91;&#93;.options | array | 필수 |  | — |
| error | null | 필수 |  | — |

```json
{
  "success": true,
  "data": {
    "items": [
      {
        "skuId": 101,
        "version": 2,
        "name": "반팔 티셔츠",
        "imageUrl": "/api/catalog/v1/product-images/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08.png",
        "orderable": true,
        "options": [
          {
            "type": "COLOR",
            "value": "흰색"
          }
        ]
      }
    ]
  },
  "error": null
}
```

#### 400 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 401 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

#### 403 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | null | 필수 |  | — |
| error | object | 필수 |  | — |
| error.code | string | 필수 |  | — |
| error.message | string | 필수 |  | — |
| error.requestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |

### 계약 원문

```yaml
security:
- ServiceToken: []
x-allowed-callers:
- commercecore
tags:
- Internal Product
summary: SKU별 현재 상품 이름·사진·옵션 일괄 조회
operationId: findCurrentProductDisplays
description: 장바구니처럼 SKU ID만 아는 곳에서 사용한다. version·name·imageUrl은 같은 시점의 현재 값이며 주문할
  때 이 version을 보낸다. 숨기거나 삭제한 상품도 orderable=false로 포함한다. 없는 SKU는 items에서 빼고 200으로 응답한다.
  items의 순서는 요청 순서와 다를 수 있다. 5xx와 시간 초과는 조회 실패이며 없는 SKU로 처리하면 안 된다.
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/CurrentProductDisplayRequest'
      example:
        skuIds:
        - 101
        - 102
responses:
  '200':
    description: 찾은 상품 표시 정보
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ProductDisplayEnvelope'
        example:
          success: true
          data:
            items:
            - skuId: 101
              version: 2
              name: 반팔 티셔츠
              imageUrl: /api/catalog/v1/product-images/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08.png
              orderable: true
              options:
              - type: COLOR
                value: 흰색
          error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8082
  description: Shopping 서비스 로컬 실행 주소 (port 8082)
- url: http://dev-catalog-service:8080
  description: Shopping 서비스 dev 네임스페이스 Service 주소 (컨테이너 port 8080)
```

## 전체 스키마 원본

공통·순환 참조는 계약의 components 정의를 따릅니다.

### catalog-service.yaml

```yaml
components:
  responses:
    Unauthorized:
      description: 인증 누락 또는 위조·만료 토큰. 공개 경로라도 잘못된 Bearer를 보내면 401.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            unauthorized:
              value:
                success: false
                data: null
                error:
                  code: UNAUTHORIZED
                  message: 인증이 필요합니다.
                  requestId: request-001
    BadRequest:
      description: 요청 형식 또는 값이 올바르지 않음
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            invalidRequest:
              value:
                success: false
                data: null
                error:
                  code: INVALID_REQUEST
                  message: 잘못된 요청입니다.
                  requestId: request-001
    SearchUnavailable:
      description: 상품 검색 인덱스에 연결할 수 없음
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            searchUnavailable:
              value:
                success: false
                data: null
                error:
                  code: SERVICE_UNAVAILABLE
                  message: 상품 검색을 잠시 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.
                  requestId: request-001
    NotFound:
      description: 대상이 없거나 공개 대상이 아님
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            notFound:
              value:
                success: false
                data: null
                error:
                  code: NOT_FOUND
                  message: 대상을 찾을 수 없습니다.
                  requestId: request-001
    SalesUnavailable:
      description: 판매정보를 조회할 수 없음
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            salesUnavailable:
              value:
                success: false
                data: null
                error:
                  code: SALES_INFO_UNAVAILABLE
                  message: 판매정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.
                  requestId: request-001
    Forbidden:
      description: 역할이나 호출 서비스가 다르거나 본인 상품이 아님
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            forbidden:
              value:
                success: false
                data: null
                error:
                  code: FORBIDDEN
                  message: 접근 권한이 없습니다.
                  requestId: request-001
    VersionConflict:
      description: 다른 수정이 먼저 반영됨. 최신 상품을 확인한 뒤 다시 시도한다.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            versionConflict:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 다른 수정이 먼저 반영되었습니다. 최신 내용을 확인한 뒤 다시 시도해 주세요.
                  requestId: request-001
    SkuConflict:
      description: 상품을 Core에 등록하는 중이거나 Core의 판매자와 다름. 아무것도 바꾸지 않았다.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            registering:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 상품을 등록하는 중이라 아직 바꿀 수 없습니다. 잠시 후 다시 시도해 주세요.
                  requestId: request-001
    PriceChangeUnknown:
      description: Core의 처리 결과를 확인하지 못함. 같은 가격으로 다시 보낸다.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            priceChangeUnknown:
              value:
                success: false
                data: null
                error:
                  code: SERVICE_UNAVAILABLE
                  message: 가격 변경 결과를 확인하지 못했습니다. 같은 가격으로 다시 시도해 주세요.
                  requestId: request-001
    StockAdjustmentUnknown:
      description: Core의 처리 결과를 확인하지 못함. 이미 적용됐을 수 있으므로 자동으로 다시 보내지 않는다.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            stockAdjustmentUnknown:
              value:
                success: false
                data: null
                error:
                  code: SERVICE_UNAVAILABLE
                  message: 재고가 변경됐는지 확인하지 못했습니다. 다시 요청하면 두 번 적용될 수 있으니 현재 재고를 먼저 확인해
                    주세요.
                  requestId: request-001
  schemas:
    ErrorEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: false
        data:
          type: 'null'
        error:
          $ref: '#/components/schemas/ApiError'
    ApiError:
      $ref: ./common.yaml#/components/schemas/ApiError
    PublicProductListEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          $ref: '#/components/schemas/PublicProductList'
        error:
          type: 'null'
    PublicProductList:
      type: object
      required:
      - items
      - nextCursor
      - hasNext
      description: 종료 여부는 hasNext로 판단한다. 비공개 상품을 건너뛰면 items가 비어도 hasNext=true일 수 있다.
      properties:
        items:
          type: array
          items:
            $ref: '#/components/schemas/PublicProductItem'
        nextCursor:
          type:
          - string
          - 'null'
        hasNext:
          type: boolean
    PublicProductItem:
      type: object
      required:
      - productId
      - name
      - mainImageUrl
      - price
      - available
      - salesStatus
      - purchasable
      - category
      - originalPrice
      - freeShipping
      - deliveryType
      properties:
        productId:
          type: integer
          format: int64
        name:
          type: string
        mainImageUrl:
          type: string
          format: uri-reference
        price:
          type: integer
          format: int64
          minimum: 0
          description: 대표 가격. SKU가 여러 개면 판매 중 SKU 최저가, 모두 품절이면 품절 SKU 최저가다.
        available:
          type: integer
          minimum: 0
          description: 결제 대기 예약분을 제외한 주문 가능 재고. SKU가 여러 개면 salesStatus와 같은 상태인 SKU
            재고의 합이다. 판매 상태와 별개이며 ON_SALE에서 0이어도 상태를 변경하지 않는다.
        salesStatus:
          type: string
          enum:
          - ON_SALE
          - SOLD_OUT
        purchasable:
          type: boolean
          description: 공개 판매 상태와 상품 전체 판매 허용에 따른 Core 확인 진입 가능 표시. 재고 사본을 사용한 구매 확정이
            아니다.
        category:
          $ref: '#/components/schemas/ProductCategory'
        originalPrice:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 0
          description: 할인 전 원래 가격(원). 모르면 null이며 화면은 세일 문구를 숨긴다. price보다 크지 않으면 화면이
            세일로 보지 않는다.
        freeShipping:
          type:
          - boolean
          - 'null'
          description: 무료배송 여부. 모르면 null이며 화면은 무료배송 문구를 숨긴다.
        deliveryType:
          $ref: '#/components/schemas/DeliveryType'
    ProductCategory:
      type:
      - string
      - 'null'
      enum:
      - FASHION
      - BEAUTY
      - FOOD
      - LIVING
      - DIGITAL
      - KIDS
      - ETC
      - null
      description: 1단계 상품 분류. null은 미분류(기존 상품 포함)다. 요청에서 목록에 없는 값은 400 INVALID_REQUEST.
    DeliveryType:
      type:
      - string
      - 'null'
      description: 배송 유형. DAWN은 새벽도착, TODAY는 오늘출발이다. 모르면 null이며 화면은 배송 유형 문구를 숨긴다.
      enum:
      - DAWN
      - TODAY
      - null
    PublicProductDetailEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          $ref: '#/components/schemas/PublicProductDetail'
        error:
          type: 'null'
    PublicProductDetail:
      type: object
      required:
      - productId
      - version
      - name
      - description
      - mainImageUrl
      - price
      - salesStatus
      - available
      - purchasable
      - maxQuantity
      - category
      - originalPrice
      - freeShipping
      - deliveryType
      - skus
      properties:
        productId:
          type: integer
          format: int64
        version:
          type:
          - integer
          - 'null'
          format: int32
          minimum: 1
          description: 현재 상품 버전. 주문 요청의 productVersion으로 보낸다. 이전 Core 상품은 null이다.
        name:
          type: string
        description:
          type: string
        mainImageUrl:
          type: string
          format: uri-reference
        price:
          type: integer
          format: int64
          minimum: 0
          description: 대표 가격. 재고가 있는 SKU의 최저가이며 모두 품절이면 전체 SKU의 최저가다. 고른 옵션의 가격은 skus에
            있다.
        salesStatus:
          type: string
          enum:
          - ON_SALE
          - SOLD_OUT
        available:
          type: integer
          minimum: 0
        purchasable:
          type: boolean
          description: 공개 판매 상태와 상품 전체 판매 허용에 따른 Core 확인 진입 가능 표시. 재고 사본을 사용한 구매 확정이
            아니다.
        maxQuantity:
          type: integer
          minimum: 0
          description: 수량 입력 형식 상한 999999999. 상품 전체 판매 중지이면 0이며 실제 구매 가능량은 Core에서
            검증한다.
        category:
          $ref: '#/components/schemas/ProductCategory'
        originalPrice:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 0
          description: 할인 전 원래 가격(원). 모르면 null이며 화면은 세일 문구를 숨긴다. price보다 크지 않으면 화면이
            세일로 보지 않는다.
        freeShipping:
          type:
          - boolean
          - 'null'
          description: 무료배송 여부. 모르면 null이며 화면은 무료배송 문구를 숨긴다.
        deliveryType:
          $ref: '#/components/schemas/DeliveryType'
        skus:
          type: array
          description: 고른 옵션으로 SKU ID를 찾는 목록. 옵션이 없는 상품도 options가 빈 SKU 하나가 있다. 이전
            Core 상품은 빈 목록이다.
          items:
            type: object
            required:
            - skuId
            - options
            - price
            properties:
              skuId:
                type: integer
                format: int64
              options:
                type: array
                items:
                  $ref: '#/components/schemas/SkuOption'
              price:
                type: integer
                format: int64
                description: 표시용 가격. 주문 금액은 Core가 계산한다.
    SkuOption:
      type: object
      required:
      - type
      - value
      properties:
        type:
          type: string
          enum:
          - COLOR
          - SIZE
          - OTHER
        value:
          type: string
          minLength: 1
          maxLength: 255
          example: 흰색
    PurchaseCheckEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          $ref: '#/components/schemas/PurchaseCheck'
        error:
          type: 'null'
    PurchaseCheck:
      type: object
      required:
      - productId
      - quantity
      - orderable
      - reason
      - maxQuantity
      - unitPrice
      properties:
        productId:
          type: integer
          format: int64
        quantity:
          type: integer
        orderable:
          type: boolean
          description: 상품 전체 판매가 허용된 공개 상품이면 true. 사본 수량과 품절만으로 거절하지 않으며 실제 주문 승인은
            Core가 판단한다.
        reason:
          type:
          - string
          - 'null'
          enum:
          - SALE_SUSPENDED
          - SOLD_OUT
          - EXCEEDS_STOCK
          - null
          description: 상품 전체 중지는 SALE_SUSPENDED. SOLD_OUT/EXCEEDS_STOCK은 구 응답 호환 enum이며
            새 사전 확인에서는 사본 재고를 이유로 반환하지 않는다.
        maxQuantity:
          type: integer
          description: 수량 입력 형식 상한 999999999. 상품 전체 판매 중지이면 0이며 실제 구매 가능량은 Core에서
            검증한다.
        unitPrice:
          type: integer
          format: int64
    ProductCouponListEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          type: array
          items:
            $ref: '#/components/schemas/ProductCoupon'
        error:
          type: 'null'
    ProductCoupon:
      type: object
      required:
      - couponId
      - name
      - fixedDiscount
      - startsAt
      - endsAt
      - expiresAt
      - soldOut
      properties:
        couponId:
          type: string
          maxLength: 36
          description: Commerce 쿠폰 ID. UUID로 한정하지 않는 opaque 문자열
        name:
          type: string
          maxLength: 100
        fixedDiscount:
          type: integer
          format: int64
          minimum: 1
          description: 정액 할인 금액(원)
        startsAt:
          type: string
          format: date-time
          description: 발급 시작
          포함 경계: null
        endsAt:
          type: string
          format: date-time
          description: 발급 종료
          제외 경계: null
        expiresAt:
          type: string
          format: date-time
          description: 발급받은 쿠폰의 사용 만료
        soldOut:
          type: boolean
          description: 발급 수량 소진 여부
    CopyAssignmentEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          $ref: '#/components/schemas/CopyAssignment'
        error:
          type: 'null'
    CopyAssignment:
      type: object
      required:
      - experimentKey
      - group
      properties:
        experimentKey:
          type: string
        group:
          type: string
          enum:
          - A
          - B
          description: A는 지금 문구, B는 바꾼 문구다.
    BehaviorEventBatch:
      type: object
      required:
      - events
      properties:
        events:
          type: array
          maxItems: 50
          description: 형식이 틀린 항목은 요청 전체를 막지 않고 rejected로 센다. 본문 전체는 64KB 이하.
          items:
            $ref: '#/components/schemas/BehaviorEvent'
    BehaviorEvent:
      type: object
      required:
      - eventId
      - eventType
      - occurredAt
      - visitorId
      - sessionId
      - screen
      description: 공통 항목과 eventType별 항목. 정의되지 않은 항목은 저장하지 않는다. 화면 이름과 항목의 뜻은 docs/design-docs/flows/behavior-log.md를
        따른다.
      properties:
        eventId:
          type: string
          format: uuid
          description: 화면이 만든 UUID. 재전송해도 같은 값이며 중복 제거 기준이다.
        eventType:
          type: string
          enum:
          - PAGE_VIEW
          - PRODUCT_DETAIL_VIEW
          - PURCHASE_CLICK
          - BANNER_IMPRESSION
          - BANNER_CLICK
          - COPY_IMPRESSION
          - COPY_CLICK
        occurredAt:
          type: string
          format: date-time
          description: 사용자가 행동한 시각(ISO-8601 UTC).
        visitorId:
          type: string
          format: uuid
          description: 브라우저마다 하나인 방문자 ID.
        sessionId:
          type: string
          format: uuid
          description: 방문 한 번의 ID.
        screen:
          $ref: '#/components/schemas/BehaviorScreen'
        referrerScreen:
          description: PAGE_VIEW 선택 항목. 직전 화면 이름.
          anyOf:
          - $ref: '#/components/schemas/BehaviorScreen'
          - type: 'null'
        productId:
          type: integer
          format: int64
          minimum: 1
          description: PRODUCT_DETAIL_VIEW, PURCHASE_CLICK, COPY_IMPRESSION, COPY_CLICK
            필수.
        entry:
          type:
          - string
          - 'null'
          enum:
          - HOME
          - LIVE
          - CART
          - DIRECT
          - OTHER
          - null
          description: PRODUCT_DETAIL_VIEW 선택 항목. 어디서 들어왔나.
        action:
          type: string
          enum:
          - BUY_NOW
          - ADD_TO_CART
          description: PURCHASE_CLICK 필수.
        quantity:
          type: integer
          minimum: 1
          maximum: 99
          description: PURCHASE_CLICK 필수. 고른 수량.
        bannerId:
          type: string
          pattern: ^[a-z0-9][a-z0-9-]{0,63}$
          description: BANNER_IMPRESSION, BANNER_CLICK 필수. 홈 배너는 GET /v1/banners의
            bannerId, HOME_EXHIBITION은 기획전 ID를 문자열로 보낸다.
        slot:
          type: string
          enum:
          - HOME_HERO
          - HOME_BRAND_TOP
          - HOME_BRAND_BOTTOM
          - HOME_EXHIBITION
          description: BANNER_IMPRESSION, BANNER_CLICK 필수. 배너 자리. HOME_EXHIBITION은
            Today's Brand 기획전 카드다. 두 배너 기록의 screen은 HOME이어야 한다.
        position:
          type: integer
          minimum: 1
          maximum: 99
          description: BANNER_IMPRESSION, BANNER_CLICK 필수. 자리 안에서 화면에 보인 순서(1부터).
        experimentKey:
          type: string
          pattern: ^[a-z0-9][a-z0-9-]{0,63}$
          description: COPY_IMPRESSION, COPY_CLICK 필수. GET /v1/experiments/{experimentKey}/assignment의
            실험 키.
        group:
          type: string
          enum:
          - A
          - B
          description: COPY_IMPRESSION, COPY_CLICK 필수. 배정 API가 준 그룹. A는 지금 문구, B는
            바꾼 문구다.
        copyId:
          type: string
          pattern: ^[a-z0-9][a-z0-9-]{0,63}$
          description: COPY_IMPRESSION, COPY_CLICK 필수. 실험 대상 문구 요소(예를 들어 free-shipping).
            문구 기록의 screen은 상품 카드가 있는 어느 화면이든 된다.
    BehaviorScreen:
      type: string
      enum:
      - HOME
      - PRODUCT_DETAIL
      - CART
      - CHECKOUT
      - COUPONS
      - LIVE
      - OTHER
    BehaviorEventResultEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          $ref: '#/components/schemas/BehaviorEventResult'
        error:
          type: 'null'
    BehaviorEventResult:
      type: object
      required:
      - accepted
      - rejected
      properties:
        accepted:
          type: integer
          minimum: 0
          description: 저장했거나 이미 저장되어 있던 건수. 같은 요청 안의 중복도 포함한다.
        rejected:
          type: integer
          minimum: 0
          description: 검사를 통과하지 못해 버린 건수.
    BannerListEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          type: boolean
          const: true
        data:
          type: array
          items:
            $ref: '#/components/schemas/Banner'
        error:
          type: 'null'
    Banner:
      type: object
      required:
      - bannerId
      - slot
      - displayOrder
      - eyebrow
      - headline
      - description
      - tags
      - art
      - imageUrl
      - linkUrl
      - ctaLabel
      - tone
      properties:
        bannerId:
          type: string
          pattern: ^[a-z0-9][a-z0-9-]{0,63}$
          description: 배너 고정 ID. 바뀌지 않으므로 배너 노출, 클릭 행동 로그에 그대로 싣는다.
        slot:
          type: string
          enum:
          - HOME_HERO
          - HOME_BRAND_TOP
          - HOME_BRAND_BOTTOM
          description: 배너 자리. HOME_HERO는 메인 배너(방송 슬라이드 뒤), HOME_BRAND_TOP은 추천 상품 아래
            브랜드 띠 배너, HOME_BRAND_BOTTOM은 Today's Brand 아래 브랜드 띠 배너다. 행동 로그에 bannerId와
            함께 싣는다.
        displayOrder:
          type: integer
          minimum: 0
          description: 같은 자리 안의 순서. 작을수록 먼저 보인다.
        eyebrow:
          type:
          - string
          - 'null'
          maxLength: 50
          description: 제목 앞 작은 문구. 메인 배너는 머리말(예 오특), 브랜드 배너는 브랜드 앞 문구(예 단계별 피부 보습,)다.
        headline:
          type: array
          minItems: 1
          items:
            type: string
          description: 제목. 원소 하나가 화면의 한 줄이다. 브랜드 배너는 브랜드 이름이다.
        description:
          type:
          - string
          - 'null'
          maxLength: 200
        tags:
          type: array
          items:
            type: string
          description: 해시태그(# 없이). 없으면 빈 목록
        art:
          type: array
          items:
            type: string
          description: 그림 대신 쓰는 이모지. 없으면 빈 목록
        imageUrl:
          type:
          - string
          - 'null'
          maxLength: 500
          description: 배너 그림 주소. 지금 기본 배너는 모두 null이고 화면은 art를 쓴다.
        linkUrl:
          type: string
          maxLength: 500
          description: 누르면 가는 화면 경로. 브랜드 배너는 그 브랜드의 상품 검색(/?q=브랜드, URL 인코딩)이다.
        ctaLabel:
          type:
          - string
          - 'null'
          maxLength: 50
          description: 버튼 문구. 버튼이 없는 배너는 null
        tone:
          type: string
          maxLength: 32
          description: 화면이 정한 바탕색 이름. 지금 값은 메인 배너 berry, raspberry, plum, 브랜드 배너 sand,
            fog다. 화면이 모르는 값이면 기본색을 쓴다.
    SellerProductPageEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          const: true
        data:
          type: object
          required:
          - items
          - page
          - size
          - totalElements
          properties:
            items:
              type: array
              items:
                $ref: '#/components/schemas/SellerProduct'
            page:
              type: integer
              format: int32
              minimum: 0
            size:
              type: integer
              format: int32
              minimum: 1
              maximum: 100
            totalElements:
              type: integer
              format: int64
              minimum: 0
        error:
          type: 'null'
    SellerProduct:
      type: object
      required:
      - productId
      - version
      - name
      - description
      - category
      - mainImageUrl
      - status
      - skus
      properties:
        productId:
          type: integer
          format: int64
        version:
          type: integer
          format: int32
          minimum: 1
          description: 이름·설명·사진이 바뀔 때마다 1 오른다.
        name:
          type: string
        description:
          type: string
        category:
          anyOf:
          - $ref: '#/components/schemas/ProductCategory'
          - type: 'null'
        mainImageUrl:
          type: string
        status:
          type: string
          enum:
          - READY
          - ON_SALE
          - SOLD_OUT
          - PRIVATE
          description: READY면 Core에 SKU를 등록하는 중이라 아직 주문할 수 없다.
        skus:
          type: array
          items:
            type: object
            required:
            - skuId
            - options
            - price
            - available
            properties:
              skuId:
                type: integer
                format: int64
              options:
                type: array
                items:
                  $ref: '#/components/schemas/SkuOption'
              price:
                type: integer
                format: int64
                description: 등록하거나 마지막으로 바꾼 가격
              available:
                type: integer
                format: int32
                description: Core가 마지막으로 알려 준 재고. 주문과 재고 변경이 1분 남짓 늦게 보일 수 있다.
    RegisterProductRequest:
      type: object
      required:
      - name
      - description
      - skus
      description: 이름·설명·옵션 값은 앞뒤 공백을 뺀 값을 저장하고 길이도 그 값으로 검사한다.
      properties:
        name:
          type: string
          minLength: 1
          maxLength: 100
        description:
          type: string
          minLength: 1
          maxLength: 2000
        category:
          description: 생략하거나 null이면 미분류다.
          anyOf:
          - $ref: '#/components/schemas/ProductCategory'
          - type: 'null'
        skus:
          type: array
          minItems: 1
          maxItems: 100
          items:
            type: object
            required:
            - price
            - initialStock
            properties:
              options:
                type: array
                description: 옵션 종류마다 값 하나. SKU가 하나면 생략할 수 있다.
                items:
                  $ref: '#/components/schemas/SkuOption'
              price:
                type: integer
                format: int64
                minimum: 1
              initialStock:
                type: integer
                format: int32
                minimum: 0
    SellerProductEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          const: true
        data:
          $ref: '#/components/schemas/SellerProduct'
        error:
          type: 'null'
    UpdateProductRequest:
      type: object
      required:
      - version
      description: 보내지 않은 항목은 그대로 둔다.
      properties:
        version:
          type: integer
          format: int32
          description: 화면이 마지막으로 읽은 상품 버전. 현재 버전과 다르면 409다.
        name:
          type: string
          minLength: 1
          maxLength: 100
        description:
          type: string
          minLength: 1
          maxLength: 2000
        category:
          $ref: '#/components/schemas/ProductCategory'
    ProductDisplayRequest:
      type: object
      required:
      - items
      properties:
        items:
          type: array
          maxItems: 100
          description: 같은 SKU의 서로 다른 버전은 함께 보낼 수 있다. skuId와 version이 모두 같은 항목을 두 번
            보내면 400이다.
          items:
            type: object
            required:
            - skuId
            - productId
            - version
            properties:
              skuId:
                type: integer
                format: int64
                minimum: 1
              productId:
                type: integer
                format: int64
                minimum: 1
              version:
                type: integer
                format: int32
                minimum: 1
    ProductDisplayEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          const: true
        data:
          type: object
          required:
          - items
          properties:
            items:
              type: array
              items:
                type: object
                required:
                - skuId
                - version
                - name
                - imageUrl
                - orderable
                - options
                properties:
                  skuId:
                    type: integer
                    format: int64
                  version:
                    type: integer
                    format: int32
                    minimum: 1
                    description: name과 imageUrl이 속한 상품 버전
                  name:
                    type: string
                  imageUrl:
                    type: string
                  orderable:
                    type: boolean
                    description: 상품이 지금 새 주문을 받을 수 있는지. 요청한 버전이 아니라 상품의 현재 상태로 정한다.
                      공개·품절이면 true, 숨김·삭제했거나 Core에 SKU를 등록하는 중이면 false다. 재고는 Core가
                      판단한다.
                  options:
                    type: array
                    items:
                      $ref: '#/components/schemas/SkuOption'
        error:
          type: 'null'
    CurrentProductDisplayRequest:
      type: object
      required:
      - skuIds
      properties:
        skuIds:
          type: array
          minItems: 1
          maxItems: 100
          uniqueItems: true
          description: 같은 skuId를 두 번 보내면 400이다.
          items:
            type: integer
            format: int64
            minimum: 1
  parameters:
    ProductId:
      name: productId
      in: path
      required: true
      schema:
        type: integer
        format: int64
        minimum: 1
    SkuId:
      name: skuId
      in: path
      required: true
      schema:
        type: integer
        format: int64
        minimum: 1
  securitySchemes:
    BearerAuth:
      $ref: ./common.yaml#/components/securitySchemes/BearerAuth
    ServiceToken:
      type: apiKey
      in: header
      name: X-Service-Token
      description: 호출 서비스를 구분하는 토큰. 사용자 JWT와 분리한다.
```

### common.yaml

```yaml
components:
  schemas:
    ApiError:
      type: object
      required:
      - code
      - message
      - requestId
      properties:
        code:
          type: string
        message:
          type: string
        requestId:
          type:
          - string
          - 'null'
  securitySchemes:
    BearerAuth:
      type: http
      scheme: bearer
      bearerFormat: JWT
      description: Member RS256 JWT. sub와 sid는 canonical UUID, iss=shoppinglive-member,
        aud=shoppinglive-api, exp/iat/jti 필수; USER/SELLER. 로컬 서명 검증 후 Member 권위 저장소의
        세션 상태를 무캐시 확인한다. 확인 실패 503, 보안 폐기·탈퇴 401. 쿠키·임의 회원/역할 헤더는 인증 수단이 아니다.
```

입력 SHA-256: `9eea947b1d30cc867ab4c7e5cc0f50247411e0830b9f2b56da44c0b2da0229a3`
