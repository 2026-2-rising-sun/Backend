# Backend 앱을 Docker로 실행하기

Member·Catalog·CommerceCore·Notification·Payment·Analytics 6개 앱을 각 서비스의 Dockerfile로 빌드하고 [Compose 파일](docker-compose.yml)로 실행한다. PostgreSQL·Kafka·가짜 토스는 Infra 스택을 사용한다. 명령은 Backend 저장소 루트에서 실행하며 Docker Compose v2와 Node.js가 필요하다.

## 사전 준비

- [로컬 준비 안내](README.md)대로 Infra를 띄우고 `member`, `catalog`, `commercecore`, `notification`, `payment` DB를 준비한다. 재설계 전 Core를 실행한 적이 있으면 [빈 Core DB로 바꾼다](README.md#이전-core-db가-있을-때).
- 같은 DB나 Kafka 소비자 그룹을 쓰는 호스트 앱은 먼저 멈춘다.
- Catalog 검색은 기존 Elasticsearch를 사용한다. 이 Compose는 Elasticsearch·CDC Connect를 띄우지 않는다.

```sh
export AUTH_ENV=build/local/msa-auth/env.json
export COMPOSE_FILE=scripts/local/docker-compose.yml   # 이후 docker compose 명령이 이 파일을 쓴다
export POSTGRES_USER=shoppinglive
read -r -s POSTGRES_PASSWORD   # Infra local/.env의 비밀번호
export POSTGRES_PASSWORD
docker network inspect "${BACKEND_DOCKER_NETWORK:-shoppinglive-local_default}" --format '{{.Name}}'
```

인증 묶음이 없으면 로컬 준비 안내의 `auth-env.cjs create`로 만든다.

### 인증키 복사

공개키는 JWT를 검증하는 앱에, 개인키는 Member에만 읽기 전용으로 마운트한다. 사본은 Git에서 제외된 `build/local/docker-keys/`에 두고, 개인키 폴더는 `0700`으로 제한한다. 키를 바꾸면 다시 실행하고 컨테이너를 재생성한다.

```sh
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- node -e '
const fs = require("node:fs");
const { fileURLToPath } = require("node:url");
const root = "build/local/docker-keys";
for (const [name, mode] of [["public", 0o755], ["member", 0o700]]) {
  fs.mkdirSync(`${root}/${name}`, { recursive: true, mode });
  fs.chmodSync(`${root}/${name}`, mode);
}
for (const [source, target] of [
  [process.env.MEMBER_JWT_PUBLIC_KEY_SET_LOCATION, `${root}/public/member-public.jwks`],
  [process.env.MEMBER_JWT_PRIVATE_KEY_LOCATION, `${root}/member/member-private.pem`],
]) {
  fs.rmSync(target, { force: true });
  fs.copyFileSync(fileURLToPath(source), target);
  fs.chmodSync(target, 0o444);
}
'
```

## 빌드와 실행

메모리 사용을 줄이려고 서비스별로 차례대로 빌드한다. 인증값은 `auth-env.cjs exec apps`로 Compose에 전달하고, Compose는 각 앱에 필요한 값만 넘긴다.

```sh
(
  for service in member catalog commercecore notification payment analytics; do
    docker compose build "$service" || exit 1
  done
) &&
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- \
  docker compose up -d --no-build --force-recreate
```

컨테이너가 떴다고 앱이 준비된 것은 아니다. readiness가 `UP`인지 확인한다.

```sh
for port in 8081 8082 8083 8085 8086 8087; do
  curl --fail --max-time 5 --retry 60 --retry-delay 5 --retry-all-errors \
    "http://localhost:${port}/actuator/health/readiness"
done
```

일부 앱만 바꿀 때는 서비스 이름을 붙인다. 의존 앱은 자동으로 띄우지 않는다.

```sh
docker compose build commercecore &&
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- \
  docker compose up -d --no-build --force-recreate commercecore
```

로그·상태·종료는 인증값 없이 실행한다. `down`은 Infra와 외부 네트워크를 건드리지 않는다. `config`는 인증값을 출력할 수 있으니 `config --quiet`로 검사한다.

```sh
docker compose logs -f --tail 100 commercecore
docker compose ps
docker compose down
```

상품 사진은 `catalog-images` 볼륨에 남는다.

## 포트와 환경변수

| 서비스 | 공개 포트 | DB | 연결 |
|---|---:|---|---|
| member | 8081 | member | JWT 서명·세션 확인 |
| catalog | 8082 | catalog | Member·Core, Elasticsearch |
| commercecore | 8083 | commercecore | Member·Payment·Catalog |
| notification | 8085 | notification | Member |
| payment | 8086 | payment | Kafka·가짜 토스 |
| analytics | 8087 | 없음 | Member, Kafka, ClickHouse(판매자 지표만) |

모든 앱은 `local` 프로필과 컨테이너 포트 `8080`을 쓰고 `127.0.0.1`에만 공개한다. 미들웨어 주소는 `postgres:5432`, `kafka:9092`다.

| 설정 | 기본값 |
|---|---|
| `BACKEND_DOCKER_PROJECT` | `shoppinglive-apps` |
| `BACKEND_DOCKER_NETWORK` | `shoppinglive-local_default` |
| `<서비스>_DOCKER_PORT` | 위 표의 포트. 예: `COMMERCECORE_DOCKER_PORT=18083` |
| `<서비스>_DOCKER_DATABASE_URL` | `jdbc:postgresql://postgres:5432/<서비스 DB>` (Analytics 제외) |
| `<서비스>_DOCKER_IMAGE` | `shoppinglive-<서비스>:local` |
| `<호출자>_DOCKER_MEMBER_BASE_URL` | `http://member:8080` |
| `CATALOG_DOCKER_COMMERCECORE_BASE_URL` | `http://commercecore:8080` |
| `COMMERCECORE_DOCKER_PAYMENT_BASE_URL` | `http://payment:8080` |
| `COMMERCECORE_DOCKER_CATALOG_BASE_URL` | `http://catalog:8080` |
| `PAYMENT_DOCKER_TOSS_BASE_URL` | `http://toss-mock:8080` (가짜 토스) |
| `ANALYTICS_DOCKER_CLICKHOUSE_URL` / `CLICKHOUSE_API_PASSWORD` | `jdbc:clickhouse://clickhouse:8123/analytics` / Infra `local/.env`의 같은 이름 값 |
| `CATALOG_ELASTICSEARCH_URIS` | `http://host.docker.internal:9200` |
| `CATALOG_IMAGE_PUBLIC_BASE_URL` | `http://localhost:<Catalog 포트>/v1/product-images` |

일부 앱을 호스트에서 띄울 때는 해당 주소를 `http://host.docker.internal:<포트>`로 바꾼다. 실제 토스용 `toss-real` 프로필은 이 구성에 넣지 않았다.
