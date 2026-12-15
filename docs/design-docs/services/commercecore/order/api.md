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

## GET /v1/orders/checkout

주문 가능 여부와 최신 금액 확인

구 productId 호환 API이며 SKU가 하나인 상품만 지원한다. Sales 이력 없는 SKU도 허용하고 SKU 없음404·복수SKU409이며 응답 skuId는 LegacyOrderSkuService가 단일 SKU를 실제 조회한 식별자다. 기존 salesId 호환 필드는 유지하며 상품/판매정보 ID와의 동일성을 추정하지 않는다. 이 skuId와 할인후 payableAmount를 새 order-sheets 입력에 사용한다. 재고·쿠폰 예약 없음. couponId가 있으면 회원 보유·사용 가능 기간 및 상품 대상 여부를 서버에서 검증한다. 쿠폰 적용 대상 상품을 주문할 수 없는 경우도 409. 주문 생성 때 가격·판매·재고를 다시 검사한다. 곱셈 overflow는 400.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| productId | query | 필수 | integer |  |
| quantity | query | 필수 | string |  |
| couponId | query | 선택 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | Shopping HTTP 오류·타임아웃·응답 계약 위반은 SHOPPING_UNAVAILABLE. Member 세션 인증 상태 확인 장애는 SERVICE_UNAVAILABLE. 확인된 상품 미존재 404와 구분한다. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| salesId | integer | 필수 | 기존 호환 이름. 신규 호출자는 명시적 skuId 사용 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| skuId | integer | 필수 | 단일 SKU 실제 조회 결과. productId/과거 Sales ID에서 추정하지 않음 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| productName | string | 필수 |  | — |
| unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| available | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| salesStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;READY&quot;, &quot;ON_SALE&quot;, &quot;SOLD_OUT&quot;, &quot;PRIVATE&quot;&#93;} |
| orderable | boolean | 필수 |  | — |
| reason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;&quot;NOT_ON_SALE&quot;, &quot;SOLD_OUT&quot;, &quot;EXCEEDS_STOCK&quot;, null&#93;} |
| couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 |  | {&quot;maxLength&quot;: 64} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |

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
summary: 주문 가능 여부와 최신 금액 확인
operationId: previewOrder
description: 구 productId 호환 API이며 SKU가 하나인 상품만 지원한다. Sales 이력 없는 SKU도 허용하고 SKU 없음404·복수SKU409이며
  응답 skuId는 LegacyOrderSkuService가 단일 SKU를 실제 조회한 식별자다. 기존 salesId 호환 필드는 유지하며 상품/판매정보
  ID와의 동일성을 추정하지 않는다. 이 skuId와 할인후 payableAmount를 새 order-sheets 입력에 사용한다. 재고·쿠폰 예약
  없음. couponId가 있으면 회원 보유·사용 가능 기간 및 상품 대상 여부를 서버에서 검증한다. 쿠폰 적용 대상 상품을 주문할 수 없는 경우도
  409. 주문 생성 때 가격·판매·재고를 다시 검사한다. 곱셈 overflow는 400.
parameters:
- name: productId
  in: query
  required: true
  schema:
    type: integer
    format: int64
    minimum: 1
- name: quantity
  in: query
  required: true
  schema:
    type: string
    pattern: ^[1-9][0-9]{0,8}$
- name: couponId
  in: query
  required: false
  schema:
    type: string
    maxLength: 64
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderCheckout'
        examples:
          normal:
            value:
              productId: 1
              salesId: 501
              skuId: 501
              productName: 가을 니트
              unitPrice: 15000
              quantity: 2
              totalAmount: 30000
              available: 10
              salesStatus: ON_SALE
              orderable: true
              reason: null
              couponId: null
              discountAmount: 0
              payableAmount: 30000
          couponApplied:
            value:
              productId: 1
              salesId: 501
              skuId: 501
              productName: 가을 니트
              unitPrice: 15000
              quantity: 2
              totalAmount: 30000
              available: 10
              salesStatus: ON_SALE
              orderable: true
              reason: null
              couponId: 33333333-3333-4333-8333-333333333334
              discountAmount: 5000
              payableAmount: 25000
          soldOut:
            value:
              productId: 1
              salesId: 501
              skuId: 501
              productName: 가을 니트
              unitPrice: 15000
              quantity: 2
              totalAmount: 30000
              available: 0
              salesStatus: SOLD_OUT
              orderable: false
              reason: SOLD_OUT
              couponId: null
              discountAmount: 0
              payableAmount: 30000
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    $ref: '#/components/responses/ShoppingUnavailable'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders

회원 단건 주문 생성

구 productId 호환 API이며 SKU가 하나인 상품만 지원한다. Sales 이력 없는 SKU도 허용하고 SKU 없음404·복수SKU409이며 신규 SKU 주문서 공개 경로는 후속이다. couponId는 선택이며 지정 시 보유 쿠폰과 대상 상품을 검증해 할인액·실부담액을 저장하고 결제 묶음에서 예약한다. expectedTotalAmount는 할인 전 주문 총액이다. 서로 다른 회원은 같은 키를 독립 사용한다. 같은 회원의 키 재사용은 상품·수량·구매자 정보·expectedTotalAmount·couponId를 비교한다. 단건도 주문 하나를 가진 결제 묶음으로 생성하고 groupNumber를 반환한다. 회원당 활성 묶음은 하나이며 PENDING_PAYMENT/PAYMENT_CONFIRMING 중 다른 새 주문은 409, 동일 입력 재전송은 허용한다. 새 주문 저장·재고 예약·쿠폰 예약은 원자적이며 새 주문 생성 기한은 기본600초다. 승인 실행 접수는 별도600초 기한과 영속 HTTP 전달 요청을 함께 저장한다. 저장된 기한은 변경하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| X-Idempotency-Key | header | 선택 | string | 회원별 멱등키. 공백만 허용하지 않으며 동일 키의 입력 변경은 409. |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| buyerName | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 64} |
| buyerPhone | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;0-9-&#93;{9,32}$&quot;, &quot;writeOnly&quot;: true} |
| expectedTotalAmount | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 선택 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 |  | {&quot;maxLength&quot;: 64} |

```json
{
  "productId": 1,
  "quantity": 2,
  "buyerName": "구매자",
  "buyerPhone": "010-1234-5678",
  "expectedTotalAmount": 30000,
  "couponId": "coupon-uuid"
}
```

### 응답

| 상태 코드 | 설명 |
|---|---|
| 201 | 성공 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | Shopping HTTP 오류·타임아웃·응답 계약 위반은 SHOPPING_UNAVAILABLE. Member 세션 인증 상태 확인 장애는 SERVICE_UNAVAILABLE. 확인된 상품 미존재 404와 구분한다. |
| 200 | 동일 회원·멱등키·입력 재전송 |

#### 201 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| productName | string | 필수 |  | — |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| buyerName | string | 필수 |  | — |
| createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |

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

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| productName | string | 필수 |  | — |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| buyerName | string | 필수 |  | — |
| createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |

### 계약 원문

```yaml
tags:
- Orders
summary: 회원 단건 주문 생성
operationId: createOrder
description: 구 productId 호환 API이며 SKU가 하나인 상품만 지원한다. Sales 이력 없는 SKU도 허용하고 SKU 없음404·복수SKU409이며
  신규 SKU 주문서 공개 경로는 후속이다. couponId는 선택이며 지정 시 보유 쿠폰과 대상 상품을 검증해 할인액·실부담액을 저장하고 결제
  묶음에서 예약한다. expectedTotalAmount는 할인 전 주문 총액이다. 서로 다른 회원은 같은 키를 독립 사용한다. 같은 회원의 키
  재사용은 상품·수량·구매자 정보·expectedTotalAmount·couponId를 비교한다. 단건도 주문 하나를 가진 결제 묶음으로 생성하고
  groupNumber를 반환한다. 회원당 활성 묶음은 하나이며 PENDING_PAYMENT/PAYMENT_CONFIRMING 중 다른 새 주문은
  409, 동일 입력 재전송은 허용한다. 새 주문 저장·재고 예약·쿠폰 예약은 원자적이며 새 주문 생성 기한은 기본600초다. 승인 실행 접수는
  별도600초 기한과 영속 HTTP 전달 요청을 함께 저장한다. 저장된 기한은 변경하지 않는다.
parameters:
- $ref: '#/components/parameters/OptionalIdempotencyKey'
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/CreateOrderRequest'
      example:
        productId: 1
        quantity: 2
        buyerName: 구매자
        buyerPhone: 010-1234-5678
        expectedTotalAmount: 30000
        couponId: coupon-uuid
x-required-roles:
- USER
- SELLER
responses:
  '201':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/Order'
        examples:
          created:
            value:
              orderNumber: 20261001-000001
              productName: 가을 니트
              quantity: 2
              unitPrice: 15000
              totalAmount: 30000
              discountAmount: 0
              payableAmount: 30000
              status: PENDING_PAYMENT
              buyerName: 구매자
              createdAt: '2026-10-01T00:00:00Z'
              expiresAt: '2026-10-01T00:10:00Z'
              cancelledAt: null
              groupNumber: PG-00000000-0000-0000-0000-000000000149
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    $ref: '#/components/responses/ShoppingUnavailable'
  '200':
    description: 동일 회원·멱등키·입력 재전송
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/Order'
        examples:
          replay:
            value:
              orderNumber: 20261001-000001
              productName: 가을 니트
              quantity: 2
              unitPrice: 15000
              totalAmount: 30000
              discountAmount: 0
              payableAmount: 30000
              status: PENDING_PAYMENT
              buyerName: 구매자
              createdAt: '2026-10-01T00:00:00Z'
              expiresAt: '2026-10-01T00:10:00Z'
              cancelledAt: null
              groupNumber: PG-00000000-0000-0000-0000-000000000149
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/orders

본인 주문 내역

createdAt 및 id 내림차순. SELLER도 본인 거래만 조회한다.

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
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 필수 |  | — |
| items&#91;&#93;.orderNumber | string | 필수 |  | — |
| items&#91;&#93;.groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| items&#91;&#93;.productName | string | 필수 |  | — |
| items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| items&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| items&#91;&#93;.buyerName | string | 필수 |  | — |
| items&#91;&#93;.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |
| page | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| size | integer | 필수 |  | {&quot;minimum&quot;: 1, &quot;maximum&quot;: 100} |
| totalElements | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| totalPages | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |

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
summary: 본인 주문 내역
operationId: listMyOrders
description: createdAt 및 id 내림차순. SELLER도 본인 거래만 조회한다.
parameters:
- name: page
  in: query
  required: false
  schema:
    type: integer
    minimum: 0
    default: 0
- name: size
  in: query
  required: false
  schema:
    type: integer
    minimum: 1
    maximum: 100
    default: 20
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/OrderHistory'
        examples:
          normal:
            value:
              items:
              - orderNumber: 20261001-000001
                productName: 가을 니트
                quantity: 2
                unitPrice: 15000
                totalAmount: 30000
                discountAmount: 0
                payableAmount: 30000
                status: PENDING_PAYMENT
                buyerName: 구매자
                createdAt: '2026-10-01T00:00:00Z'
                expiresAt: '2026-10-01T00:10:00Z'
                cancelledAt: null
                groupNumber: PG-00000000-0000-0000-0000-000000000149
              page: 0
              size: 20
              totalElements: 1
              totalPages: 1
          empty:
            value:
              items: []
              page: 0
              size: 20
              totalElements: 0
              totalPages: 0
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

## GET /v1/orders/{orderNumber}

본인 주문 조회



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
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| productName | string | 필수 |  | — |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| buyerName | string | 필수 |  | — |
| createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |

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
summary: 본인 주문 조회
operationId: getMyOrder
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/Order'
        examples:
          normal:
            value:
              orderNumber: 20261001-000001
              productName: 가을 니트
              quantity: 2
              unitPrice: 15000
              totalAmount: 30000
              discountAmount: 0
              payableAmount: 30000
              status: PENDING_PAYMENT
              buyerName: 구매자
              createdAt: '2026-10-01T00:00:00Z'
              expiresAt: '2026-10-01T00:10:00Z'
              cancelledAt: null
              groupNumber: PG-00000000-0000-0000-0000-000000000149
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
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/orders/{orderNumber}/cancel

결제 전 본인 주문 취소

여러 주문이 연결된 묶음의 개별 주문 취소는 409이며 묶음 전체 취소 API를 사용한다. 단건 묶음은 기존 주문 경로로 전체 취소하고 CANCELLED 재전송은 204. 그룹 없는 기존 주문의 반복 취소와 결제 진행·완료·실패·만료는 409.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| orderNumber | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 취소 및 예약 재고 복구, 본문 없음 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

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
summary: 결제 전 본인 주문 취소
operationId: cancelMyOrder
description: 여러 주문이 연결된 묶음의 개별 주문 취소는 409이며 묶음 전체 취소 API를 사용한다. 단건 묶음은 기존 주문 경로로 전체
  취소하고 CANCELLED 재전송은 204. 그룹 없는 기존 주문의 반복 취소와 결제 진행·완료·실패·만료는 409.
x-required-roles:
- USER
- SELLER
responses:
  '204':
    description: 취소 및 예약 재고 복구, 본문 없음
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    $ref: '#/components/responses/AuthUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/OrderNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/payment-groups/active

본인의 활성 결제 묶음 조회

회원의 PENDING_PAYMENT, PAYMENT_CONFIRMING 또는 COMPENSATION_PENDING 묶음 하나를 반환한다. 생성·결제 응답 유실 또는 새로고침 후 결과 복구에 사용한다. 활성 묶음이 없으면 204이며 보상 대기는 계속 노출하고 실패·취소·만료·완료 묶음은 활성 조회에서 제외한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 204 | 활성 묶음 없음, 본문 없음 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| groupNumber | string | 필수 |  | — |
| status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;maxLength&quot;: 64} |
| expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 같은 시도의 재전송으로 연장하지 않는다. 준비 단계·거절로 PENDING에 돌아온 동안·V105 이전 확인중 주문은 null. | {&quot;format&quot;: &quot;date-time&quot;} |
| orders | array | 필수 |  | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| orders&#91;&#93;.orderNumber | string | 필수 |  | — |
| orders&#91;&#93;.groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| orders&#91;&#93;.productName | string | 필수 |  | — |
| orders&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| orders&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| orders&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| orders&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| orders&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| orders&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| orders&#91;&#93;.buyerName | string | 필수 |  | — |
| orders&#91;&#93;.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |

```json
{
  "groupNumber": "PG-00000000-0000-0000-0000-000000000149",
  "status": "PENDING_PAYMENT",
  "totalAmount": 25000,
  "discountAmount": 0,
  "payableAmount": 25000,
  "couponId": null,
  "expiresAt": "2026-10-08T00:10:00Z",
  "processingExpiresAt": null,
  "orders": [
    {
      "orderNumber": "OD-20261008-000001",
      "productName": "상품 1",
      "quantity": 2,
      "unitPrice": 10000,
      "totalAmount": 20000,
      "discountAmount": 0,
      "payableAmount": 20000,
      "status": "PENDING_PAYMENT",
      "buyerName": "구매자",
      "createdAt": "2026-10-08T00:00:00Z",
      "expiresAt": "2026-10-08T00:10:00Z",
      "cancelledAt": null,
      "groupNumber": "PG-00000000-0000-0000-0000-000000000149"
    },
    {
      "orderNumber": "OD-20261008-000002",
      "productName": "상품 2",
      "quantity": 1,
      "unitPrice": 5000,
      "totalAmount": 5000,
      "discountAmount": 0,
      "payableAmount": 5000,
      "status": "PENDING_PAYMENT",
      "buyerName": "구매자",
      "createdAt": "2026-10-08T00:00:00Z",
      "expiresAt": "2026-10-08T00:10:00Z",
      "cancelledAt": null,
      "groupNumber": "PG-00000000-0000-0000-0000-000000000149"
    }
  ],
  "paymentId": null
}
```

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
- Payment Groups
summary: 본인의 활성 결제 묶음 조회
operationId: getMyActivePaymentGroup
description: 회원의 PENDING_PAYMENT, PAYMENT_CONFIRMING 또는 COMPENSATION_PENDING 묶음 하나를
  반환한다. 생성·결제 응답 유실 또는 새로고침 후 결과 복구에 사용한다. 활성 묶음이 없으면 204이며 보상 대기는 계속 노출하고 실패·취소·만료·완료
  묶음은 활성 조회에서 제외한다.
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/PaymentGroup'
        example:
          groupNumber: PG-00000000-0000-0000-0000-000000000149
          status: PENDING_PAYMENT
          totalAmount: 25000
          discountAmount: 0
          payableAmount: 25000
          couponId: null
          expiresAt: '2026-10-08T00:10:00Z'
          processingExpiresAt: null
          orders:
          - orderNumber: OD-20261008-000001
            productName: 상품 1
            quantity: 2
            unitPrice: 10000
            totalAmount: 20000
            discountAmount: 0
            payableAmount: 20000
            status: PENDING_PAYMENT
            buyerName: 구매자
            createdAt: '2026-10-08T00:00:00Z'
            expiresAt: '2026-10-08T00:10:00Z'
            cancelledAt: null
            groupNumber: PG-00000000-0000-0000-0000-000000000149
          - orderNumber: OD-20261008-000002
            productName: 상품 2
            quantity: 1
            unitPrice: 5000
            totalAmount: 5000
            discountAmount: 0
            payableAmount: 5000
            status: PENDING_PAYMENT
            buyerName: 구매자
            createdAt: '2026-10-08T00:00:00Z'
            expiresAt: '2026-10-08T00:10:00Z'
            cancelledAt: null
            groupNumber: PG-00000000-0000-0000-0000-000000000149
          paymentId: null
  '204':
    description: 활성 묶음 없음, 본문 없음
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

## GET /v1/payment-groups/{number}

본인 결제 묶음과 상품별 주문 조회

다른 회원 묶음과 없는 묶음은 동일 404. 합계와 상품별 주문 목록 및 결제 시도 ID를 반환한다. 각 주문은 내 주문 목록·상세에서 별도로 조회된다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string | 본인 결제 묶음 번호 |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| groupNumber | string | 필수 |  | — |
| status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;maxLength&quot;: 64} |
| expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 같은 시도의 재전송으로 연장하지 않는다. 준비 단계·거절로 PENDING에 돌아온 동안·V105 이전 확인중 주문은 null. | {&quot;format&quot;: &quot;date-time&quot;} |
| orders | array | 필수 |  | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| orders&#91;&#93;.orderNumber | string | 필수 |  | — |
| orders&#91;&#93;.groupNumber | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null. | — |
| orders&#91;&#93;.productName | string | 필수 |  | — |
| orders&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| orders&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| orders&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| orders&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| orders&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| orders&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;CANCELLED&quot;, &quot;EXPIRED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| orders&#91;&#93;.buyerName | string | 필수 |  | — |
| orders&#91;&#93;.createdAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.expiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.cancelledAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| orders&#91;&#93;.salesInfoId | schema | 선택 | 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의 skuId를 사용한다. | — |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |

```json
{
  "groupNumber": "PG-00000000-0000-0000-0000-000000000149",
  "status": "PENDING_PAYMENT",
  "totalAmount": 25000,
  "discountAmount": 0,
  "payableAmount": 25000,
  "couponId": null,
  "expiresAt": "2026-10-08T00:10:00Z",
  "processingExpiresAt": null,
  "orders": [
    {
      "orderNumber": "OD-20261008-000001",
      "productName": "상품 1",
      "quantity": 2,
      "unitPrice": 10000,
      "totalAmount": 20000,
      "discountAmount": 0,
      "payableAmount": 20000,
      "status": "PENDING_PAYMENT",
      "buyerName": "구매자",
      "createdAt": "2026-10-08T00:00:00Z",
      "expiresAt": "2026-10-08T00:10:00Z",
      "cancelledAt": null,
      "groupNumber": "PG-00000000-0000-0000-0000-000000000149"
    },
    {
      "orderNumber": "OD-20261008-000002",
      "productName": "상품 2",
      "quantity": 1,
      "unitPrice": 5000,
      "totalAmount": 5000,
      "discountAmount": 0,
      "payableAmount": 5000,
      "status": "PENDING_PAYMENT",
      "buyerName": "구매자",
      "createdAt": "2026-10-08T00:00:00Z",
      "expiresAt": "2026-10-08T00:10:00Z",
      "cancelledAt": null,
      "groupNumber": "PG-00000000-0000-0000-0000-000000000149"
    }
  ],
  "paymentId": null
}
```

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
- Payment Groups
summary: 본인 결제 묶음과 상품별 주문 조회
operationId: getMyPaymentGroup
description: 다른 회원 묶음과 없는 묶음은 동일 404. 합계와 상품별 주문 목록 및 결제 시도 ID를 반환한다. 각 주문은 내 주문 목록·상세에서
  별도로 조회된다.
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/PaymentGroup'
        example:
          groupNumber: PG-00000000-0000-0000-0000-000000000149
          status: PENDING_PAYMENT
          totalAmount: 25000
          discountAmount: 0
          payableAmount: 25000
          couponId: null
          expiresAt: '2026-10-08T00:10:00Z'
          processingExpiresAt: null
          orders:
          - orderNumber: OD-20261008-000001
            productName: 상품 1
            quantity: 2
            unitPrice: 10000
            totalAmount: 20000
            discountAmount: 0
            payableAmount: 20000
            status: PENDING_PAYMENT
            buyerName: 구매자
            createdAt: '2026-10-08T00:00:00Z'
            expiresAt: '2026-10-08T00:10:00Z'
            cancelledAt: null
            groupNumber: PG-00000000-0000-0000-0000-000000000149
          - orderNumber: OD-20261008-000002
            productName: 상품 2
            quantity: 1
            unitPrice: 5000
            totalAmount: 5000
            discountAmount: 0
            payableAmount: 5000
            status: PENDING_PAYMENT
            buyerName: 구매자
            createdAt: '2026-10-08T00:00:00Z'
            expiresAt: '2026-10-08T00:10:00Z'
            cancelledAt: null
            groupNumber: PG-00000000-0000-0000-0000-000000000149
          paymentId: null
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
  - $ref: '#/components/parameters/GroupNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/payment-groups/{number}/cancel

결제 전 전체 주문 취소

PENDING_PAYMENT 묶음의 상품별 주문 전체를 취소하고 예약 재고를 함께 반환한다. CANCELLED 재전송은 204. 결제 확인 중·완료·실패·만료는 409. 이 경로는 묶음 전체 취소만 지원하며 결제 후 환불은 별도 환불 API를 사용한다. 카트는 삭제하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string | 본인 결제 묶음 번호 |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 전체 취소 및 예약 재고 복구, 본문 없음 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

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
- Payment Groups
summary: 결제 전 전체 주문 취소
operationId: cancelMyPaymentGroup
description: PENDING_PAYMENT 묶음의 상품별 주문 전체를 취소하고 예약 재고를 함께 반환한다. CANCELLED 재전송은 204.
  결제 확인 중·완료·실패·만료는 409. 이 경로는 묶음 전체 취소만 지원하며 결제 후 환불은 별도 환불 API를 사용한다. 카트는 삭제하지 않는다.
x-required-roles:
- USER
- SELLER
responses:
  '204':
    description: 전체 취소 및 예약 재고 복구, 본문 없음
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    $ref: '#/components/responses/AuthUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/GroupNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/payment-groups/{number}/refundable-targets

결제 묶음의 선택 환불 대상 조회

commercecore.refunds.api-enabled=true일 때만 제공한다. 본인 결제 묶음의 주문별 할인 반영 환불액과 선택 가능 여부를 반환한다. cartItemId가 없는 직접 주문·레거시 주문 및 연결이 모호한 주문은 선택 환불에서 제외된다. 전체 환불 정책은 변경하지 않는다. 조회 결과는 예약이 아니므로 접수 시 소유권·168시간 기한·결제 상태·중복 대상을 다시 검증한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 주문별 환불 대상과 불가 이유 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 404 | 본인 결제 묶음이 없거나 API가 비활성화됨 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.orderId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data&#91;&#93;.cartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;} |
| data&#91;&#93;.productName | string | 필수 |  | — |
| data&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| data&#91;&#93;.refundAmount | integer | 필수 | 현재 환불 가능한 할인 반영 금액. 항목 실결제액에서 성공·처리 중·미확정 금액을 뺀 값이며 remainingRefundableAmount와 같다 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.succeededQuantity | integer | 필수 |  | {&quot;minimum&quot;: 0} |
| data&#91;&#93;.heldQuantity | integer | 필수 |  | {&quot;minimum&quot;: 0} |
| data&#91;&#93;.refundableQuantity | integer | 필수 |  | {&quot;minimum&quot;: 0} |
| data&#91;&#93;.remainingRefundableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.refundable | boolean | 필수 |  | — |
| data&#91;&#93;.unavailableReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 선택 가능하면 null. ALREADY_REQUESTED는 처리 중·결과 확인 중·완료 대상을 포함한다. | {&quot;enum&quot;: &#91;null, &quot;PAYMENT_NOT_COMPLETED&quot;, &quot;REFUND_WINDOW_EXPIRED&quot;, &quot;ALREADY_REQUESTED&quot;, &quot;CART_ITEM_UNAVAILABLE&quot;, &quot;CART_ITEM_AMBIGUOUS&quot;, &quot;SYSTEM_COMPENSATION&quot;, &quot;LEGACY_REFUND_UNAVAILABLE&quot;&#93;} |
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
tags:
- Payment Groups
operationId: listRefundableTargets
summary: 결제 묶음의 선택 환불 대상 조회
description: commercecore.refunds.api-enabled=true일 때만 제공한다. 본인 결제 묶음의 주문별 할인 반영 환불액과
  선택 가능 여부를 반환한다. cartItemId가 없는 직접 주문·레거시 주문 및 연결이 모호한 주문은 선택 환불에서 제외된다. 전체 환불 정책은
  변경하지 않는다. 조회 결과는 예약이 아니므로 접수 시 소유권·168시간 기한·결제 상태·중복 대상을 다시 검증한다.
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
responses:
  '200':
    description: 주문별 환불 대상과 불가 이유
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
                $ref: '#/components/schemas/RefundableTarget'
            error:
              type: 'null'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '404':
    description: 본인 결제 묶음이 없거나 API가 비활성화됨
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/payment-groups/{number}/refunds

본인 주문의 전체·선택 항목·부분 수량 환불 접수

commercecore.refunds.api-enabled=true일 때 제공한다. 신규 주문서는 Kafka 환불이다. execution-enabled 설정값은 남아 있지만 코드는 읽지 않는다. 신규 접수는 이 옵션과 무관하게 원문·수량 및 금액 예약·commerce.refund.requests.v1 Outbox를 함께 저장한다. 주문 항목과 결제 묶음의 상태는 바꾸지 않는다. 공용 Outbox relay가 중지되면 접수는 보존되지만 전달은 지연된다.
본문 생략은 전체 잔여 항목·수량이다. items는 orderId와 선택적 quantity로 일부 항목·수량을 지정한다. quantity 생략은 해당 항목 잔여 전량이다. cartItemIds는 저장된 유일한 출처와 연결된 항목 잔여 전량이다. 두 입력 방식을 혼용할 수 없으며 빈 객체·빈 배열·null·중복 ID·소수·알 수 없는 필드는 400이다. expectedAmount는 서버 계산 합계와 다르면 409이다.
신규 주문서는 저장 승인시각부터 168시간 미만에 접수한다. 시스템 보상 fence와 CANCEL_PENDING(이전 정책 미완료 데이터)만 신규 접수 409다. 같은 결제의 다른 미완료 환불은 접수를 막지 않는다. 잔여 수량은 구매 수량에서 성공·PROCESSING·UNKNOWN을 뺀 값이고, 금액은 항목 실결제액에서 같은 기준의 금액을 뺀 잔액이다. 단가×수량과 잔여 실결제액 중 작은 값을 서버가 계산한다. 요청 수량은 성공 시에만 재고로 복원하며 쿠폰은 전수량 성공 때 원래 만료를 유지하여 한 번 복원한다.
같은 회원·키와 정렬된 입력 형태·지정 수량·expectedAmount가 같으면 기존 요청을 200으로 반환한다. 완료·기간 경과 후에도 재조회하며 다른 원문은 409다. 최초 201은 접수이며 완료가 아니다. UNKNOWN은 수량·금액 예약을 유지한다. 확정 실패만 예약을 해제해 다시 환불할 수 있게 한다. 주문 상태는 성공으로 확정된 사실(PAID, PARTIALLY_REFUNDED, REFUNDED)만 가진다.
policyVersion=0 주문의 환불 요청은 409로 거절한다(기존 원문 데이터만 보존). 자동 Kafka 재발행하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string | 본인 결제 묶음 번호 |
| Idempotency-Key | header | 필수 | string | 환불 요청 멱등 키. 회원별 같은 입력은 기존 요청을 반환하며 다른 결제 묶음/장바구니 ID 입력은 409. |

### 요청 본문

본문: 선택

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 선택 | orderId 중복 금지. quantity 생략은 최초 접수 시점의 잔여 전량이다. | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| items&#91;&#93;.orderId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.quantity | integer | 선택 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |
| cartItemIds | array | 선택 | 저장 출처와 유일하게 연결된 주문의 잔여 전량 | {&quot;minItems&quot;: 1, &quot;maxItems&quot;: 100} |
| expectedAmount | integer | 선택 | 서버 계산 총액 대조용이며 금액 원본이 아님 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |

```json
{
  "cartItemIds": [
    101
  ]
}
```

### 응답

| 상태 코드 | 설명 |
|---|---|
| 201 | 환불 접수 및 대상·실부담액 스냅샷 저장 |
| 200 | 동일 멱등 키·동일 입력 재요청, 기존 요청 반환 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 201 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.id | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.refundRequestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 신규 Kafka 고정 요청 ID. 현재 생성은 UUID이며 계약상 영숫자·밑줄·하이픈1~64자를 허용한다. legacy는 null | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| data.paymentGroupNumber | string | 필수 |  | — |
| data.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.cumulativeRefundAmount | integer | 필수 | 결제 묶음에서 SUCCESS 확정된 환불 요청의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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

```json
{
  "success": true,
  "data": {
    "id": 51,
    "refundRequestId": null,
    "paymentGroupNumber": "PG-EXAMPLE",
    "refundAmount": 1900,
    "cumulativeRefundAmount": 0,
    "status": "PROCESSING",
    "requestedAt": "2026-10-09T00:00:00Z",
    "resolvedAt": null,
    "targets": [
      {
        "cartItemId": 101,
        "orderId": 301,
        "productId": 1,
        "productName": "A",
        "quantity": 2,
        "refundAmount": 1900
      }
    ],
    "recovery": {
      "retryCount": 0,
      "retryExhausted": false,
      "nextActionAt": "2026-10-09T00:00:00Z"
    }
  },
  "error": null
}
```

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | object | 필수 |  | — |
| data.id | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.refundRequestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 신규 Kafka 고정 요청 ID. 현재 생성은 UUID이며 계약상 영숫자·밑줄·하이픈1~64자를 허용한다. legacy는 null | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| data.paymentGroupNumber | string | 필수 |  | — |
| data.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.cumulativeRefundAmount | integer | 필수 | 결제 묶음에서 SUCCESS 확정된 환불 요청의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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
- Payment Groups
operationId: requestMyRefund
summary: 본인 주문의 전체·선택 항목·부분 수량 환불 접수
description: 'commercecore.refunds.api-enabled=true일 때 제공한다. 신규 주문서는 Kafka 환불이다. execution-enabled
  설정값은 남아 있지만 코드는 읽지 않는다. 신규 접수는 이 옵션과 무관하게 원문·수량 및 금액 예약·commerce.refund.requests.v1
  Outbox를 함께 저장한다. 주문 항목과 결제 묶음의 상태는 바꾸지 않는다. 공용 Outbox relay가 중지되면 접수는 보존되지만 전달은
  지연된다.

  본문 생략은 전체 잔여 항목·수량이다. items는 orderId와 선택적 quantity로 일부 항목·수량을 지정한다. quantity 생략은
  해당 항목 잔여 전량이다. cartItemIds는 저장된 유일한 출처와 연결된 항목 잔여 전량이다. 두 입력 방식을 혼용할 수 없으며 빈 객체·빈
  배열·null·중복 ID·소수·알 수 없는 필드는 400이다. expectedAmount는 서버 계산 합계와 다르면 409이다.

  신규 주문서는 저장 승인시각부터 168시간 미만에 접수한다. 시스템 보상 fence와 CANCEL_PENDING(이전 정책 미완료 데이터)만 신규
  접수 409다. 같은 결제의 다른 미완료 환불은 접수를 막지 않는다. 잔여 수량은 구매 수량에서 성공·PROCESSING·UNKNOWN을 뺀 값이고,
  금액은 항목 실결제액에서 같은 기준의 금액을 뺀 잔액이다. 단가×수량과 잔여 실결제액 중 작은 값을 서버가 계산한다. 요청 수량은 성공 시에만
  재고로 복원하며 쿠폰은 전수량 성공 때 원래 만료를 유지하여 한 번 복원한다.

  같은 회원·키와 정렬된 입력 형태·지정 수량·expectedAmount가 같으면 기존 요청을 200으로 반환한다. 완료·기간 경과 후에도 재조회하며
  다른 원문은 409다. 최초 201은 접수이며 완료가 아니다. UNKNOWN은 수량·금액 예약을 유지한다. 확정 실패만 예약을 해제해 다시 환불할
  수 있게 한다. 주문 상태는 성공으로 확정된 사실(PAID, PARTIALLY_REFUNDED, REFUNDED)만 가진다.

  policyVersion=0 주문의 환불 요청은 409로 거절한다(기존 원문 데이터만 보존). 자동 Kafka 재발행하지 않는다.'
x-required-roles:
- USER
- SELLER
parameters:
- $ref: '#/components/parameters/RequiredRefundIdempotencyKey'
requestBody:
  required: false
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/RefundRequest'
      example:
        cartItemIds:
        - 101
responses:
  '201':
    description: 환불 접수 및 대상·실부담액 스냅샷 저장
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RefundViewEnvelope'
        example:
          success: true
          data:
            id: 51
            refundRequestId: null
            paymentGroupNumber: PG-EXAMPLE
            refundAmount: 1900
            cumulativeRefundAmount: 0
            status: PROCESSING
            requestedAt: '2026-10-09T00:00:00Z'
            resolvedAt: null
            targets:
            - cartItemId: 101
              orderId: 301
              productId: 1
              productName: A
              quantity: 2
              refundAmount: 1900
            recovery:
              retryCount: 0
              retryExhausted: false
              nextActionAt: '2026-10-09T00:00:00Z'
          error: null
  '200':
    description: 동일 멱등 키·동일 입력 재요청, 기존 요청 반환
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RefundViewEnvelope'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    $ref: '#/components/responses/AuthUnavailable'
경로 공통 선언:
  parameters:
  - $ref: '#/components/parameters/GroupNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/payment-groups/{number}/refunds

본인 결제 묶음 환불 이력



**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string | 본인 결제 묶음 번호 |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 회원 본인 결제 묶음의 환불 요청 목록 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | JWT 세션 상태를 확인할 Member 또는 회원 저장소가 일시적으로 불가하여 요청을 허용하지 않음. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | schema | 필수 |  | — |
| data | array | 필수 |  | — |
| data&#91;&#93;.id | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data&#91;&#93;.refundRequestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 신규 Kafka 고정 요청 ID. 현재 생성은 UUID이며 계약상 영숫자·밑줄·하이픈1~64자를 허용한다. legacy는 null | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| data&#91;&#93;.paymentGroupNumber | string | 필수 |  | — |
| data&#91;&#93;.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data&#91;&#93;.cumulativeRefundAmount | integer | 필수 | 결제 묶음에서 SUCCESS 확정된 환불 요청의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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
- Payment Groups
operationId: listMyRefunds
summary: 본인 결제 묶음 환불 이력
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 회원 본인 결제 묶음의 환불 요청 목록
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
                $ref: '#/components/schemas/RefundView'
            error:
              type: 'null'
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
  - $ref: '#/components/parameters/GroupNumber'
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/payment-groups/{number}/refunds/{id}

본인 환불 요청 상세



**인증:** `[{"BearerAuth": []}]`
**태그:** Payment Groups

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string | 본인 결제 묶음 번호 |
| id | path | 필수 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 환불 요청과 전체 대상 상세 |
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
| data.refundRequestId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 신규 Kafka 고정 요청 ID. 현재 생성은 UUID이며 계약상 영숫자·밑줄·하이픈1~64자를 허용한다. legacy는 null | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| data.paymentGroupNumber | string | 필수 |  | — |
| data.refundAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| data.cumulativeRefundAmount | integer | 필수 | 결제 묶음에서 SUCCESS 확정된 환불 요청의 누적 금액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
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
- Payment Groups
operationId: getMyRefund
summary: 본인 환불 요청 상세
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 환불 요청과 전체 대상 상세
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RefundViewEnvelope'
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
  - $ref: '#/components/parameters/GroupNumber'
  - $ref: '#/components/parameters/RefundId'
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

## POST /v1/order-sheets

새 Payment 계약의 주문 생성과 결제 준비

SKU 또는 장바구니 선택으로 주문과 재고·쿠폰 선점, 판매자별 할인후 금액·설정 수수료 스냅샷, Payment 생성 전달 원문을 같은 Core 트랜잭션에 저장한다. 커밋 뒤 Payment 생성을 시도하며 준비 성공도 PENDING을 유지한다. 준비 응답 유실은 같은 orderRef·저장 원문으로 복구한다. 설정 commerce.commission-rate가 필요하며 임의 기본 요율은 없다. 이 새 경로의 결제액과 각 판매자 금액은 Payment 서비스 계약대로 양수다. 기존 legacy 0원 경로는 삭제됐다(#390). 같은 키·같은 입력은 원래 주문·금액·기한을 돌려준다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| X-Idempotency-Key | header | 필수 | string | 회원별 요청 식별자. 동일 키·입력 재전송은 카트 변경·삭제 뒤에도 기존 결과로 연결한다. 다른 입력은 409이며 재전송 HTTP 상태는 각 API의 응답 정의를 따른다. |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | &#91;&#x27;array&#x27;, &#x27;null&#x27;&#93; | 선택 |  | — |
| cartItems | &#91;&#x27;array&#x27;, &#x27;null&#x27;&#93; | 선택 |  | {&quot;maxItems&quot;: 100} |
| buyerName | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 64} |
| buyerPhone | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 32} |
| expectedAmount | integer | 필수 | 쿠폰 적용 후 예상 실결제액 | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 선택 |  | {&quot;maxLength&quot;: 64} |
| couponSkuId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 선택 | 쿠폰을 선택한 경우 적용할 주문 항목의 SKU | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| &#91;oneOf 1&#93;.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| &#91;oneOf 2&#93;.cartItems | array | 필수 |  | {&quot;minItems&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 201 | 새 주문 저장. paymentId가 null이고 paymentStatus가 PREPARING이면 준비 지연이며 결제 준비 성공이 아니다. |
| 200 | 동일 입력 재요청 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |

#### 201 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| order | object | 필수 |  | — |
| order.orderNumber | string | 필수 |  | — |
| order.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| order.failureReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.createdAt | string | 필수 | 주문서를 만든 시각(UTC) | {&quot;format&quot;: &quot;date-time&quot;} |
| order.expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.couponOrderItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| order.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productName | string | 필수 |  | — |
| order.items&#91;&#93;.sellerId | string | 필수 |  | {&quot;format&quot;: &quot;uuid&quot;} |
| order.items&#91;&#93;.mainImageUrl | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.selectedOptions | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| order.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.sourceCartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.sourceCartVersion | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;CANCEL_PENDING&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment | object | 필수 |  | — |
| payment.orderNumber | string | 필수 |  | — |
| payment.orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| payment.pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| payment.pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| payment.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| payment.compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| payment.compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| payment.compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| order | object | 필수 |  | — |
| order.orderNumber | string | 필수 |  | — |
| order.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| order.failureReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.createdAt | string | 필수 | 주문서를 만든 시각(UTC) | {&quot;format&quot;: &quot;date-time&quot;} |
| order.expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.couponOrderItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| order.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productName | string | 필수 |  | — |
| order.items&#91;&#93;.sellerId | string | 필수 |  | {&quot;format&quot;: &quot;uuid&quot;} |
| order.items&#91;&#93;.mainImageUrl | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.selectedOptions | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| order.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.sourceCartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.sourceCartVersion | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;CANCEL_PENDING&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment | object | 필수 |  | — |
| payment.orderNumber | string | 필수 |  | — |
| payment.orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| payment.pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| payment.pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| payment.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| payment.compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| payment.compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| payment.compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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
tags:
- Orders
operationId: createRelayOrderSheet
summary: 새 Payment 계약의 주문 생성과 결제 준비
description: SKU 또는 장바구니 선택으로 주문과 재고·쿠폰 선점, 판매자별 할인후 금액·설정 수수료 스냅샷, Payment 생성 전달
  원문을 같은 Core 트랜잭션에 저장한다. 커밋 뒤 Payment 생성을 시도하며 준비 성공도 PENDING을 유지한다. 준비 응답 유실은 같은
  orderRef·저장 원문으로 복구한다. 설정 commerce.commission-rate가 필요하며 임의 기본 요율은 없다. 이 새 경로의 결제액과
  각 판매자 금액은 Payment 서비스 계약대로 양수다. 기존 legacy 0원 경로는 삭제됐다(#390). 같은 키·같은 입력은 원래 주문·금액·기한을
  돌려준다.
x-required-roles:
- USER
- SELLER
parameters:
- $ref: '#/components/parameters/RequiredIdempotencyKey'
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/RelayOrderRequest'
responses:
  '201':
    description: 새 주문 저장. paymentId가 null이고 paymentStatus가 PREPARING이면 준비 지연이며 결제
      준비 성공이 아니다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayOrderView'
  '200':
    description: 동일 입력 재요청
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayOrderView'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/order-sheets

본인 주문서 목록

본인 주문서를 createdAt·id 내림차순으로 페이지 조회한다. 각 원소는 GET /v1/order-sheets/{number} 응답과 같은 모양이다. 결제 연동 행이 있는 새 주문서(policy1)만 대상이며 예전 결제 묶음은 GET /v1/orders로 본다. FAILED·EXPIRED·CANCELLED이면서 시스템 보상(늦은 승인 포함)이나 예전 늦은 승인 환불 이력이 없는 주문서는 결제 시도나 결제 전 취소로 보고 빼며 totalElements·totalPages에도 세지 않는다. 흔적이 있으면 주문 상태가 FAILED·EXPIRED·CANCELLED여도 넣고 compensation·refundStatus로 자동 취소를 알린다. 결제 전 취소 뒤 늦은 승인이 오거나 처리 기한 보상이 완료되어 CANCELLED가 된 주문서는 보상 이력이 있으므로 보인다. 읽기 전용이라 결제 기한 처리·잠금을 하지 않으므로 기한이 지난 PENDING은 만료 작업이나 단건 조회 전까지 PENDING으로 보일 수 있다. page × size가 2147483647을 초과하면 400이다.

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
| 200 | 본인 주문서 페이지 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| items | array | 필수 |  | — |
| items&#91;&#93;.order | object | 필수 |  | — |
| items&#91;&#93;.order.orderNumber | string | 필수 |  | — |
| items&#91;&#93;.order.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| items&#91;&#93;.order.failureReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| items&#91;&#93;.order.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.order.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| items&#91;&#93;.order.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.order.createdAt | string | 필수 | 주문서를 만든 시각(UTC) | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.order.expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.order.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.order.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.order.couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| items&#91;&#93;.order.couponOrderItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.order.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| items&#91;&#93;.payment | object | 필수 |  | — |
| items&#91;&#93;.payment.orderNumber | string | 필수 |  | — |
| items&#91;&#93;.payment.orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| items&#91;&#93;.payment.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.payment.paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| items&#91;&#93;.payment.pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| items&#91;&#93;.payment.pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| items&#91;&#93;.payment.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| items&#91;&#93;.payment.expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.payment.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| items&#91;&#93;.payment.refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| items&#91;&#93;.payment.compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| items&#91;&#93;.payment.compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| items&#91;&#93;.payment.compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| items&#91;&#93;.payment.compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| items&#91;&#93;.payment.compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| page | integer | 필수 |  | {&quot;minimum&quot;: 0} |
| size | integer | 필수 |  | {&quot;minimum&quot;: 1, &quot;maximum&quot;: 100} |
| totalElements | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| totalPages | integer | 필수 |  | {&quot;minimum&quot;: 0} |

```json
{
  "items": [
    {
      "order": {
        "orderNumber": "PG-00000000-0000-0000-0000-000000000510",
        "status": "PAID",
        "failureReason": null,
        "totalAmount": 8000,
        "discountAmount": 0,
        "payableAmount": 8000,
        "createdAt": "2026-12-14T01:00:00Z",
        "expiresAt": "2026-12-14T01:10:00Z",
        "processingExpiresAt": null,
        "paymentId": 7001,
        "couponId": null,
        "couponOrderItemId": null,
        "items": [
          {
            "orderItemId": 1,
            "skuId": 501,
            "productId": 101,
            "productName": "가을 니트",
            "sellerId": "33333333-3333-4333-8333-333333333333",
            "mainImageUrl": null,
            "selectedOptions": null,
            "quantity": 2,
            "unitPrice": 4000,
            "totalAmount": 8000,
            "discountAmount": 0,
            "payableAmount": 8000,
            "sourceCartItemId": null,
            "sourceCartVersion": null,
            "status": "PAID"
          }
        ]
      },
      "payment": {
        "orderNumber": "PG-00000000-0000-0000-0000-000000000510",
        "orderStatus": "PAID",
        "paymentId": 7001,
        "paymentStatus": "APPROVED",
        "pgOrderId": "PG-00000000-0000-0000-0000-000000000510-1",
        "pgProvider": "TOSS",
        "amount": 8000,
        "expiresAt": "2026-12-14T01:10:00Z",
        "processingExpiresAt": null,
        "refundStatus": null,
        "compensation": null
      }
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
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
tags:
- Orders
operationId: listRelayOrderSheets
summary: 본인 주문서 목록
description: 본인 주문서를 createdAt·id 내림차순으로 페이지 조회한다. 각 원소는 GET /v1/order-sheets/{number}
  응답과 같은 모양이다. 결제 연동 행이 있는 새 주문서(policy1)만 대상이며 예전 결제 묶음은 GET /v1/orders로 본다. FAILED·EXPIRED·CANCELLED이면서
  시스템 보상(늦은 승인 포함)이나 예전 늦은 승인 환불 이력이 없는 주문서는 결제 시도나 결제 전 취소로 보고 빼며 totalElements·totalPages에도
  세지 않는다. 흔적이 있으면 주문 상태가 FAILED·EXPIRED·CANCELLED여도 넣고 compensation·refundStatus로
  자동 취소를 알린다. 결제 전 취소 뒤 늦은 승인이 오거나 처리 기한 보상이 완료되어 CANCELLED가 된 주문서는 보상 이력이 있으므로 보인다.
  읽기 전용이라 결제 기한 처리·잠금을 하지 않으므로 기한이 지난 PENDING은 만료 작업이나 단건 조회 전까지 PENDING으로 보일 수 있다.
  page × size가 2147483647을 초과하면 400이다.
x-required-roles:
- USER
- SELLER
parameters:
- name: page
  in: query
  required: false
  schema:
    type: integer
    minimum: 0
    default: 0
- name: size
  in: query
  required: false
  schema:
    type: integer
    minimum: 1
    maximum: 100
    default: 20
responses:
  '200':
    description: 본인 주문서 페이지
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayOrderSheetPage'
        example:
          items:
          - order:
              orderNumber: PG-00000000-0000-0000-0000-000000000510
              status: PAID
              failureReason: null
              totalAmount: 8000
              discountAmount: 0
              payableAmount: 8000
              createdAt: '2026-12-14T01:00:00Z'
              expiresAt: '2026-12-14T01:10:00Z'
              processingExpiresAt: null
              paymentId: 7001
              couponId: null
              couponOrderItemId: null
              items:
              - orderItemId: 1
                skuId: 501
                productId: 101
                productName: 가을 니트
                sellerId: 33333333-3333-4333-8333-333333333333
                mainImageUrl: null
                selectedOptions: null
                quantity: 2
                unitPrice: 4000
                totalAmount: 8000
                discountAmount: 0
                payableAmount: 8000
                sourceCartItemId: null
                sourceCartVersion: null
                status: PAID
            payment:
              orderNumber: PG-00000000-0000-0000-0000-000000000510
              orderStatus: PAID
              paymentId: 7001
              paymentStatus: APPROVED
              pgOrderId: PG-00000000-0000-0000-0000-000000000510-1
              pgProvider: TOSS
              amount: 8000
              expiresAt: '2026-12-14T01:10:00Z'
              processingExpiresAt: null
              refundStatus: null
              compensation: null
          page: 0
          size: 20
          totalElements: 1
          totalPages: 1
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/order-sheets/active

본인의 유효한 새 활성 주문서 복구

새 Payment 연결이 있는 PENDING/PROCESSING 주문을 반환한다. 기한 도달은 같은 잠금 경로에서 만료·해제한 뒤 없으면204다. legacy 활성 조회는 별도다. 이전 policy1/2 미연결 진행중 주문은 없음으로 숨기지 않고409로 보고하며 새 주문 자동 생성·재승인하지 않는다. 조회는 Payment HTTP를 실행하지 않고 기한을 연장하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 본인 새 활성 주문서 |
| 204 | 새 활성 주문서 없음. legacy active도 별도로 확인해야 한다. |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| order | object | 필수 |  | — |
| order.orderNumber | string | 필수 |  | — |
| order.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| order.failureReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.createdAt | string | 필수 | 주문서를 만든 시각(UTC) | {&quot;format&quot;: &quot;date-time&quot;} |
| order.expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.couponOrderItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| order.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productName | string | 필수 |  | — |
| order.items&#91;&#93;.sellerId | string | 필수 |  | {&quot;format&quot;: &quot;uuid&quot;} |
| order.items&#91;&#93;.mainImageUrl | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.selectedOptions | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| order.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.sourceCartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.sourceCartVersion | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;CANCEL_PENDING&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment | object | 필수 |  | — |
| payment.orderNumber | string | 필수 |  | — |
| payment.orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| payment.pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| payment.pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| payment.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| payment.compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| payment.compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| payment.compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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

### 계약 원문

```yaml
tags:
- Orders
operationId: getActiveRelayOrderSheet
summary: 본인의 유효한 새 활성 주문서 복구
description: 새 Payment 연결이 있는 PENDING/PROCESSING 주문을 반환한다. 기한 도달은 같은 잠금 경로에서 만료·해제한
  뒤 없으면204다. legacy 활성 조회는 별도다. 이전 policy1/2 미연결 진행중 주문은 없음으로 숨기지 않고409로 보고하며 새 주문
  자동 생성·재승인하지 않는다. 조회는 Payment HTTP를 실행하지 않고 기한을 연장하지 않는다.
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 본인 새 활성 주문서
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayOrderView'
  '204':
    description: 새 활성 주문서 없음. legacy active도 별도로 확인해야 한다.
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '409':
    $ref: '#/components/responses/Conflict'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## GET /v1/order-sheets/{number}

본인 주문과 결제·늦은 승인 환불 상태



**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 현재 주문·결제 상태. 저장 기한 도달 시 만료를 반영한다. |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| order | object | 필수 |  | — |
| order.orderNumber | string | 필수 |  | — |
| order.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| order.failureReason | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.createdAt | string | 필수 | 주문서를 만든 시각(UTC) | {&quot;format&quot;: &quot;date-time&quot;} |
| order.expiresAt | string | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |
| order.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.couponId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.couponOrderItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items | array | 필수 |  | {&quot;minItems&quot;: 1} |
| order.items&#91;&#93;.orderItemId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.productName | string | 필수 |  | — |
| order.items&#91;&#93;.sellerId | string | 필수 |  | {&quot;format&quot;: &quot;uuid&quot;} |
| order.items&#91;&#93;.mainImageUrl | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.selectedOptions | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| order.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;minimum&quot;: 1} |
| order.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.totalAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.discountAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.payableAmount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.sourceCartItemId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| order.items&#91;&#93;.sourceCartVersion | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 0} |
| order.items&#91;&#93;.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING_PAYMENT&quot;, &quot;PAYMENT_CONFIRMING&quot;, &quot;PAID&quot;, &quot;CANCEL_PENDING&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;REFUNDED&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment | object | 필수 |  | — |
| payment.orderNumber | string | 필수 |  | — |
| payment.orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| payment.paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| payment.pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| payment.pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| payment.amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| payment.expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| payment.refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| payment.compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| payment.compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| payment.compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| payment.compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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

### 계약 원문

```yaml
tags:
- Orders
operationId: getRelayOrderSheet
summary: 본인 주문과 결제·늦은 승인 환불 상태
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
responses:
  '200':
    description: 현재 주문·결제 상태. 저장 기한 도달 시 만료를 반영한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayOrderView'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/order-sheets/{number}/payment

저장된 결제 생성 원문 재전달

유효한 PENDING에서만 준비한다. 성공해도 승인 실행이 아니므로 처리 기한을 시작하지 않는다. 이미 준비된 결제창을 새로 열 때는 checkouts를 사용한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 현재 준비 상태 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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
tags:
- Orders
operationId: prepareRelayPayment
summary: 저장된 결제 생성 원문 재전달
description: 유효한 PENDING에서만 준비한다. 성공해도 승인 실행이 아니므로 처리 기한을 시작하지 않는다. 이미 준비된 결제창을 새로
  열 때는 checkouts를 사용한다.
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
responses:
  '200':
    description: 현재 준비 상태
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayPaymentState'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/order-sheets/{number}/payment/checkouts

PENDING 주문의 새 결제창 요청

Payment의 비멱등 checkout 계약을 사용하므로 호출마다 pgOrderId가 바뀔 수 있다. 미준비 상태면 저장된 생성을 재전달한다. 인증 후 승인에는 가장 최근 pgOrderId를 사용한다. PENDING 생성 기한은 연장하지 않는다. Payment가 결제창마다 PG를 다시 고를 수 있으므로 pgProvider도 함께 바뀔 수 있고, Core는 pgOrderId와 pgProvider를 같은 UPDATE로 저장한다. 프론트는 응답의 pgProvider가 가리키는 PG의 결제창을 연다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 현재 결제창·준비 상태 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |
| 503 | PG_UNAVAILABLE. 이미 준비된 결제의 결제창을 다시 열 때 Payment가 새 결제를 받을 수 있는 PG가 없다고 답했다. 409로 바꾸지 않고 그대로 전달하며 저장한 결제창 정보는 바꾸지 않는다. 잠시 뒤 다시 요청한다. |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "PG_UNAVAILABLE",
    "message": "지금 결제를 받을 수 있는 PG가 없습니다.",
    "requestId": "request-001"
  }
}
```

### 계약 원문

```yaml
tags:
- Orders
operationId: openRelayCheckout
summary: PENDING 주문의 새 결제창 요청
description: Payment의 비멱등 checkout 계약을 사용하므로 호출마다 pgOrderId가 바뀔 수 있다. 미준비 상태면 저장된
  생성을 재전달한다. 인증 후 승인에는 가장 최근 pgOrderId를 사용한다. PENDING 생성 기한은 연장하지 않는다. Payment가 결제창마다
  PG를 다시 고를 수 있으므로 pgProvider도 함께 바뀔 수 있고, Core는 pgOrderId와 pgProvider를 같은 UPDATE로
  저장한다. 프론트는 응답의 pgProvider가 가리키는 PG의 결제창을 연다.
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
responses:
  '200':
    description: 현재 결제창·준비 상태
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayPaymentState'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
  '503':
    description: PG_UNAVAILABLE. 이미 준비된 결제의 결제창을 다시 열 때 Payment가 새 결제를 받을 수 있는 PG가
      없다고 답했다. 409로 바꾸지 않고 그대로 전달하며 저장한 결제창 정보는 바꾸지 않는다. 잠시 뒤 다시 요청한다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        example:
          success: false
          data: null
          error:
            code: PG_UNAVAILABLE
            message: 지금 결제를 받을 수 있는 PG가 없습니다.
            requestId: request-001
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/order-sheets/{number}/payment/approval

인증 완료 후 승인 실행 접수

JWT 구매자와 저장 금액·현재 결제창을 확인한다. 유효 PENDING을 PROCESSING으로 바꾸며 이 시도의 접수+600초 처리 기한과 승인 HTTP 전달 원문을 같은 Core 트랜잭션에 저장한다. 같은 키·원문은 같은 시도이며 기한을 연장하지 않는다. 202와 UNKNOWN은 실패가 아니고 처리 기한까지 PROCESSING을 유지한다. 처리 기한에 닿으면 시스템 보상 intent·fence·공통 환불 Outbox를 저장하고 예약을 해제한다. 승인 거절이면 200으로 orderStatus PENDING·paymentStatus DECLINED·pgOrderId null을 돌려주고 예약을 유지한다. 202 뒤 거절과 Payment 503 PG_UNAVAILABLE은 처음에 202 PROCESSING이고, 1초 폴링 뒤 GET이 같은 모양을 보여 준다. Payment 503은 Payment가 결제창(pgOrderId)을 비운 경우라 다음 전달에서 결제창이 바뀐 것을 보고 거절과 같이 결제 대기(PENDING·DECLINED, pgOrderId·pgProvider null)로 되돌린다. 결제창을 다시 열면 Payment가 PG 호출 기록 판정에 따라 PG를 다시 고르거나 기존 PG를 유지한다. 재결제는 새 결제창을 열고 새 X-Idempotency-Key로 요청한다. 거절된 시도의 키를 다른 본문으로 보내면 409(거절된 승인 시도의 키)다. 보상 fence 뒤 신규 승인·재전달을 차단하며 늦은 승인 사실은 기존 보상에 연결한다. 처리 기한에 닿아 보상 대기가 되면 이 시도의 승인 전달을 TIMEOUT(ORDER_CLOSED)으로 닫아 더 이상 조회하지 않고 새 승인도 보내지 않는다. 이후 도착한 승인 사실(PaymentApproved)은 이미 보상 중이면 기존 보상에 연결하고, 보상 없이 닫힌 주문이면 주문을 복구하지 않고 LATE_APPROVAL RefundRequested를 기록한다. Payment 실패를 확정할 수 없는 조회 상태는 실패로 추정하지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |
| X-Idempotency-Key | header | 필수 | string | 회원별 요청 식별자. 동일 키·입력 재전송은 카트 변경·삭제 뒤에도 기존 결과로 연결한다. 다른 입력은 409이며 재전송 HTTP 상태는 각 API의 응답 정의를 따른다. |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| paymentKey | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 200} |
| pgOrderId | string | 필수 |  | {&quot;minLength&quot;: 1, &quot;maxLength&quot;: 64} |
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 현재 완료·실패·종료 상태 또는 승인 거절로 결제 대기(PENDING·DECLINED)로 돌아간 상태. orderStatus와 refundStatus를 확인하며 HTTP 200 자체는 결제 성공을 뜻하지 않는다. |
| 202 | 승인 결과 미확정 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

#### 202 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| orderNumber | string | 필수 |  | — |
| orderStatus | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;PENDING&quot;, &quot;PROCESSING&quot;, &quot;PAID&quot;, &quot;FAILED&quot;, &quot;EXPIRED&quot;, &quot;CANCELLED&quot;, &quot;REFUNDED&quot;, &quot;PARTIALLY_REFUNDED&quot;, &quot;CANCEL_PENDING&quot;, &quot;COMPENSATION_PENDING&quot;&#93;} |
| paymentId | &#91;&#x27;integer&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| paymentStatus | string | 필수 | PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED 등. 주문 상태와 구분한다. | — |
| pgOrderId | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | — |
| pgProvider | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며 pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을 그대로 전달하며 모르는 값은 계약 위반으로 거부한다. | {&quot;enum&quot;: &#91;null, &quot;TOSS&quot;, &quot;MOCK_2&quot;&#93;} |
| amount | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| expiresAt | string | 필수 | 변경하지 않는 PENDING 생성 기한 | {&quot;format&quot;: &quot;date-time&quot;} |
| processingExpiresAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로 연장하지 않는다. | {&quot;format&quot;: &quot;date-time&quot;} |
| refundStatus | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 | 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다. | {&quot;enum&quot;: &#91;null, &quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;&#93;} |
| compensation | &#91;&#x27;object&#x27;, &#x27;null&#x27;&#93; | 선택 | 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과 대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를 함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을 유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로 확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의 LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은 버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다. | — |
| compensation.requestId | string | 필수 |  | {&quot;pattern&quot;: &quot;^&#91;A-Za-z0-9_-&#93;{1,64}$&quot;} |
| compensation.status | string | 필수 |  | {&quot;enum&quot;: &#91;&quot;REQUESTED&quot;, &quot;UNKNOWN&quot;, &quot;COMPLETED&quot;, &quot;FAILED&quot;&#93;} |
| compensation.outcome | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;enum&quot;: &#91;null, &quot;UNKNOWN&quot;, &quot;SUCCEEDED&quot;, &quot;FAILED&quot;, &quot;NO_CHARGE&quot;&#93;} |
| compensation.completedAt | &#91;&#x27;string&#x27;, &#x27;null&#x27;&#93; | 필수 |  | {&quot;format&quot;: &quot;date-time&quot;} |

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
tags:
- Orders
operationId: approveRelayPayment
summary: 인증 완료 후 승인 실행 접수
description: JWT 구매자와 저장 금액·현재 결제창을 확인한다. 유효 PENDING을 PROCESSING으로 바꾸며 이 시도의 접수+600초
  처리 기한과 승인 HTTP 전달 원문을 같은 Core 트랜잭션에 저장한다. 같은 키·원문은 같은 시도이며 기한을 연장하지 않는다. 202와 UNKNOWN은
  실패가 아니고 처리 기한까지 PROCESSING을 유지한다. 처리 기한에 닿으면 시스템 보상 intent·fence·공통 환불 Outbox를 저장하고
  예약을 해제한다. 승인 거절이면 200으로 orderStatus PENDING·paymentStatus DECLINED·pgOrderId null을
  돌려주고 예약을 유지한다. 202 뒤 거절과 Payment 503 PG_UNAVAILABLE은 처음에 202 PROCESSING이고, 1초 폴링
  뒤 GET이 같은 모양을 보여 준다. Payment 503은 Payment가 결제창(pgOrderId)을 비운 경우라 다음 전달에서 결제창이 바뀐
  것을 보고 거절과 같이 결제 대기(PENDING·DECLINED, pgOrderId·pgProvider null)로 되돌린다. 결제창을 다시 열면
  Payment가 PG 호출 기록 판정에 따라 PG를 다시 고르거나 기존 PG를 유지한다. 재결제는 새 결제창을 열고 새 X-Idempotency-Key로
  요청한다. 거절된 시도의 키를 다른 본문으로 보내면 409(거절된 승인 시도의 키)다. 보상 fence 뒤 신규 승인·재전달을 차단하며 늦은 승인
  사실은 기존 보상에 연결한다. 처리 기한에 닿아 보상 대기가 되면 이 시도의 승인 전달을 TIMEOUT(ORDER_CLOSED)으로 닫아 더 이상
  조회하지 않고 새 승인도 보내지 않는다. 이후 도착한 승인 사실(PaymentApproved)은 이미 보상 중이면 기존 보상에 연결하고, 보상
  없이 닫힌 주문이면 주문을 복구하지 않고 LATE_APPROVAL RefundRequested를 기록한다. Payment 실패를 확정할 수 없는
  조회 상태는 실패로 추정하지 않는다.
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
- $ref: '#/components/parameters/RequiredIdempotencyKey'
requestBody:
  required: true
  content:
    application/json:
      schema:
        type: object
        required:
        - paymentKey
        - pgOrderId
        - amount
        properties:
          paymentKey:
            type: string
            minLength: 1
            maxLength: 200
          pgOrderId:
            type: string
            minLength: 1
            maxLength: 64
          amount:
            type: integer
            format: int64
            minimum: 1
responses:
  '200':
    description: 현재 완료·실패·종료 상태 또는 승인 거절로 결제 대기(PENDING·DECLINED)로 돌아간 상태. orderStatus와
      refundStatus를 확인하며 HTTP 200 자체는 결제 성공을 뜻하지 않는다.
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayPaymentState'
  '202':
    description: 승인 결과 미확정
    headers:
      Location:
        schema:
          type: string
        description: 본인 주문 상태 조회 경로
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/RelayPaymentState'
  '400':
    $ref: '#/components/responses/BadRequest'
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## POST /v1/order-sheets/{number}/cancel

결제 준비 전후 PENDING 주문 취소

준비된 paymentId가 있어도 아직 PENDING이면 취소·선점해제한다. PROCESSING은 즉시 취소하지 않는다. Payment에 주문 종료 API나 취소 이벤트를 보내지 않는다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Orders

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| number | path | 필수 | string |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 취소 또는 이미 취소된 상태 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 중복·상태·동시 수정·멱등키 입력 충돌 |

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
tags:
- Orders
operationId: cancelRelayOrderSheet
summary: 결제 준비 전후 PENDING 주문 취소
description: 준비된 paymentId가 있어도 아직 PENDING이면 취소·선점해제한다. PROCESSING은 즉시 취소하지 않는다. Payment에
  주문 종료 API나 취소 이벤트를 보내지 않는다.
x-required-roles:
- USER
- SELLER
parameters:
- name: number
  in: path
  required: true
  schema:
    type: string
responses:
  '204':
    description: 취소 또는 이미 취소된 상태
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
  '404':
    $ref: '#/components/responses/NotFound'
  '409':
    $ref: '#/components/responses/Conflict'
경로 공통 선언: {}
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
  schemas:
    OrderCheckout:
      type: object
      required:
      - productId
      - salesId
      - skuId
      - productName
      - unitPrice
      - quantity
      - totalAmount
      - available
      - salesStatus
      - orderable
      - reason
      - discountAmount
      - payableAmount
      properties:
        productId:
          type: integer
          format: int64
          minimum: 1
        salesId:
          type: integer
          format: int64
          minimum: 1
          description: 기존 호환 이름. 신규 호출자는 명시적 skuId 사용
        skuId:
          type: integer
          format: int64
          minimum: 1
          description: 단일 SKU 실제 조회 결과. productId/과거 Sales ID에서 추정하지 않음
        productName:
          type: string
        unitPrice:
          type: integer
          format: int64
          minimum: 1
        quantity:
          type: integer
          format: int32
          minimum: 1
          maximum: 2147483647
        totalAmount:
          type: integer
          format: int64
          minimum: 1
        available:
          type: integer
          format: int64
          minimum: 0
        salesStatus:
          $ref: '#/components/schemas/SalesStatus'
        orderable:
          type: boolean
        reason:
          type:
          - string
          - 'null'
          enum:
          - NOT_ON_SALE
          - SOLD_OUT
          - EXCEEDS_STOCK
          - null
        couponId:
          type:
          - string
          - 'null'
          maxLength: 64
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        payableAmount:
          type: integer
          format: int64
          minimum: 0
    SalesStatus:
      type: string
      enum:
      - READY
      - ON_SALE
      - SOLD_OUT
      - PRIVATE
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
    CreateOrderRequest:
      type: object
      required:
      - productId
      - quantity
      - buyerName
      - buyerPhone
      properties:
        productId:
          type: integer
          format: int64
          minimum: 1
        quantity:
          type: integer
          format: int32
          minimum: 1
          maximum: 2147483647
        buyerName:
          type: string
          minLength: 1
          maxLength: 64
        buyerPhone:
          type: string
          pattern: ^[0-9-]{9,32}$
          writeOnly: true
        expectedTotalAmount:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
        couponId:
          type:
          - string
          - 'null'
          maxLength: 64
      description: 소유자는 JWT sub이다. 비회원 조회 비밀번호는 지원하지 않는다. expectedTotalAmount는 직접
        주문에서 선택이며 할인 전 금액을 보내면 최신 상품 합계와 일치해야 한다. couponId는 선택이며 같은 멱등키 재요청에서 쿠폰 ID가
        달라지면 409다.
    Order:
      type: object
      required:
      - orderNumber
      - productName
      - quantity
      - unitPrice
      - totalAmount
      - discountAmount
      - payableAmount
      - status
      - buyerName
      - createdAt
      - expiresAt
      - cancelledAt
      - groupNumber
      properties:
        orderNumber:
          type: string
        groupNumber:
          type:
          - string
          - 'null'
          description: 연결된 결제 묶음 번호. 기존 그룹 없는 주문은 null.
        productName:
          type: string
        quantity:
          type: integer
          format: int32
          minimum: 1
          maximum: 2147483647
        unitPrice:
          type: integer
          format: int64
          minimum: 1
        totalAmount:
          type: integer
          format: int64
          minimum: 1
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        payableAmount:
          type: integer
          format: int64
          minimum: 0
        status:
          type: string
          enum:
          - PENDING_PAYMENT
          - PAYMENT_CONFIRMING
          - PAID
          - FAILED
          - CANCELLED
          - EXPIRED
          - REFUNDED
          - PARTIALLY_REFUNDED
          - CANCEL_PENDING
          - COMPENSATION_PENDING
        buyerName:
          type: string
        createdAt:
          type: string
          format: date-time
        expiresAt:
          type:
          - string
          - 'null'
          format: date-time
        cancelledAt:
          type:
          - string
          - 'null'
          format: date-time
        salesInfoId:
          anyOf:
          - type: integer
            format: int64
            minimum: 1
          - type: 'null'
          description: 기존 Sales 식별자 보존. 별도 Sales가 없는 신규 SKU 항목은 null이며 내부 주문서 도메인의
            skuId를 사용한다.
    OrderHistory:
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
          format: int64
          minimum: 0
        size:
          type: integer
          minimum: 1
          maximum: 100
        totalElements:
          type: integer
          format: int64
          minimum: 0
        totalPages:
          type: integer
          format: int64
          minimum: 0
    PaymentGroup:
      type: object
      required:
      - groupNumber
      - status
      - totalAmount
      - discountAmount
      - payableAmount
      - couponId
      - expiresAt
      - processingExpiresAt
      - orders
      - paymentId
      properties:
        groupNumber:
          type: string
        status:
          type: string
          enum:
          - PENDING_PAYMENT
          - PAYMENT_CONFIRMING
          - PAID
          - FAILED
          - CANCELLED
          - EXPIRED
          - REFUNDED
          - PARTIALLY_REFUNDED
          - CANCEL_PENDING
          - COMPENSATION_PENDING
        totalAmount:
          type: integer
          format: int64
          minimum: 1
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        payableAmount:
          type: integer
          format: int64
          minimum: 0
        couponId:
          type:
          - string
          - 'null'
          maxLength: 64
        expiresAt:
          type: string
          format: date-time
        processingExpiresAt:
          type:
          - string
          - 'null'
          format: date-time
          description: 승인 시도 접수+600초. 같은 시도의 재전송으로 연장하지 않는다. 준비 단계·거절로 PENDING에 돌아온
            동안·V105 이전 확인중 주문은 null.
        orders:
          type: array
          minItems: 1
          maxItems: 100
          items:
            $ref: '#/components/schemas/Order'
        paymentId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
      description: 기존 productId API는 SKU가 하나인 상품만 지원한다. Sales 이력 없는 신규 SKU도 지원하며 SKU가
        없으면404, 여러 개면409이고 신규 SKU 공개 주문은 후속이다. Cart 옵션 SKU를 임의 기본 SKU로 바꾸지 않는다. 이미
        생성된 버전0은 원래 가격과 TTL로 완료·해제한다.  totalAmount는 할인 전 주문 원금 합계, discountAmount는
        할인 합계, payableAmount는 결제 실부담액이다. 결제 시작 전 paymentId는 null. 0원 묶음의 결제 시작과 policy0
        환불 경로는 삭제됐다(#390. 새 주문서는 실결제액이 양수여야 하고, policy0 환불은 409). legacy 실행은 processingExpiresAt
        기한에 만료하고 선점을 해제한다(새 주문서는 처리 기한에 COMPENSATION_PENDING으로 바꾼다). V105 이전 확인중 주문은
        기한을 임의 역산하지 않아 processingExpiresAt이 null이다.
    RefundableTarget:
      type: object
      required:
      - orderId
      - cartItemId
      - productName
      - quantity
      - refundAmount
      - refundable
      - unavailableReason
      - unitPrice
      - succeededQuantity
      - heldQuantity
      - refundableQuantity
      - remainingRefundableAmount
      properties:
        orderId:
          type: integer
          format: int64
        cartItemId:
          type:
          - integer
          - 'null'
          format: int64
        productName:
          type: string
        quantity:
          type: integer
          minimum: 1
        refundAmount:
          type: integer
          format: int64
          minimum: 0
          description: 현재 환불 가능한 할인 반영 금액. 항목 실결제액에서 성공·처리 중·미확정 금액을 뺀 값이며 remainingRefundableAmount와
            같다
        unitPrice:
          type: integer
          format: int64
          minimum: 0
        succeededQuantity:
          type: integer
          minimum: 0
        heldQuantity:
          type: integer
          minimum: 0
        refundableQuantity:
          type: integer
          minimum: 0
        remainingRefundableAmount:
          type: integer
          format: int64
          minimum: 0
        refundable:
          type: boolean
        unavailableReason:
          type:
          - string
          - 'null'
          enum:
          - null
          - PAYMENT_NOT_COMPLETED
          - REFUND_WINDOW_EXPIRED
          - ALREADY_REQUESTED
          - CART_ITEM_UNAVAILABLE
          - CART_ITEM_AMBIGUOUS
          - SYSTEM_COMPENSATION
          - LEGACY_REFUND_UNAVAILABLE
          description: 선택 가능하면 null. ALREADY_REQUESTED는 처리 중·결과 확인 중·완료 대상을 포함한다.
    RefundRequest:
      type: object
      additionalProperties: false
      oneOf:
      - required:
        - items
      - required:
        - cartItemIds
      properties:
        items:
          type: array
          minItems: 1
          maxItems: 100
          description: orderId 중복 금지. quantity 생략은 최초 접수 시점의 잔여 전량이다.
          items:
            type: object
            additionalProperties: false
            required:
            - orderId
            properties:
              orderId:
                type: integer
                format: int64
                minimum: 1
              quantity:
                type: integer
                format: int32
                minimum: 1
                maximum: 2147483647
        cartItemIds:
          type: array
          minItems: 1
          maxItems: 100
          uniqueItems: true
          items:
            type: integer
            format: int64
            minimum: 1
          description: 저장 출처와 유일하게 연결된 주문의 잔여 전량
        expectedAmount:
          type: integer
          format: int64
          minimum: 0
          description: 서버 계산 총액 대조용이며 금액 원본이 아님
    RefundViewEnvelope:
      type: object
      required:
      - success
      - data
      - error
      properties:
        success:
          const: true
        data:
          $ref: '#/components/schemas/RefundView'
        error:
          type: 'null'
    RefundView:
      type: object
      required:
      - id
      - refundRequestId
      - paymentGroupNumber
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
        refundRequestId:
          type:
          - string
          - 'null'
          pattern: ^[A-Za-z0-9_-]{1,64}$
          description: 신규 Kafka 고정 요청 ID. 현재 생성은 UUID이며 계약상 영숫자·밑줄·하이픈1~64자를 허용한다.
            legacy는 null
        paymentGroupNumber:
          type: string
        refundAmount:
          type: integer
          format: int64
          minimum: 0
        cumulativeRefundAmount:
          type: integer
          format: int64
          minimum: 0
          description: 결제 묶음에서 SUCCESS 확정된 환불 요청의 누적 금액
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
    RelayOrderRequest:
      type: object
      required:
      - buyerName
      - buyerPhone
      - expectedAmount
      oneOf:
      - required:
        - items
        properties:
          items:
            type: array
            minItems: 1
      - required:
        - cartItems
        properties:
          cartItems:
            type: array
            minItems: 1
      properties:
        items:
          type:
          - array
          - 'null'
          items:
            type: object
            required:
            - skuId
            - quantity
            properties:
              skuId:
                type: integer
                format: int64
                minimum: 1
              quantity:
                type: integer
                minimum: 1
        cartItems:
          type:
          - array
          - 'null'
          maxItems: 100
          items:
            $ref: '#/components/schemas/CartSelection'
        buyerName:
          type: string
          minLength: 1
          maxLength: 64
        buyerPhone:
          type: string
          minLength: 1
          maxLength: 32
        expectedAmount:
          type: integer
          format: int64
          minimum: 1
          description: 쿠폰 적용 후 예상 실결제액
        couponId:
          type:
          - string
          - 'null'
          maxLength: 64
        couponSkuId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
          description: 쿠폰을 선택한 경우 적용할 주문 항목의 SKU
    CartSelection:
      type: object
      required:
      - itemId
      - version
      properties:
        itemId:
          type: integer
          format: int64
          minimum: 1
        version:
          type: integer
          format: int64
          minimum: 0
    RelayOrderView:
      type: object
      required:
      - order
      - payment
      properties:
        order:
          $ref: '#/components/schemas/RelayOrderSheet'
        payment:
          $ref: '#/components/schemas/RelayPaymentState'
    RelayOrderSheet:
      type: object
      required:
      - orderNumber
      - status
      - failureReason
      - totalAmount
      - discountAmount
      - payableAmount
      - createdAt
      - expiresAt
      - processingExpiresAt
      - paymentId
      - couponId
      - couponOrderItemId
      - items
      properties:
        orderNumber:
          type: string
        status:
          type: string
          enum:
          - PENDING
          - PROCESSING
          - PAID
          - FAILED
          - EXPIRED
          - CANCELLED
          - REFUNDED
          - PARTIALLY_REFUNDED
          - CANCEL_PENDING
          - COMPENSATION_PENDING
        failureReason:
          type:
          - string
          - 'null'
        totalAmount:
          type: integer
          format: int64
          minimum: 1
        discountAmount:
          type: integer
          format: int64
          minimum: 0
        payableAmount:
          type: integer
          format: int64
          minimum: 1
        createdAt:
          type: string
          format: date-time
          description: 주문서를 만든 시각(UTC)
        expiresAt:
          type: string
          format: date-time
        processingExpiresAt:
          type:
          - string
          - 'null'
          format: date-time
        paymentId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
        couponId:
          type:
          - string
          - 'null'
        couponOrderItemId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
        items:
          type: array
          minItems: 1
          items:
            type: object
            required:
            - orderItemId
            - skuId
            - productId
            - productName
            - sellerId
            - mainImageUrl
            - selectedOptions
            - quantity
            - unitPrice
            - totalAmount
            - discountAmount
            - payableAmount
            - sourceCartItemId
            - sourceCartVersion
            - status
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
              productName:
                type: string
              sellerId:
                type: string
                format: uuid
              mainImageUrl:
                type:
                - string
                - 'null'
              selectedOptions:
                type:
                - string
                - 'null'
              quantity:
                type: integer
                minimum: 1
              unitPrice:
                type: integer
                format: int64
                minimum: 0
              totalAmount:
                type: integer
                format: int64
                minimum: 0
              discountAmount:
                type: integer
                format: int64
                minimum: 0
              payableAmount:
                type: integer
                format: int64
                minimum: 0
              sourceCartItemId:
                type:
                - integer
                - 'null'
                format: int64
                minimum: 1
              sourceCartVersion:
                type:
                - integer
                - 'null'
                format: int64
                minimum: 0
              status:
                type: string
                enum:
                - PENDING_PAYMENT
                - PAYMENT_CONFIRMING
                - PAID
                - CANCEL_PENDING
                - PARTIALLY_REFUNDED
                - REFUNDED
                - FAILED
                - EXPIRED
                - CANCELLED
                - COMPENSATION_PENDING
    RelayPaymentState:
      type: object
      required:
      - orderNumber
      - orderStatus
      - paymentId
      - paymentStatus
      - pgOrderId
      - pgProvider
      - amount
      - expiresAt
      - processingExpiresAt
      - refundStatus
      properties:
        orderNumber:
          type: string
        orderStatus:
          type: string
          enum:
          - PENDING
          - PROCESSING
          - PAID
          - FAILED
          - EXPIRED
          - CANCELLED
          - REFUNDED
          - PARTIALLY_REFUNDED
          - CANCEL_PENDING
          - COMPENSATION_PENDING
        paymentId:
          type:
          - integer
          - 'null'
          format: int64
          minimum: 1
        paymentStatus:
          type: string
          description: PREPARING·PREPARATION_FAILED 또는 Payment에서 마지막으로 확인한 CREATED·APPROVING·PENDING·UNKNOWN·APPROVED·DECLINED
            등. 주문 상태와 구분한다.
        pgOrderId:
          type:
          - string
          - 'null'
        pgProvider:
          type:
          - string
          - 'null'
          enum:
          - null
          - TOSS
          - MOCK_2
          description: Payment가 이 결제창에 고른 PG. 프론트는 이 PG의 결제창을 연다. pgOrderId와 함께 저장·변경·비움되며
            pgOrderId가 null이면(준비 전·승인 거절 뒤) null이다. Core는 PG를 고르지 않고 Payment 응답 값을
            그대로 전달하며 모르는 값은 계약 위반으로 거부한다.
        amount:
          type: integer
          format: int64
          minimum: 1
        expiresAt:
          type: string
          format: date-time
          description: 변경하지 않는 PENDING 생성 기한
        processingExpiresAt:
          type:
          - string
          - 'null'
          format: date-time
          description: 승인 시도 접수+600초. 준비 단계와 거절로 PENDING에 돌아온 동안은 null이며 같은 시도의 재요청으로
            연장하지 않는다.
        refundStatus:
          type:
          - string
          - 'null'
          enum:
          - null
          - REQUESTED
          - UNKNOWN
          - COMPLETED
          - SUCCEEDED
          - FAILED
          description: 시스템 보상 상태. 구 late 승인 이력 SUCCEEDED는 호환 보존한다.
        compensation:
          type:
          - object
          - 'null'
          description: 시스템 보상은 사용자 환불 예약과 별도다. 주문 상태 CANCEL_PENDING은 이전 정책 데이터의 결과
            대기에만 남는다. 승인 시도의 600초 처리 기한에 닿을 때만 COMPENSATION_PENDING과 보상 요청(UUID)·Outbox를
            함께 저장하고 같은 트랜잭션에서 재고·쿠폰 예약을 한 번 해제한다. 명시적 UNKNOWN·통신 오류·정상202는 기한까지 PROCESSING을
            유지한다. REQUESTED/UNKNOWN/FAILED는 보상대기를 유지하고 검증된 SUCCEEDED/NO_CHARGE에서 CANCELLED로
            확정하며, 전환 때 해제하지 못한 예약만 이때 해제한다. 보상 없이 닫힌 주문(EXPIRED·CANCELLED·FAILED)의
            LATE_APPROVAL 보상은 결과가 와도 주문 상태와 예약을 바꾸지 않는다. FAILED 뒤에도 같은 요청·실행의 더 높은
            버전 완료 결과는 재검증한다. 이미 종료한 과거 주문은 유지한다.
          required:
          - requestId
          - status
          - outcome
          - completedAt
          properties:
            requestId:
              type: string
              pattern: ^[A-Za-z0-9_-]{1,64}$
            status:
              type: string
              enum:
              - REQUESTED
              - UNKNOWN
              - COMPLETED
              - FAILED
            outcome:
              type:
              - string
              - 'null'
              enum:
              - null
              - UNKNOWN
              - SUCCEEDED
              - FAILED
              - NO_CHARGE
            completedAt:
              type:
              - string
              - 'null'
              format: date-time
    RelayOrderSheetPage:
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
            $ref: '#/components/schemas/RelayOrderView'
        page:
          type: integer
          minimum: 0
        size:
          type: integer
          minimum: 1
          maximum: 100
        totalElements:
          type: integer
          format: int64
          minimum: 0
        totalPages:
          type: integer
          minimum: 0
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
    Conflict:
      description: 중복·상태·동시 수정·멱등키 입력 충돌
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            conflict:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 요청이 현재 상태와 충돌합니다.
                  requestId: request-001
            insufficientStock:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 재고가 부족합니다.
                  requestId: request-001
            amountChanged:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 주문 금액이 변경되었습니다.
                  requestId: request-001
            duplicateCartItem:
              value:
                success: false
                data: null
                error:
                  code: CONFLICT
                  message: 이미 장바구니에 있는 상품입니다. 수량을 변경해 주세요.
                  requestId: request-001
    ShoppingUnavailable:
      description: Shopping HTTP 오류·타임아웃·응답 계약 위반은 SHOPPING_UNAVAILABLE. Member 세션
        인증 상태 확인 장애는 SERVICE_UNAVAILABLE. 확인된 상품 미존재 404와 구분한다.
      content:
        application/json:
          schema:
            $ref: '#/components/schemas/ErrorEnvelope'
          examples:
            shoppingUnavailable:
              value:
                success: false
                data: null
                error:
                  code: SHOPPING_UNAVAILABLE
                  message: 상품 정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.
                  requestId: request-001
            authUnavailable:
              value:
                success: false
                data: null
                error:
                  code: SERVICE_UNAVAILABLE
                  message: 인증 상태를 확인할 수 없습니다.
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
  parameters:
    OptionalIdempotencyKey:
      name: X-Idempotency-Key
      in: header
      required: false
      schema:
        type: string
        minLength: 1
        maxLength: 64
      description: 회원별 멱등키. 공백만 허용하지 않으며 동일 키의 입력 변경은 409.
    OrderNumber:
      name: orderNumber
      in: path
      required: true
      schema:
        type: string
    GroupNumber:
      name: number
      in: path
      required: true
      schema:
        type: string
      description: 본인 결제 묶음 번호
    RequiredRefundIdempotencyKey:
      name: Idempotency-Key
      in: header
      required: true
      schema:
        type: string
        minLength: 1
        maxLength: 64
      description: 환불 요청 멱등 키. 회원별 같은 입력은 기존 요청을 반환하며 다른 결제 묶음/장바구니 ID 입력은 409.
    RefundId:
      name: id
      in: path
      required: true
      schema:
        type: integer
        format: int64
        minimum: 1
    RequiredIdempotencyKey:
      name: X-Idempotency-Key
      in: header
      required: true
      schema:
        type: string
        minLength: 1
        maxLength: 64
      description: 회원별 요청 식별자. 동일 키·입력 재전송은 카트 변경·삭제 뒤에도 기존 결과로 연결한다. 다른 입력은 409이며
        재전송 HTTP 상태는 각 API의 응답 정의를 따른다.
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

입력 SHA-256: `fb3ea38c06ffd951c9e4ad03f72baaf2a296a7803f2bdc7f96ab2969ea91e4e2`
