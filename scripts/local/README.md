# 서비스를 로컬에서 연결하기

로컬 미들웨어는 [Infra `local/docker-compose.yml`](https://github.com/2026-2-rising-sun/Infra/blob/main/local/README.md) 하나로 실행한다. Backend는 앱과 인증 도구만 제공한다. 서비스별 DB는 분리하고 PostgreSQL·Redis·Kafka 실행 설정과 DB 초기화는 Infra에서 관리한다. 테스트 DB·브로커 격리 조건은 [도구 안내](../../docs/guides/tooling.md#postgresqlredis-환경)를 먼저 확인한다. Docker로 띄운 앱과 같은 DB·Kafka 소비자 그룹을 쓰는 호스트 앱은 함께 실행하지 않는다.

Infra 저장소 루트에서 최초 한 번 `.env`를 만들고 비밀번호를 채운 뒤 실행한다. 기존 `.env`는 덮어쓰지 않는다.

```sh
cp local/.env.example local/.env
# local/.env의 POSTGRES_PASSWORD를 설정한다.
docker compose --env-file local/.env -f local/docker-compose.yml up -d --wait
```

기존 볼륨에 서비스·테스트 DB가 없다면 Infra README의 서비스별 DB 생성 절차를 따른다. DB를 추가하려고 볼륨을 지우지 않는다. 토픽 선언과 가짜 토스는 기본 스택에 포함되며 CDC Connect는 별도 `cdc` 프로필과 등록 절차가 필요하다.

### 이전 Core DB가 있을 때

재설계한 Core는 이전 Core와 테이블 구조가 달라 이전 `commercecore` DB에서는 시작하지 않는다. 이전 앱을 모두 멈춘 뒤 DB 이름을 바꿔 보관하고 빈 DB를 만든다. 처음 설치한 환경에서는 필요 없다.

```sh
docker exec shoppinglive-postgres psql -U shoppinglive -d postgres \
  -c 'ALTER DATABASE commercecore RENAME TO commercecore_before_redesign' \
  -c 'CREATE DATABASE commercecore'
```

다른 서비스의 DB는 그대로 쓴다. 각 앱이 시작할 때 Flyway가 바뀐 테이블을 적용한다. 이전 상품은 공개 목록에 나오지 않으므로 판매자 화면에서 상품을 새로 등록한다. 이전 Core가 보관하던 주문과 쿠폰은 옮기지 않는다.

## 앱 실행

이후 명령은 Backend 저장소 루트에서 실행한다. 앱 포트는 Member 8081, Catalog 8082, CommerceCore 8083, Notification 8085, Payment 8086, Analytics 8087이다.

Member·Catalog·Core·Payment·Notification·Analytics 6개 앱을 실행한다. 아래는 호스트에서 jar로 띄우는 방법이고, 컨테이너로 띄우려면 [Docker 실행 안내](DOCKER.md)를 따른다.

```sh
node scripts/local/auth-env.cjs create --access-ttl PT4H --refresh-ttl P1D --out build/local/msa-auth
./gradlew :services:member-service:bootJar :services:catalog-service:bootJar :services:commercecore-service:bootJar :services:payment-service:bootJar :services:notification-service:bootJar :services:analytics-service:bootJar
```

Java 21을 사용한다. 생성된 `build/local/msa-auth/env.json`은 로컬 키·호출자별 토큰을 포함하며 Git에서 제외된다. `auth-env.cjs exec`는 실행할 서비스에 필요한 인증정보만 전달한다. 호출자 토큰이 하나라도 빠지면 앱이 기동하지 않는다. `ANALYTICS_*` 토큰이 생기기 전에 만든 묶음은 `create`로 새 폴더에 다시 만든다. 묶음에는 Member 주소(기본 `http://localhost:8081`)가 들어가고 `exec`가 셸 값보다 앞선다. Member를 다른 포트로 띄우면 `create --member-url <주소>`로 만든다. 주소가 맞지 않으면 인증이 필요한 요청이 모두 503이다. 아래 명령은 서비스를 띄울 터미널마다 적용하고, 서비스 이름과 jar 경로를 각각 바꿔 실행한다. 포트·계정·비밀번호는 Infra `local/.env` 값으로 맞춘다. Payment `.env`를 사용 중이면 `PAYMENT_DB_*`·`PAYMENT_KAFKA_SERVERS`도 확인한다.

```sh
export POSTGRES_PORT=5432 POSTGRES_USER=shoppinglive
export POSTGRES_PASSWORD='Infra local/.env에 설정한 비밀번호'
export KAFKA_PORT=29092 REDIS_PORT=6379
node scripts/local/auth-env.cjs exec member --env build/local/msa-auth/env.json -- java -jar services/member-service/build/libs/member-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
node scripts/local/auth-env.cjs exec catalog --env build/local/msa-auth/env.json -- java -jar services/catalog-service/build/libs/catalog-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
node scripts/local/auth-env.cjs exec commercecore --env build/local/msa-auth/env.json -- java -jar services/commercecore-service/build/libs/commercecore-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
node scripts/local/auth-env.cjs exec payment --env build/local/msa-auth/env.json -- java -jar services/payment-service/build/libs/payment-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
node scripts/local/auth-env.cjs exec notification --env build/local/msa-auth/env.json -- java -jar services/notification-service/build/libs/notification-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
node scripts/local/auth-env.cjs exec analytics --env build/local/msa-auth/env.json -- java -jar services/analytics-service/build/libs/analytics-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

Member local 프로필은 `user@local.test / user`, `seller@local.test / seller` 계정을 초기화한다. 판매자는 `seller2`~`seller10@local.test`(비밀번호는 `@` 앞 로그인 ID, 이름은 브랜드명)까지 10명이다. `/v1/auth/login`으로 로그인하며 사용자 JWT를 다른 서비스의 공개 API에 전달한다. `/actuator/health/readiness`는 서비스별 포트에서 조회한다. 외부 `/api` prefix는 Frontend 프록시가 제거하고 앱의 `/v1` 경로로 전달한다.

| 설정 | 기본 연결 |
|---|---|
| `COMMERCECORE_PAYMENT_BASE_URL` / `COMMERCECORE_PAYMENT_SERVICE_TOKEN` | Core → Payment `http://localhost:8086`, `X-Service-Token` |
| `CATALOG_SALES_CLIENT_BASE_URL` / `CATALOG_COMMERCECORE_SERVICE_TOKEN` | Catalog의 SKU 등록·가격·재고 변경과 쿠폰 대조, SKU 등록 → Core `http://localhost:8083` |
| `COMMERCECORE_CATALOG_BASE_URL` / `COMMERCECORE_CATALOG_SERVICE_TOKEN` | Core 주문의 상품 버전별 이름·사진 조회 → Catalog `http://localhost:8082` |
| `CATALOG_ELASTICSEARCH_URIS` | Catalog 공개 목록·검색 → Elasticsearch `http://localhost:9200` |
| `CATALOG_IMAGE_DIR` / `CATALOG_IMAGE_PUBLIC_BASE_URL` | Catalog 상품 사진 저장 폴더(기본 `~/.shoppinglive/catalog-images`) / 사진 주소 앞부분(기본 `/api/catalog/v1/product-images`) |
| `ANALYTICS_CATALOG_SERVICE_TOKEN` | ClickHouse의 상품 분류 조회 → Catalog. Infra `apply.py`에도 같은 값을 준다 |
| `CLICKHOUSE_PORT` / `CLICKHOUSE_API_PASSWORD` | Analytics의 판매자 지표 조회 → ClickHouse `localhost:8123`, 계정 `analytics_api_reader`. Infra의 `analytics` 프로필과 `apply.py --local`을 실행했을 때만 쓴다. 없으면 판매자 지표만 503이다 |
| `CATALOG_MEMBER_SERVICE_TOKEN`, `COMMERCECORE_MEMBER_SERVICE_TOKEN`, `NOTIFICATION_MEMBER_SERVICE_TOKEN`, `ANALYTICS_MEMBER_SERVICE_TOKEN` | 각 서비스 → Member 세션 확인 |

Payment 내부 API는 결제 생성·결제창·조회·승인만 연다(#348·#338). Core 주문서 결제 중계는 이 API를 쓴다. Payment local 프로필은 결제 승인을 Infra의 가짜 토스 `toss-mock`(localhost:59080)으로 보낸다. 이 주소는 local 프로필에 고정돼 `PAYMENT_TOSS_BASE_URL`로 바뀌지 않으므로, 가짜 토스 포트를 바꿨다면 `--payment.toss.base-url=<주소>`를 준다. 실제 토스는 `--spring.profiles.active=local,toss-real`로 켠다. 로컬 토스 확인은 [Payment 로컬 도구](../../services/payment-service/local/README.md)를 따른다. 일반 이벤트는 Infra Kafka `localhost:29092`를 사용한다. SKU 가격·재고 이벤트(`commerce.catalog.sku-changes.v1`)는 로컬 프로필에서 Core의 일반 relay가 보내므로 CDC Connect가 필요 없다. 브라우저의 결제·환불 요청은 Core를 거친다.

서비스별 PostgreSQL 업무 회귀는 `CATALOG_TEST_POSTGRES_*`, `COMMERCECORE_TEST_POSTGRES_*`, `PAYMENT_TEST_POSTGRES_*`의 `URL`, `USER`, `PASSWORD`를 지정한 뒤 각 서비스의 `postgresTest`로 실행한다. Infra는 `catalog_test`, `commercecore_test`, `payment_test` 등 서비스별 테스트 DB와 병렬 worker용 `catalog_product_test`, `commercecore_product_test`, `commercecore_payment_test`, `payment_execution_test`를 준비한다. 테스트는 DB 내용을 초기화할 수 있으므로 업무 DB를 지정하지 않는다.

```sh
export COMMERCECORE_TEST_POSTGRES_URL="jdbc:postgresql://localhost:${POSTGRES_PORT}/commercecore_test"
export COMMERCECORE_TEST_POSTGRES_USER="$POSTGRES_USER"
export COMMERCECORE_TEST_POSTGRES_PASSWORD="$POSTGRES_PASSWORD"
./gradlew :services:commercecore-service:postgresTest
```

다른 서비스·Kafka 검증 조건과 실제 실행 여부는 [도구 안내](../../docs/guides/tooling.md#postgresqlredis-환경)를 따른다. 기본 미들웨어와 격리된 CDC smoke의 포트·DB·브로커를 혼용하지 않는다.
