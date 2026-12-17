# ShoppingLive

판매자가 올린 상품을 검색하고, 쿠폰을 적용해 주문·결제하고, 환불까지 받을 수 있는 커머스 서비스입니다.

[Frontend](https://github.com/2026-2-rising-sun/Frontend) · [Infra](https://github.com/2026-2-rising-sun/Infra) · [팀 문서](https://app.notion.com/p/3e9226545d1581989a9edefd9da775c4)

## 소개

판매자는 상품을 옵션별 가격·재고와 함께 등록하고 쿠폰을 발급할 수 있어요.
고객은 상품을 검색해 장바구니에 담고, 쿠폰을 적용해 토스페이먼츠로 결제할 수 있어요.
결제한 품목은 원하는 수량만큼 환불할 수 있어요.

## 아키텍처

![아키텍처](docs/assets/diagrams/svg/backend-detail.svg)

서비스마다 데이터베이스를 따로 두고, 조회는 HTTP로, 변경은 Kafka 이벤트로 주고받습니다.

- **Member**: 회원가입, 로그인, 세션
- **Catalog**: 상품 정보, 검색, 행동 기록
- **CommerceCore**: 가격·재고, 장바구니, 쿠폰, 주문, 환불 접수
- **Payment**: 결제·환불 실행, 원장
- **Notification**: 알림함

## 서비스 간 통신

![서비스 간 통신](docs/assets/diagrams/svg/communication-detail.svg)

## 핵심 흐름

### 상품 등록

![상품 등록과 가격·재고 반영](docs/assets/diagrams/svg/product-sku.svg)

가격·재고는 CommerceCore가 관리하고, Catalog는 이벤트로 받은 값을 화면에 보여줍니다.

### 주문·결제

![주문·결제 성공](docs/assets/diagrams/svg/order-payment-success.svg)

결제 결과를 모르면 실패로 단정하지 않고 다시 확인합니다. 5분이 지나도 모르면 주문을 만료하고 결제를 취소합니다.
[거절·만료](docs/assets/diagrams/svg/order-payment-decline.svg) · [결과 불명·보상](docs/assets/diagrams/svg/order-payment-unknown.svg)

### 환불

![환불 성공](docs/assets/diagrams/svg/refund-success.svg)

CommerceCore가 환불을 접수하고 Payment가 토스에서 취소합니다.
[실패·지연](docs/assets/diagrams/svg/refund-failure.svg)

> [`docs/assets/diagrams/html`](docs/assets/diagrams/html)의 HTML을 내려받아 열면 그림을 확대하고 노드를 눌러 세부 흐름을 볼 수 있어요.

## 기술 스택

![Java](https://img.shields.io/badge/Java_21-007396?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_3.5-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)
![JPA](https://img.shields.io/badge/Spring_Data_JPA-6DB33F?style=flat-square&logo=spring&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL_16-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-CC0200?style=flat-square&logo=flyway&logoColor=white)
![Kafka](https://img.shields.io/badge/Apache_Kafka-231F20?style=flat-square&logo=apachekafka&logoColor=white)
![Debezium](https://img.shields.io/badge/Debezium-91D443?style=flat-square&logoColor=white)
![Elasticsearch](https://img.shields.io/badge/Elasticsearch-005571?style=flat-square&logo=elasticsearch&logoColor=white)
![Resilience4j](https://img.shields.io/badge/Resilience4j-2E5C8A?style=flat-square&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-02303A?style=flat-square&logo=gradle&logoColor=white)
![JUnit5](https://img.shields.io/badge/JUnit_5-25A162?style=flat-square&logo=junit5&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white)

## 시작하기

미들웨어(PostgreSQL·Kafka·Elasticsearch)는 [Infra](https://github.com/2026-2-rising-sun/Infra)의 Docker Compose로 띄웁니다.

```sh
./gradlew bootJar
```

서비스 실행 방법과 인증 설정은 [로컬 실행 가이드](https://github.com/2026-2-rising-sun/Backend/blob/dev/scripts/local/README.md)를 참고하세요.

## 문서

- [API 계약](https://github.com/2026-2-rising-sun/Backend/tree/dev/contracts/api) · [이벤트 계약](https://github.com/2026-2-rising-sun/Backend/tree/dev/contracts/events)
- [아키텍처](https://github.com/2026-2-rising-sun/Backend/blob/dev/ARCHITECTURE.md) · [설계 문서](https://github.com/2026-2-rising-sun/Backend/blob/dev/docs/design-docs/README.md)
- [문서 지도](https://github.com/2026-2-rising-sun/Backend/blob/dev/docs/README.md)
