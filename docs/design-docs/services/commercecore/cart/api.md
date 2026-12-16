# CommerceCore Service API / cart

<!-- generated: OpenAPI -->

[계약 YAML](../../../../../contracts/api/commercecore-service.yaml) · OpenAPI 3.1.0 · 계약 2.0.0

계약에 선언된 API입니다. 실제 응답·인증·외부 서비스 실행 결과는 워크로그에서 확인합니다.

cart 모듈에 속한 API를 분리해 표시합니다. 전체 계약의 공통 설명은 계약 YAML에서 확인합니다.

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

## GET /v1/cart/items

장바구니 조회

최근 담은 상품부터 반환한다. 가격과 재고는 현재 값이며 담아도 재고를 선점하지 않는다.
Catalog에서 상품 정보를 조회하지 못하면 장바구니를 보여주지 않고 503을 반환한다. 담은 상품은 그대로 남는다.
주문할 때는 product.version을 POST /v1/orders의 productVersion으로 보내고 cartOrder를 true로 지정한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Cart

### 응답

| 상태 코드 | 설명 |
|---|---|
| 200 | 성공 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 503 | 회원 로그인 상태 또는 상품 정보를 확인할 수 없음 |

#### 200 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.items | array | 필수 |  | — |
| data.items&#91;&#93;.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.productId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.unitPrice | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.items&#91;&#93;.available | integer | 필수 | 현재 주문할 수 있는 재고 | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 0} |
| data.items&#91;&#93;.status | string | 필수 | OUT_OF_STOCK은 재고가 담은 수량보다 적은 상태, NOT_ORDERABLE은 숨김·삭제·판매 종료 상태다. 표시용이며 주문할 때 다시 확인한다. | {&quot;enum&quot;: &#91;&quot;ORDERABLE&quot;, &quot;OUT_OF_STOCK&quot;, &quot;NOT_ORDERABLE&quot;&#93;} |
| data.items&#91;&#93;.product | oneOf | 필수 | Catalog에 없는 SKU일 때만 null이며 이때 status는 NOT_ORDERABLE이다. | — |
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
- Cart
operationId: listMyCart
summary: 장바구니 조회
description: '최근 담은 상품부터 반환한다. 가격과 재고는 현재 값이며 담아도 재고를 선점하지 않는다.

  Catalog에서 상품 정보를 조회하지 못하면 장바구니를 보여주지 않고 503을 반환한다. 담은 상품은 그대로 남는다.

  주문할 때는 product.version을 POST /v1/orders의 productVersion으로 보내고 cartOrder를 true로 지정한다.'
x-required-roles:
- USER
- SELLER
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/CartEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                items:
                - skuId: 101
                  productId: 8
                  quantity: 2
                  unitPrice: 10000
                  available: 5
                  status: ORDERABLE
                  product:
                    version: 3
                    name: 반팔 티셔츠
                    imageUrl: https://cdn.example.com/shirt.png
                    options:
                    - type: COLOR
                      value: 흰색
              error: null
  '401':
    $ref: '#/components/responses/Unauthorized'
  '403':
    $ref: '#/components/responses/Forbidden'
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

## POST /v1/cart/items

장바구니 담기

이미 담은 SKU면 ALREADY_IN_CART로 거절하고 기존 수량을 유지한다. 수량은 PATCH로 바꾼다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Cart

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 201 | 담음 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 409 | 이미 담은 SKU |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

#### 201 · application/json

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| success | boolean | 필수 |  | — |
| data | object | 필수 |  | — |
| data.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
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
- Cart
operationId: addMyCartItem
summary: 장바구니 담기
description: 이미 담은 SKU면 ALREADY_IN_CART로 거절하고 기존 수량을 유지한다. 수량은 PATCH로 바꾼다.
x-required-roles:
- USER
- SELLER
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/AddCartItemRequest'
      examples:
        request:
          value:
            skuId: 101
            quantity: 2
responses:
  '201':
    description: 담음
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/CartItemEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                skuId: 101
                quantity: 2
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
    description: 이미 담은 SKU
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/ErrorEnvelope'
        examples:
          ALREADY_IN_CART:
            value:
              success: false
              data: null
              error:
                code: ALREADY_IN_CART
                message: 이미 장바구니에 담은 상품입니다.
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
경로 공통 선언: {}
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## PATCH /v1/cart/items/{skuId}

장바구니 수량 변경

quantity는 바꾼 뒤의 수량이다. 재고보다 많아도 저장하며 조회할 때 OUT_OF_STOCK으로 표시한다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Cart

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| skuId | path | 필수 | integer |  |

### 요청 본문

본문: 필수

**application/json**

| 필드 | 타입 | 필수 | 설명 | 제약 |
|---|---|---|---|---|
| quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1, &quot;maximum&quot;: 2147483647} |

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
| data.skuId | integer | 필수 |  | {&quot;format&quot;: &quot;int64&quot;, &quot;minimum&quot;: 1} |
| data.quantity | integer | 필수 |  | {&quot;format&quot;: &quot;int32&quot;, &quot;minimum&quot;: 1} |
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
- Cart
operationId: updateMyCartQuantity
summary: 장바구니 수량 변경
description: quantity는 바꾼 뒤의 수량이다. 재고보다 많아도 저장하며 조회할 때 OUT_OF_STOCK으로 표시한다.
x-required-roles:
- USER
- SELLER
requestBody:
  required: true
  content:
    application/json:
      schema:
        $ref: '#/components/schemas/QuantityRequest'
      examples:
        request:
          value:
            quantity: 3
responses:
  '200':
    description: 성공
    content:
      application/json:
        schema:
          $ref: '#/components/schemas/CartItemEnvelope'
        examples:
          success:
            value:
              success: true
              data:
                skuId: 101
                quantity: 3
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
  - name: skuId
    in: path
    required: true
    schema:
      type: integer
      format: int64
      minimum: 1
적용 서버:
- url: http://localhost:8083
  description: CommerceCore 서비스 로컬 직접 호출
- url: http://dev-commercecore-service:8080
  description: dev 네임스페이스 내부 Service 주소
```

## DELETE /v1/cart/items/{skuId}

장바구니 상품 삭제

장바구니에 없는 SKU면 404다.

**인증:** `[{"BearerAuth": []}]`
**태그:** Cart

### 요청 파라미터

| 이름 | 위치 | 필수 | 타입 | 설명 |
|---|---|---|---|---|
| skuId | path | 필수 | integer |  |

### 응답

| 상태 코드 | 설명 |
|---|---|
| 204 | 삭제함. 응답 본문 없음 |
| 400 | 요청 값·형식 또는 금액 범위 오류 |
| 401 | 인증 누락·위조·만료 토큰. 사용자 JWT와 서비스 토큰은 대체되지 않는다. |
| 403 | 검증된 주체의 권한 부족 또는 비활성 개발 API |
| 404 | 대상이 없거나 다른 회원 소유. SELLER도 동일한 본인 조건 적용. |
| 503 | 회원 로그인 상태를 확인할 수 없음 |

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
- Cart
operationId: deleteMyCartItem
summary: 장바구니 상품 삭제
description: 장바구니에 없는 SKU면 404다.
x-required-roles:
- USER
- SELLER
responses:
  '204':
    description: 삭제함. 응답 본문 없음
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
  - name: skuId
    in: path
    required: true
    schema:
      type: integer
      format: int64
      minimum: 1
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
    CartEnvelope:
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
          $ref: '#/components/schemas/Cart'
        error:
          type: 'null'
    Cart:
      type: object
      required:
      - items
      properties:
        items:
          type: array
          items:
            $ref: '#/components/schemas/CartItemDetail'
    CartItemDetail:
      type: object
      required:
      - skuId
      - productId
      - quantity
      - unitPrice
      - available
      - status
      - product
      properties:
        skuId:
          type: integer
          format: int64
          minimum: 1
        productId:
          type: integer
          format: int64
          minimum: 1
        quantity:
          type: integer
          format: int32
          minimum: 1
        unitPrice:
          type: integer
          format: int64
          minimum: 1
        available:
          type: integer
          format: int32
          minimum: 0
          description: 현재 주문할 수 있는 재고
        status:
          type: string
          enum:
          - ORDERABLE
          - OUT_OF_STOCK
          - NOT_ORDERABLE
          description: OUT_OF_STOCK은 재고가 담은 수량보다 적은 상태, NOT_ORDERABLE은 숨김·삭제·판매 종료
            상태다. 표시용이며 주문할 때 다시 확인한다.
        product:
          description: Catalog에 없는 SKU일 때만 null이며 이때 status는 NOT_ORDERABLE이다.
          oneOf:
          - $ref: '#/components/schemas/CartProduct'
          - type: 'null'
    CartProduct:
      type: object
      required:
      - version
      - name
      - imageUrl
      - options
      properties:
        version:
          type: integer
          format: int32
          minimum: 1
          description: 현재 상품 버전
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
    AddCartItemRequest:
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
          format: int32
          minimum: 1
    CartItemEnvelope:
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
          $ref: '#/components/schemas/CartItem'
        error:
          type: 'null'
    CartItem:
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
          format: int32
          minimum: 1
    QuantityRequest:
      type: object
      required:
      - quantity
      properties:
        quantity:
          type: integer
          format: int32
          minimum: 1
          maximum: 2147483647
      description: 증감량이 아닌 최종 절대 수량.
  responses:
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

입력 SHA-256: `0551d6574f39e69c98974e52b92fc7c2d6e27de0441876d5ad5483f827738bf5`
