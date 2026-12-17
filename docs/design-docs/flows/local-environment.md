# 로컬 실행 환경

로컬 미들웨어의 실행 원본은 [Infra `local/`](https://github.com/2026-2-rising-sun/Infra/blob/main/local/README.md)이다. Backend는 서비스 앱·인증 도구·테스트를 제공한다. 앱 실행 명령은 [로컬 실행 안내](../../../scripts/local/README.md), 외부 테스트의 선택 조건은 [도구 안내](../../guides/tooling.md)에 있다.

## 연결 구조

| 사용 주체 | 연결 대상 | 연결 조건 |
|---|---|---|
| Backend 서비스 앱 | Infra PostgreSQL | localhost:5432, 서비스별 업무 DB |
| Backend 이벤트 생산자·소비자 | Infra Kafka | localhost:29092, 같은 브로커 사용 |
| Backend Docker 앱 5개 | Infra 미들웨어 | 기존 외부 네트워크에서 postgres:5432·kafka:9092 사용, 앱 공개 포트 8081~8083·8085·8086 |
| Payment local 앱 | Infra 가짜 토스 | localhost:59080, 실제 PG 호출 검증 아님 |
| Core Outbox | Infra Kafka | 로컬 프로필은 일반 relay가 SKU 가격·재고 이벤트까지 보낸다. CDC Connect와 함께 켜면 같은 이벤트가 두 번 전달된다 |
| Infra CDC Connect | Infra Kafka | 컨테이너 주소 kafka:9092 |
| PostgreSQL 회귀 테스트 | Infra PostgreSQL | 업무 DB와 다른 *_test DB 지정 |
| Redis 회귀 테스트 | Infra 테스트 Redis | localhost:56379, tests 프로필 |

Compose를 하나로 관리해도 서비스 DB는 `member`, `catalog`, `commercecore`, `payment`, `notification`으로 분리한다. PostgreSQL 인스턴스를 함께 사용하는 로컬 구성이 서비스 간 테이블 접근이나 교차 DB 조인을 허용하는 것은 아니다. 계정·비밀번호와 사용자 지정 포트는 Infra `local/.env`에 맞춰 앱 실행 환경에도 전달한다.

5개 앱은 [Docker 실행 안내](../../../scripts/local/DOCKER.md)대로 전체 또는 일부만 띄울 수 있다. Live는 범위에서 빠져 로컬 실행 구성에 없다. 기존 서비스별 Dockerfile과 Infra 외부 네트워크를 사용한다. 인증정보는 실행 시 서비스별로 전달하고 공개키는 JWT 검증 앱에, 개인키는 Member에만 읽기 전용으로 마운트한다. 상품 사진은 `catalog-images` 볼륨에 남는다. 같은 DB 또는 Kafka 소비자 그룹을 사용하는 호스트 앱과 동시에 실행하지 않는다. Payment는 Infra 가짜 토스에 연결하며 Catalog의 Elasticsearch·CDC는 기존 별도 준비 조건을 유지한다.

## 테스트 격리

테스트 DB 목록·초기화 스크립트와 테스트 Redis는 Infra가 관리한다. PostgreSQL 회귀는 테스트 전용 DB를 초기화할 수 있으므로 업무 DB 주소를 넘기지 않는다. 같은 DB를 쓰는 테스트 실행을 동시에 시작하지 않고, 병렬 작업에는 별도 테스트 DB를 지정한다.

Kafka 외부 회귀는 업무 토픽에 메시지를 보낼 수 있다. 공용 로컬 앱이 사용하는 브로커 대신 Infra 구성을 바탕으로 준비한 독립 project·브로커를 지정한다. [CDC 독립 검증](https://github.com/2026-2-rising-sun/Infra/blob/main/local/cdc/README.md)의 테스트용 DB와 fixture 브로커도 실제 서비스 종단 검증 환경과 구분한다. 환경변수로 테스트 주소를 지정한 사실만으로 실제 실행·전달 성공을 판단하지 않는다.
