# CommerceCore Service API / order

<!-- generated: OpenAPI -->

[계약 YAML](../../../../../contracts/api/commercecore-service.yaml) · OpenAPI 3.1.0 · 계약 2.0.0

계약에 선언된 API입니다. 실제 응답·인증·외부 서비스 실행 결과는 워크로그에서 확인합니다.

order 모듈에 속한 API를 분리해 표시합니다. 전체 계약의 공통 설명은 계약 YAML에서 확인합니다.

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
    description: 대상 서비스가 설정한 opaque token으로 호출 서비스 신원을 판정한다. 사용자 JWT와 분리한다.
servers:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders

주문서 생성

상품 화면과 장바구니 모두 이 API로 주문서(DRAFT)를 만든다. 재고와 쿠폰은 결제하기에서 선점한다.
Catalog에서 현재 주문할 수 있는 상품인지 확인한다. 같은 키와 같은 입력으로 다시 보내면 기존 주문을 반환한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| X-Idempotency-Key | header | 필수 | string | 회원별 요청 식별자. 공백만 넣을 수 없다. |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| cartOrder | boolean | 필수 | true이면 결제가 끝났을 때 주문한 SKU를 장바구니에서 지운다. | — |
| items | array | 필수 | 같은 SKU를 두 번 넣을 수 없다. | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.productVersion | integer | 필수 | 고객이 본 상품 버전 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.memberCouponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 | 이 품목에 적용할 회원 보유 쿠폰 | {&quot;format&quot;: &quot;uuid&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 409 | 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다. |
| 503 | 회원 로그인 상태 또는 상품 정보를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.orderNumber | string | 필수 |  | — |
| data.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.totalAmount | integer | 필수 | 할인 전 상품 금액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.paymentAmount | integer | 필수 | totalAmount에서 discountAmount를 뺀 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 결제 대기 기한. 결제하기 전에는 null이다. | {&quot;format&quot;: &quot;date-time&quot;} |
| data.paymentUnconfirmed | boolean | 필수 | 결제 결과를 확인하지 못하고 만료됐으면 true다. 실제로 결제됐다면 자동으로 환불된다. | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productVersion | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.memberCouponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| data.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PAID&quot;, &quot;CANCELLED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;&#93;} |
| data.items&#91;&#93;.refundedQuantity | integer | 필수 | 환불이 끝난 수량 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.refundableQuantity | integer | 필수 | 지금 신청할 수 있는 수량. 처리 중인 환불 수량은 빠지고 환불 기간이 지나면 0이다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.product | oneOf | 필수 | Catalog에서 불러오지 못하면 null이다. | — |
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
tags:
- Orders
operationId: createOrder
summary: 주문서 생성
description: '상품 화면과 장바구니 모두 이 API로 주문서(DRAFT)를 만든다. 재고와 쿠폰은 결제하기에서 선점한다.

  Catalog에서 현재 주문할 수 있는 상품인지 확인한다. 같은 키와 같은 입력으로 다시 보내면 기존 주문을 반환한다.'
x-required-roles:
- USER
- SELLER
parameters:
- $ref: '#/components/parameters/OrderRequestKey'
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/CreateOrderRequest'
      examples:
        request:
          value:
            cartOrder: false
            items:
            - skuId: 101
              productVersion: 3
              quantity: 2
              memberCouponId: 55555555-5555-4555-8555-555555555555
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                orderNumber: PG-22222222-2222-4222-8222-222222222222
                status: DRAFT
                totalAmount: 20000
                discountAmount: 2000
                paymentAmount: 18000
                createdAt: '2026-12-17T01:00:00Z'
                expiresAt: null
                paymentUnconfirmed: false
                items:
                - orderItemId: 71
                  skuId: 101
                  productId: 8
                  productVersion: 3
                  quantity: 2
                  unitPrice: 10000
                  discountAmount: 2000
                  memberCouponId: 55555555-5555-4555-8555-555555555555
                  status: PENDING
                  refundedQuantity: 0
                  refundableQuantity: 0
                  product:
                    name: 반팔 티셔츠
                    imageUrl: https://cdn.example.com/shirt.png
                    options:
                    - type: COLOR
                      value: 흰색
                    - type: SIZE
                      value: M
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '409':
    description: 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          PRODUCT_NOT_ORDERABLE:
            value:
              success: false
              data: null
              error:
                code: PRODUCT_NOT_ORDERABLE
                message: 지금 주문할 수 없는 상품이 있습니다.
                requestId: request-001
          COUPON_UNAVAILABLE:
            value:
              success: false
              data: null
              error:
                code: COUPON_UNAVAILABLE
                message: 사용할 수 없는 쿠폰입니다. 쿠폰을 다시 선택해 주세요.
                requestId: request-001
          CONFLICT:
            value:
              success: false
              data: null
              error:
                code: CONFLICT
                message: 장바구니가 변경되었습니다. 다시 확인해 주세요.
                requestId: request-001
  '503':
    description: 회원 로그인 상태 또는 상품 정보를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/orders

주문 내역

최근 주문부터 반환한다. 주문서(DRAFT), 결제를 시도하지 않고 만료된 주문, 이전 CANCELLED 주문은 뺀다.
결제 결과를 확인하지 못하고 만료된 주문은 paymentUnconfirmed=true로 포함한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| page | query | 선택 | integer |  |
| size | query | 선택 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.orderNumber | string | 필수 |  | — |
| data.items&#91;&#93;.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.items&#91;&#93;.totalAmount | integer | 필수 | 할인 전 상품 금액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.paymentAmount | integer | 필수 | totalAmount에서 discountAmount를 뺀 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.items&#91;&#93;.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 결제 대기 기한. 결제하기 전에는 null이다. | {&quot;format&quot;: &quot;date-time&quot;} |
| data.items&#91;&#93;.paymentUnconfirmed | boolean | 필수 | 결제 결과를 확인하지 못하고 만료됐으면 true다. 실제로 결제됐다면 자동으로 환불된다. | — |
| data.items&#91;&#93;.items | array | 필수 |  | — |
| data.page | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.size | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.totalElements | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.totalPages | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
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
tags:
- Orders
operationId: listOrders
summary: 주문 내역
description: '최근 주문부터 반환한다. 주문서(DRAFT), 결제를 시도하지 않고 만료된 주문, 이전 CANCELLED 주문은 뺀다.

  결제 결과를 확인하지 못하고 만료된 주문은 paymentUnconfirmed=true로 포함한다.'
x-required-roles:
- USER
- SELLER
parameters:
- name: page
  in: query
  schema:
    type: integer
    minimum: 0
    maximum: 1000000
    default: 0
- name: size
  in: query
  schema:
    type: integer
    minimum: 1
    maximum: 50
    default: 20
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderPageEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                items:
                - orderNumber: PG-22222222-2222-4222-8222-222222222222
                  status: PAID
                  totalAmount: 20000
                  discountAmount: 2000
                  paymentAmount: 18000
                  createdAt: '2026-12-17T01:00:00Z'
                  expiresAt: '2026-12-17T01:10:00Z'
                  paymentUnconfirmed: false
                  items:
                  - orderItemId: 71
                    skuId: 101
                    productId: 8
                    productVersion: 3
                    quantity: 2
                    unitPrice: 10000
                    discountAmount: 2000
                    memberCouponId: 55555555-5555-4555-8555-555555555555
                    status: PAID
                    refundedQuantity: 0
                    refundableQuantity: 2
                    product:
                      name: 반팔 티셔츠
                      imageUrl: https://cdn.example.com/shirt.png
                      options:
                      - type: COLOR
                        value: 흰색
                      - type: SIZE
                        value: M
                page: 0
                size: 20
                totalElements: 1
                totalPages: 1
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '503':
    description: 회원 로그인 상태를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/orders/{orderNumber}

주문 조회

주문서, 결제 결과, 주문 상세 화면에서 함께 쓴다. Catalog에서 상품 정보를 불러오지 못해도 주문은 반환하고 product만 null이다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.orderNumber | string | 필수 |  | — |
| data.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.totalAmount | integer | 필수 | 할인 전 상품 금액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.paymentAmount | integer | 필수 | totalAmount에서 discountAmount를 뺀 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 결제 대기 기한. 결제하기 전에는 null이다. | {&quot;format&quot;: &quot;date-time&quot;} |
| data.paymentUnconfirmed | boolean | 필수 | 결제 결과를 확인하지 못하고 만료됐으면 true다. 실제로 결제됐다면 자동으로 환불된다. | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productVersion | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.memberCouponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| data.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PAID&quot;, &quot;CANCELLED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;&#93;} |
| data.items&#91;&#93;.refundedQuantity | integer | 필수 | 환불이 끝난 수량 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.refundableQuantity | integer | 필수 | 지금 신청할 수 있는 수량. 처리 중인 환불 수량은 빠지고 환불 기간이 지나면 0이다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.product | oneOf | 필수 | Catalog에서 불러오지 못하면 null이다. | — |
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
tags:
- Orders
operationId: getOrder
summary: 주문 조회
description: 주문서, 결제 결과, 주문 상세 화면에서 함께 쓴다. Catalog에서 상품 정보를 불러오지 못해도 주문은 반환하고 product만
  null이다.
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                orderNumber: PG-22222222-2222-4222-8222-222222222222
                status: PAID
                totalAmount: 20000
                discountAmount: 2000
                paymentAmount: 18000
                createdAt: '2026-12-17T01:00:00Z'
                expiresAt: '2026-12-17T01:10:00Z'
                paymentUnconfirmed: false
                items:
                - orderItemId: 71
                  skuId: 101
                  productId: 8
                  productVersion: 3
                  quantity: 2
                  unitPrice: 10000
                  discountAmount: 2000
                  memberCouponId: 55555555-5555-4555-8555-555555555555
                  status: PAID
                  refundedQuantity: 0
                  refundableQuantity: 2
                  product:
                    name: 반팔 티셔츠
                    imageUrl: https://cdn.example.com/shirt.png
                    options:
                    - type: COLOR
                      value: 흰색
                    - type: SIZE
                      value: M
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    description: 회원 로그인 상태를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## PUT /v1/orders/{orderNumber}/items

주문 품목 변경

수량과 쿠폰을 포함해 품목 전체를 교체한다. 가격은 다시 계산한다.
결제 대기(PENDING) 주문을 바꾸면 재고와 쿠폰 선점을 풀고 DRAFT로 돌아가며 주문번호가 새로 발급된다. 이후에는 응답의 주문번호를 사용한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 필수 | 같은 SKU를 두 번 넣을 수 없다. | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.productVersion | integer | 필수 | 고객이 본 상품 버전 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.memberCouponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 | 이 품목에 적용할 회원 보유 쿠폰 | {&quot;format&quot;: &quot;uuid&quot;} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다. |
| 503 | 회원 로그인 상태 또는 상품 정보를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.orderNumber | string | 필수 |  | — |
| data.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.totalAmount | integer | 필수 | 할인 전 상품 금액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.paymentAmount | integer | 필수 | totalAmount에서 discountAmount를 뺀 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 결제 대기 기한. 결제하기 전에는 null이다. | {&quot;format&quot;: &quot;date-time&quot;} |
| data.paymentUnconfirmed | boolean | 필수 | 결제 결과를 확인하지 못하고 만료됐으면 true다. 실제로 결제됐다면 자동으로 환불된다. | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productVersion | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.memberCouponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| data.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PAID&quot;, &quot;CANCELLED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;&#93;} |
| data.items&#91;&#93;.refundedQuantity | integer | 필수 | 환불이 끝난 수량 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.refundableQuantity | integer | 필수 | 지금 신청할 수 있는 수량. 처리 중인 환불 수량은 빠지고 환불 기간이 지나면 0이다. | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.product | oneOf | 필수 | Catalog에서 불러오지 못하면 null이다. | — |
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
tags:
- Orders
operationId: changeOrderItems
summary: 주문 품목 변경
description: '수량과 쿠폰을 포함해 품목 전체를 교체한다. 가격은 다시 계산한다.

  결제 대기(PENDING) 주문을 바꾸면 재고와 쿠폰 선점을 풀고 DRAFT로 돌아가며 주문번호가 새로 발급된다. 이후에는 응답의 주문번호를 사용한다.'
x-required-roles:
- USER
- SELLER
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/ChangeOrderItemsRequest'
      examples:
        request:
          value:
            items:
            - skuId: 101
              productVersion: 3
              quantity: 2
              memberCouponId: 55555555-5555-4555-8555-555555555555
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                orderNumber: PG-22222222-2222-4222-8222-222222222222
                status: DRAFT
                totalAmount: 20000
                discountAmount: 2000
                paymentAmount: 18000
                createdAt: '2026-12-17T01:00:00Z'
                expiresAt: null
                paymentUnconfirmed: false
                items:
                - orderItemId: 71
                  skuId: 101
                  productId: 8
                  productVersion: 3
                  quantity: 2
                  unitPrice: 10000
                  discountAmount: 2000
                  memberCouponId: 55555555-5555-4555-8555-555555555555
                  status: PENDING
                  refundedQuantity: 0
                  refundableQuantity: 0
                  product:
                    name: 반팔 티셔츠
                    imageUrl: https://cdn.example.com/shirt.png
                    options:
                    - type: COLOR
                      value: 흰색
                    - type: SIZE
                      value: M
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    description: 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          PRODUCT_NOT_ORDERABLE:
            value:
              success: false
              data: null
              error:
                code: PRODUCT_NOT_ORDERABLE
                message: 지금 주문할 수 없는 상품이 있습니다.
                requestId: request-001
          COUPON_UNAVAILABLE:
            value:
              success: false
              data: null
              error:
                code: COUPON_UNAVAILABLE
                message: 사용할 수 없는 쿠폰입니다. 쿠폰을 다시 선택해 주세요.
                requestId: request-001
          ORDER_NOT_EDITABLE:
            value:
              success: false
              data: null
              error:
                code: ORDER_NOT_EDITABLE
                message: 지금은 바꿀 수 없는 주문입니다. 주문 상태를 확인해 주세요.
                requestId: request-001
  '503':
    description: 회원 로그인 상태 또는 상품 정보를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders/{orderNumber}/checkout

결제하기

재고와 쿠폰을 10분 동안 선점하고 결제창 정보를 반환한다. amount는 고객이 화면에서 확인한 결제 금액이며 현재 금액과 다르면 AMOUNT_CHANGED다.
결제 대기 중 다시 호출하면 기한은 그대로 두고 결제창 정보만 다시 받는다. status가 PENDING이 아니면 paymentWindow는 null이므로 결제창을 열지 않고 주문 상태를 보여준다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다. |
| 503 | 회원 로그인 상태를 확인할 수 없거나 Payment에 연결할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.paymentWindow | oneOf | 필수 | status가 PENDING일 때만 있다. | — |
| data.paymentWindow&#91;oneOf 1&#93;.pgOrderId | string | 필수 |  | — |
| data.paymentWindow&#91;oneOf 1&#93;.pgProvider | string | 필수 |  | — |
| data.paymentWindow&#91;oneOf 1&#93;.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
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
tags:
- Orders
operationId: checkoutOrder
summary: 결제하기
description: '재고와 쿠폰을 10분 동안 선점하고 결제창 정보를 반환한다. amount는 고객이 화면에서 확인한 결제 금액이며 현재 금액과
  다르면 AMOUNT_CHANGED다.

  결제 대기 중 다시 호출하면 기한은 그대로 두고 결제창 정보만 다시 받는다. status가 PENDING이 아니면 paymentWindow는 null이므로
  결제창을 열지 않고 주문 상태를 보여준다.'
x-required-roles:
- USER
- SELLER
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/CheckoutRequest'
      examples:
        request:
          value:
            amount: 18000
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderCheckoutEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                status: PENDING
                paymentWindow:
                  pgOrderId: pg-order-1
                  pgProvider: TOSS
                  amount: 18000
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    description: 고객이 다시 확인해야 하는 주문 상태. 오류 코드로 구분한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          AMOUNT_CHANGED:
            value:
              success: false
              data: null
              error:
                code: AMOUNT_CHANGED
                message: 결제 금액이 변경되었습니다. 바뀐 금액을 확인해 주세요.
                requestId: request-001
          OUT_OF_STOCK:
            value:
              success: false
              data: null
              error:
                code: OUT_OF_STOCK
                message: 재고가 부족합니다. 수량을 확인해 주세요.
                requestId: request-001
          PRODUCT_NOT_ORDERABLE:
            value:
              success: false
              data: null
              error:
                code: PRODUCT_NOT_ORDERABLE
                message: 지금 주문할 수 없는 상품이 있습니다.
                requestId: request-001
          COUPON_UNAVAILABLE:
            value:
              success: false
              data: null
              error:
                code: COUPON_UNAVAILABLE
                message: 사용할 수 없는 쿠폰입니다. 쿠폰을 다시 선택해 주세요.
                requestId: request-001
  '503':
    description: 회원 로그인 상태를 확인할 수 없거나 Payment에 연결할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders/{orderNumber}/approval

결제 승인

결제창에서 받은 값으로 승인을 요청한다. PAID는 결제 완료, PENDING은 거절되어 다시 결제할 수 있는 상태, PROCESSING은 결과 확인 중, EXPIRED는 만료다.
PROCESSING이면 GET /v1/orders/{orderNumber}로 최대 5분 동안 결과를 확인한다. 승인 결과를 모르는 것은 오류가 아니므로 200이다.
결제 대기(PENDING)가 아닌 주문이면 승인을 요청하지 않고 현재 상태만 반환한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| paymentKey | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 200} |
| pgOrderId | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 64} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.status | string | 필수 | CANCELLED는 이전 주문에만 있다. | {&quot;enum&quot;: &#91;&quot;DRAFT&quot;, &quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;&#93;} |
| data.declineMessage | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 이번 승인이 거절됐고 사유를 받았을 때만 있다. | — |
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
tags:
- Orders
operationId: approveOrder
summary: 결제 승인
description: '결제창에서 받은 값으로 승인을 요청한다. PAID는 결제 완료, PENDING은 거절되어 다시 결제할 수 있는 상태, PROCESSING은
  결과 확인 중, EXPIRED는 만료다.

  PROCESSING이면 GET /v1/orders/{orderNumber}로 최대 5분 동안 결과를 확인한다. 승인 결과를 모르는 것은 오류가
  아니므로 200이다.

  결제 대기(PENDING)가 아닌 주문이면 승인을 요청하지 않고 현재 상태만 반환한다.'
x-required-roles:
- USER
- SELLER
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/ApproveOrderRequest'
      examples:
        request:
          value:
            paymentKey: test-payment-key
            pgOrderId: pg-order-1
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderApprovalEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                status: PAID
                declineMessage: null
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    description: 회원 로그인 상태를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders/{orderNumber}/refunds

환불 신청

결제 후 168시간 안에 품목과 수량을 골라 신청한다. 접수만 하고 PENDING을 반환하며 결과는 환불 내역 조회로 확인한다.
같은 키와 같은 입력으로 다시 보내면 기존 신청을 반환한다. 실패한 환불을 다시 신청하려면 새 키를 사용한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |
| X-Idempotency-Key | header | 필수 | string | 회원별 요청 식별자. 공백만 넣을 수 없다. |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 필수 | 같은 품목을 두 번 넣을 수 없다. | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 환불 기간, 남은 수량, 결제 상태가 맞지 않거나 같은 키로 다른 내용을 신청함 |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.requestId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| data.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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
tags:
- Orders
operationId: requestRefund
summary: 환불 신청
description: '결제 후 168시간 안에 품목과 수량을 골라 신청한다. 접수만 하고 PENDING을 반환하며 결과는 환불 내역 조회로 확인한다.

  같은 키와 같은 입력으로 다시 보내면 기존 신청을 반환한다. 실패한 환불을 다시 신청하려면 새 키를 사용한다.'
x-required-roles:
- USER
- SELLER
parameters:
- $ref: '#/components/parameters/OrderRequestKey'
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/CreateRefundRequest'
      examples:
        request:
          value:
            items:
            - orderItemId: 71
              quantity: 1
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RefundReceiptEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                requestId: 51
                status: PENDING
                amount: 9000
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    description: 환불 기간, 남은 수량, 결제 상태가 맞지 않거나 같은 키로 다른 내용을 신청함
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          REFUND_NOT_ALLOWED:
            value:
              success: false
              data: null
              error:
                code: REFUND_NOT_ALLOWED
                message: 환불할 수 없습니다. 환불 기간과 수량을 확인해 주세요.
                requestId: request-001
  '503':
    description: 회원 로그인 상태를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/orders/{orderNumber}/refunds

환불 내역

최근 신청부터 반환한다. 신청이 없으면 빈 배열이다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.requestId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| data&#91;&#93;.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.requestedAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 처리 중이면 null이다. | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.items | array | 필수 |  | — |
| data&#91;&#93;.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.items&#91;&#93;.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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
tags:
- Orders
operationId: listRefunds
summary: 환불 내역
description: 최근 신청부터 반환한다. 신청이 없으면 빈 배열이다.
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RefundListEnvelope'
        examples:
          success:
            value:
              success: true
              data:
              - requestId: 51
                status: SUCCEEDED
                amount: 9000
                requestedAt: '2026-12-18T01:00:00Z'
                completedAt: '2026-12-18T01:00:03Z'
                items:
                - orderItemId: 71
                  quantity: 1
                  amount: 9000
              error: null
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    description: 회원 로그인 상태를 확인할 수 없음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          unavailable:
            value:
              success: false
              data: null
              error:
                code: SERVICE_UNAVAILABLE
                message: 잠시 후 다시 시도해 주세요.
                requestId: request-001
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/seller/refunds

본인 대상 주문의 환불 상태 목록

혼합 판매자 요청에서 본인 대상 주문·실부담액만 반환한다. 결제 묶음 총액·다른 판매자 주문과 대상은 반환하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Sales

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| page | query | 선택 | integer |  |
| size | query | 선택 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 판매자 본인 대상 환불만 조회 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.id | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.refundAmount | integer | 필수 | 해당 판매자 대상 주문만의 실부담액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.cumulativeRefundAmount | integer | 필수 | 해당 판매자 주문에서 SUCCESS 확정된 환불의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PROCESSING&quot;, &quot;UNKNOWN&quot;, &quot;SUCCESS&quot;, &quot;FAILED&quot;&#93;} |
| data&#91;&#93;.requestedAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.resolvedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data&#91;&#93;.targets | array | 필수 |  | — |
| data&#91;&#93;.targets&#91;&#93;.cartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 | 레거시 주문에 원본 cart item ID가 없으면 null | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.targets&#91;&#93;.orderId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.targets&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.targets&#91;&#93;.productName | string | 필수 |  | — |
| data&#91;&#93;.targets&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| data&#91;&#93;.targets&#91;&#93;.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.recovery | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 필수 | legacy PROCESSING/UNKNOWN의 복구 상태. 신규 Kafka 요청과 SUCCESS/FAILED는 null. 최초 실행을 제외한 추가 재시도 횟수와 소진 여부를 표시한다. 소진 뒤에도 기존 결과를 조회하며 자동 실패 종료하지 않는다. nextActionAt은 다음 처리 대상 시각이며 완료 시각을 보장하지 않는다. | — |
| data&#91;&#93;.recovery.retryCount | integer | 필수 |  | {&quot;minimum&quot;: 0, &quot;maximum&quot;: 3} |
| data&#91;&#93;.recovery.retryExhausted | boolean | 필수 |  | — |
| data&#91;&#93;.recovery.nextActionAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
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
tags:
- Seller Sales
operationId: listMySellerRefunds
summary: 본인 대상 주문의 환불 상태 목록
description: 혼합 판매자 요청에서 본인 대상 주문·실부담액만 반환한다. 결제 묶음 총액·다른 판매자 주문과 대상은 반환하지 않는다.
x-required-roles:
- SELLER
parameters:
- name: page
  in: query
  schema:
    type: integer
    minimum: 0
    default: 0
- name: size
  in: query
  schema:
    type: integer
    minimum: 1
    maximum: 100
    default: 20
responses:
  '200':
    description: 판매자 본인 대상 환불만 조회
    content:
      application/json:
        schema:
          type: object
          required:
          - success
          - data
          - error
          properties:
            success:
              const: true
            data:
              type: array
              items:
                $ref: '#/components/schemas/SellerRefundView'
            error:
              type: 'null'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '503':
    $ref: '#/components/responses/AuthUnavailable'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/seller/refunds/{id}

본인 대상 주문의 환불 상세

요청의 판매자별 대상 금액과 주문만 반환하며 타 판매자 정보와 결제 묶음 총액은 숨긴다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Seller Sales

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| id | path | 필수 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 판매자 본인 환불 대상만 조회 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.id | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.refundAmount | integer | 필수 | 해당 판매자 대상 주문만의 실부담액 합계 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.cumulativeRefundAmount | integer | 필수 | 해당 판매자 주문에서 SUCCESS 확정된 환불의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PROCESSING&quot;, &quot;UNKNOWN&quot;, &quot;SUCCESS&quot;, &quot;FAILED&quot;&#93;} |
| data.requestedAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.resolvedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| data.targets | array | 필수 |  | — |
| data.targets&#91;&#93;.cartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 | 레거시 주문에 원본 cart item ID가 없으면 null | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.targets&#91;&#93;.orderId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.targets&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.targets&#91;&#93;.productName | string | 필수 |  | — |
| data.targets&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| data.targets&#91;&#93;.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.recovery | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 필수 | legacy PROCESSING/UNKNOWN의 복구 상태. 신규 Kafka 요청과 SUCCESS/FAILED는 null. 최초 실행을 제외한 추가 재시도 횟수와 소진 여부를 표시한다. 소진 뒤에도 기존 결과를 조회하며 자동 실패 종료하지 않는다. nextActionAt은 다음 처리 대상 시각이며 완료 시각을 보장하지 않는다. | — |
| data.recovery.retryCount | integer | 필수 |  | {&quot;minimum&quot;: 0, &quot;maximum&quot;: 3} |
| data.recovery.retryExhausted | boolean | 필수 |  | — |
| data.recovery.nextActionAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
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
tags:
- Seller Sales
operationId: getMySellerRefund
summary: 본인 대상 주문의 환불 상세
description: 요청의 판매자별 대상 금액과 주문만 반환하며 타 판매자 정보와 결제 묶음 총액은 숨긴다.
x-required-roles:
- SELLER
responses:
  '200':
    description: 판매자 본인 환불 대상만 조회
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/SellerRefundViewEnvelope'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '503':
    $ref: '#/components/responses/AuthUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/RefundId'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## 전체 스키마 원본

공통·순환 참조는 계약의 components 정의를 따릅니다.

### commercecore-service.yaml

```yaml
components:
  parameters:
    OrderRequestKey:
      name: X-Idempotency-Key
      in: header
      required: true
      schema:
        type: string
        minLength: 1
        maxLength: 128
      description: 회원별 요청 식별자. 공백만 넣을 수 없다.
    OrderNumber:
      name: orderNumber
      in: path
      required: true
      schema:
        type: string
    RefundId:
      name: id
      in: path
      required: true
      schema:
        type: integer
        format: int64
        minimum: 1
  schemas:
    CreateOrderRequest:
      type: object
      required:
      - cartOrder
      - items
      properties:
        cartOrder:
          type: boolean
          description: true이면 결제가 끝났을 때 주문한 SKU를 장바구니에서 지운다.
        items:
          type: array
          minItems: 1
          maxItems: 100
          description: 같은 SKU를 두 번 넣을 수 없다.
          items:
            $ref: '#/components/schemas/OrderItemRequest'
    OrderItemRequest:
      type: object
      required:
      - skuId
      - productVersion
      - quantity
      properties:
        skuId:
          type: integer
          format: int64
          minimum: 1
        productVersion:
          type: integer
          format: int32
          minimum: 1
          description: 고객이 본 상품 버전
        quantity:
          type: integer
          format: int32
          minimum: 1
        memberCouponId:
          type:
          - string
          - 'null'
          format: uuid
          description: 이 품목에 적용할 회원 보유 쿠폰
    OrderEnvelope:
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
          $ref: '#/components/schemas/Order'
        error:
          type: 'null'
    Order:
      type: object
      required:
      - orderNumber
      - status
      - totalAmount
      - discountAmount
      - paymentAmount
      - createdAt
      - expiresAt
      - paymentUnconfirmed
      - items
      properties:
        orderNumber:
          type: string
        status:
          $ref: '#/components/schemas/OrderStatus'
        totalAmount:
          type: integer
          format: int64
          minimum: 0
          description: 할인 전 상품 금액 합계
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        paymentAmount:
          type: integer
          format: int64
          minimum: 0
          description: totalAmount에서 discountAmount를 뺀 금액
        createdAt:
          type: string
          format: date-time
        expiresAt:
          type:
          - string
          - 'null'
          format: date-time
          description: 결제 대기 기한. 결제하기 전에는 null이다.
        paymentUnconfirmed:
          type: boolean
          description: 결제 결과를 확인하지 못하고 만료됐으면 true다. 실제로 결제됐다면 자동으로 환불된다.
        items:
          type: array
          items:
            $ref: '#/components/schemas/OrderItem'
    OrderStatus:
      type: string
      enum:
      - DRAFT
      - PENDING
      - PROCESSING
      - PAID
      - EXPIRED
      - CANCELLED
      description: CANCELLED는 이전 주문에만 있다.
    OrderItem:
      type: object
      required:
      - orderItemId
      - skuId
      - productId
      - productVersion
      - quantity
      - unitPrice
      - discountAmount
      - memberCouponId
      - status
      - refundedQuantity
      - refundableQuantity
      - product
      properties:
        orderItemId:
          type: integer
          format: int64
          minimum: 1
        skuId:
          type: integer
          format: int64
          minimum: 1
        productId:
          type: integer
          format: int64
          minimum: 1
        productVersion:
          type: integer
          format: int32
          minimum: 1
        quantity:
          type: integer
          format: int32
          minimum: 1
        unitPrice:
          type: integer
          format: int64
          minimum: 0
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        memberCouponId:
          type:
          - string
          - 'null'
        status:
          type: string
          enum:
          - PENDING
          - PAID
          - CANCELLED
          - PARTIALLY_REFUNDED
          - REFUNDED
        refundedQuantity:
          type: integer
          format: int32
          minimum: 0
          description: 환불이 끝난 수량
        refundableQuantity:
          type: integer
          format: int32
          minimum: 0
          description: 지금 신청할 수 있는 수량. 처리 중인 환불 수량은 빠지고 환불 기간이 지나면 0이다.
        product:
          description: Catalog에서 불러오지 못하면 null이다.
          oneOf:
          - $ref: '#/components/schemas/OrderProduct'
          - type: 'null'
    OrderProduct:
      type: object
      description: 이름과 사진은 주문한 상품 버전의 값이고 옵션은 현재 값이다.
      required:
      - name
      - imageUrl
      - options
      properties:
        name:
          type: string
        imageUrl:
          type:
          - string
          - 'null'
        options:
          type: array
          items:
            type: object
            required:
            - type
            - value
            properties:
              type:
                type: string
              value:
                type: string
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
    OrderPageEnvelope:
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
          $ref: '#/components/schemas/OrderPage'
        error:
          type: 'null'
    OrderPage:
      type: object
      required:
      - items
      - page
      - size
      - totalElements
      - totalPages
      properties:
        items:
          type: array
          items:
            $ref: '#/components/schemas/Order'
        page:
          type: integer
          format: int32
          minimum: 0
        size:
          type: integer
          format: int32
          minimum: 1
        totalElements:
          type: integer
          format: int64
          minimum: 0
        totalPages:
          type: integer
          format: int32
          minimum: 0
    ChangeOrderItemsRequest:
      type: object
      required:
      - items
      properties:
        items:
          type: array
          minItems: 1
          maxItems: 100
          description: 같은 SKU를 두 번 넣을 수 없다.
          items:
            $ref: '#/components/schemas/OrderItemRequest'
    CheckoutRequest:
      type: object
      required:
      - amount
      properties:
        amount:
          type: integer
          format: int64
          minimum: 1
    OrderCheckoutEnvelope:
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
          $ref: '#/components/schemas/OrderCheckout'
        error:
          type: 'null'
    OrderCheckout:
      type: object
      required:
      - status
      - paymentWindow
      properties:
        status:
          $ref: '#/components/schemas/OrderStatus'
        paymentWindow:
          description: status가 PENDING일 때만 있다.
          oneOf:
          - $ref: '#/components/schemas/PaymentWindow'
          - type: 'null'
    PaymentWindow:
      type: object
      required:
      - pgOrderId
      - pgProvider
      - amount
      properties:
        pgOrderId:
          type: string
        pgProvider:
          type: string
        amount:
          type: integer
          format: int64
          minimum: 1
    ApproveOrderRequest:
      type: object
      required:
      - paymentKey
      - pgOrderId
      properties:
        paymentKey:
          type: string
          minLength: 1
          maxLength: 200
        pgOrderId:
          type: string
          minLength: 1
          maxLength: 64
    OrderApprovalEnvelope:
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
          $ref: '#/components/schemas/OrderApproval'
        error:
          type: 'null'
    OrderApproval:
      type: object
      required:
      - status
      - declineMessage
      properties:
        status:
          $ref: '#/components/schemas/OrderStatus'
        declineMessage:
          type:
          - string
          - 'null'
          description: 이번 승인이 거절됐고 사유를 받았을 때만 있다.
    CreateRefundRequest:
      type: object
      required:
      - items
      properties:
        items:
          type: array
          minItems: 1
          maxItems: 100
          description: 같은 품목을 두 번 넣을 수 없다.
          items:
            type: object
            required:
            - orderItemId
            - quantity
            properties:
              orderItemId:
                type: integer
                format: int64
                minimum: 1
              quantity:
                type: integer
                format: int32
                minimum: 1
    RefundReceiptEnvelope:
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
          $ref: '#/components/schemas/RefundReceipt'
        error:
          type: 'null'
    RefundReceipt:
      type: object
      required:
      - requestId
      - status
      - amount
      properties:
        requestId:
          type: integer
          format: int64
          minimum: 1
        status:
          $ref: '#/components/schemas/OrderRefundRequestStatus'
        amount:
          type: integer
          format: int64
          minimum: 0
    OrderRefundRequestStatus:
      type: string
      enum:
      - PENDING
      - SUCCEEDED
      - FAILED
    RefundListEnvelope:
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
            $ref: '#/components/schemas/OrderRefund'
        error:
          type: 'null'
    OrderRefund:
      type: object
      required:
      - requestId
      - status
      - amount
      - requestedAt
      - completedAt
      - items
      properties:
        requestId:
          type: integer
          format: int64
          minimum: 1
        status:
          $ref: '#/components/schemas/OrderRefundRequestStatus'
        amount:
          type: integer
          format: int64
          minimum: 0
        requestedAt:
          type: string
          format: date-time
        completedAt:
          type:
          - string
          - 'null'
          format: date-time
          description: 처리 중이면 null이다.
        items:
          type: array
          items:
            type: object
            required:
            - orderItemId
            - quantity
            - amount
            properties:
              orderItemId:
                type: integer
                format: int64
                minimum: 1
              quantity:
                type: integer
                format: int32
                minimum: 1
              amount:
                type: integer
                format: int64
                minimum: 0
    SellerRefundView:
      type: object
      required:
      - id
      - refundAmount
      - cumulativeRefundAmount
      - status
      - requestedAt
      - resolvedAt
      - targets
      - recovery
      properties:
        id:
          type: integer
          format: int64
          minimum: 1
        refundAmount:
          type: integer
          format: int64
          minimum: 0
          description: 해당 판매자 대상 주문만의 실부담액 합계
        cumulativeRefundAmount:
          type: integer
          format: int64
          minimum: 0
          description: 해당 판매자 주문에서 SUCCESS 확정된 환불의 누적 금액
        status:
          $ref: '#/components/schemas/RefundStatus'
        requestedAt:
          type: string
          format: date-time
        resolvedAt:
          type:
          - string
          - 'null'
          format: date-time
        targets:
          type: array
          items:
            $ref: '#/components/schemas/RefundTarget'
        recovery:
          $ref: '#/components/schemas/RefundRecovery'
    RefundStatus:
      type: string
      enum:
      - PROCESSING
      - UNKNOWN
      - SUCCESS
      - FAILED
    RefundTarget:
      type: object
      required:
      - cartItemId
      - orderId
      - productId
      - productName
      - quantity
      - refundAmount
      properties:
        cartItemId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
          description: 레거시 주문에 원본 cart item ID가 없으면 null
        orderId:
          type: integer
          format: int64
          minimum: 1
        productId:
          type: integer
          format: int64
          minimum: 1
        productName:
          type: string
        quantity:
          type: integer
          minimum: 1
        refundAmount:
          type: integer
          format: int64
          minimum: 0
    RefundRecovery:
      type:
      - object
      - 'null'
      description: legacy PROCESSING/UNKNOWN의 복구 상태. 신규 Kafka 요청과 SUCCESS/FAILED는
        null. 최초 실행을 제외한 추가 재시도 횟수와 소진 여부를 표시한다. 소진 뒤에도 기존 결과를 조회하며 자동 실패 종료하지 않는다.
        nextActionAt은 다음 처리 대상 시각이며 완료 시각을 보장하지 않는다.
      required:
      - retryCount
      - retryExhausted
      - nextActionAt
      properties:
        retryCount:
          type: integer
          minimum: 0
          maximum: 3
        retryExhausted:
          type: boolean
        nextActionAt:
          type: string
          format: date-time
    SellerRefundViewEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          const: true
        data:
          $ref: '#/components/schemas/SellerRefundView'
        error:
          type: 'null'
  responses:
    BadRequest:
      description: 요청 값·형식 또는 금액 범위 오류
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
    Unauthorized:
      description: 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다.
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
    Forbidden:
      description: 검증된 주체의 권한 부족 또는 비활성 개발 API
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
                  message: 권한이 없습니다.
                  requestId: request-001
    NotFound:
      description: 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용.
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
    AuthUnavailable:
      description: JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            authUnavailable:
              value:
                success: false
                data: null
                error:
                  code: SERVICE_UNAVAILABLE
                  message: 인증 상태를 확인할 수 없습니다.
                  requestId: request-001
  securitySchemes:
    BearerAuth:
      $ref: ./common.yaml#/components/securitySchemes/BearerAuth
    ServiceToken:
      type: apiKey
      in: header
      name: X-Service-Token
      description: 대상 서비스가 설정한 opaque token으로 호출 서비스 신원을 판정한다. 사용자 JWT와 분리한다.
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

입력 SHA-256: `c67866cd77cc9411c1897c295d725cf6e2d7698edc46e6938b3202ea683e0c55`
