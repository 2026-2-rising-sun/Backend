# Backend 앱을 Docker로 실행하기

기본 5개 서비스의 기존 Dockerfile로 앱 이미지를 빌드하고 [공통 Compose](docker-compose.yml)에서 전체 또는 선택 실행한다. PostgreSQL·Kafka·Redis·가짜 토스는 기존 Infra 스택을 사용한다. 아래 명령은 Backend 저장소 루트에서 실행하며 Docker Compose v2 이상과 Node.js가 필요하다.

## 사전 준비

- [로컬 준비 안내](README.md)에 따라 같은 Docker context에서 Infra와 `member`, `catalog`, `commercecore`, `notification`, `payment` DB를 준비한다. 빠진 DB는 Infra의 생성 절차를 사용하며 기존 볼륨을 삭제하지 않는다.
- 같은 DB 또는 Kafka 소비자 그룹을 사용하는 기존 호스트·Docker 앱은 중지한다. 다른 작업의 컨테이너는 자동 종료하지 않는다.
- 기존 인증 묶음을 사용한다. `apps` 모드는 전체 실행에 필요한 인증값을 Compose에 전달하며 Compose는 각 앱에 필요한 값만 넘긴다. 기존 단일 서비스 `exec` 모드도 유지된다.
- Catalog 검색을 사용하려면 기존 Elasticsearch 주소를 지정한다. 이 Compose는 Elasticsearch·CDC Connect를 추가하거나 검색 기능을 끄지 않는다. Live의 IVS는 기존 `local` 프로필의 Stub을 사용한다.

```sh
export AUTH_ENV=build/local/msa-auth/env.json
export POSTGRES_USER=shoppinglive
# Infra local/.env의 비밀번호를 입력한다. 실제 비밀번호를 명령행에 쓰지 않는다.
read -r -s POSTGRES_PASSWORD
export POSTGRES_PASSWORD

docker network inspect "${BACKEND_DOCKER_NETWORK:-shoppinglive-local_default}" --format '{{.Name}}'
# 기존 Core 볼륨이 있으면 그대로 사용하며, 없으면 빈 볼륨만 생성한다.
docker volume create "${COMMERCECORE_DOCKER_IMAGE_VOLUME:-shoppinglive-commercecore_images}"
```

인증 묶음이 없다면 로컬 준비 안내의 `auth-env.cjs create` 명령으로 생성한다. 기존 서비스와 연결할 때는 그 서비스와 키·토큰을 맞춰야 한다.

### 인증키 준비

공개키는 JWT를 검증하는 앱에, 개인키는 Member에만 읽기 전용으로 마운트한다. 원본 인증 디렉터리·파일 권한은 변경하지 않는다. 사본은 Git과 Docker 빌드에서 제외된 `build/local/`에 둔다. 개인키 사본의 호스트 부모 디렉터리는 `0700`으로 제한한다. 파일은 컨테이너의 일반 사용자가 읽도록 `0444`로 설정하되 다른 호스트 사용자는 부모 디렉터리를 통과할 수 없다.

```sh
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- node -e '
const fs = require("node:fs");
const { fileURLToPath } = require("node:url");
const { randomUUID } = require("node:crypto");
const root = "build/local/docker-keys";
for (const [name, mode] of [["public", 0o755], ["member", 0o700]]) {
  const dir = `${root}/${name}`;
  fs.mkdirSync(dir, { recursive: true, mode });
  fs.chmodSync(dir, mode);
}
function copy(source, target) {
  const temp = `${target}.${randomUUID()}.tmp`;
  try {
    fs.copyFileSync(fileURLToPath(source), temp);
    fs.chmodSync(temp, 0o444);
    fs.renameSync(temp, target);
  } finally {
    fs.rmSync(temp, { force: true });
  }
}
copy(process.env.MEMBER_JWT_PUBLIC_KEY_SET_LOCATION, `${root}/public/member-public.jwks`);
copy(process.env.MEMBER_JWT_PRIVATE_KEY_LOCATION, `${root}/member/member-private.pem`);
'
```

키를 교체한 경우 준비 명령을 다시 실행하고 관련 컨테이너를 재생성한다. `env.json`이나 개인키를 다른 앱에 마운트하지 않는다.

## 빌드·전체 실행

`up-all`은 전체 앱 실행 명령이다. 일반 모드에서는 같은 프로젝트의 기존 Live를 먼저 멈추고 5개 앱을 기동한다. Live 종료가 실패하면 기동을 중단하므로 원인을 해결한 뒤 같은 명령을 재실행한다. `COMPOSE_PROFILES=live`에서는 Live를 포함해 기동한다. 선택 실행용 `up`은 다른 앱을 멈추지 않는다.

프로젝트·환경 파일을 직접 지정하려면 명령 앞에 `--project-name 이름`·`--env-file 경로`를 붙인다. 예를 들어 `node scripts/local/compose-apps.cjs --project-name my-apps --env-file /path/to/apps.env up-all -d`로 실행한다. 기본 프로젝트 이름과 포트 환경변수도 기존대로 사용한다. Live 사용 여부는 인증정보 생성·실행 환경의 `COMPOSE_PROFILES=live`로 지정한다. 래퍼는 셸의 프로필 값을 Docker에도 명시하므로 `.env`·`--env-file`·`COMPOSE_ENV_FILES` 안의 `COMPOSE_PROFILES`만으로 Live를 활성화하지 않는다.

동시 빌드의 메모리 사용을 줄이기 위해 서비스별로 순차 빌드한다. 하나라도 실패하면 나머지 빌드와 기동을 중단한다.

```sh
(
  for service in member catalog commercecore notification payment; do
    node scripts/local/compose-apps.cjs build "$service" || exit 1
  done
) &&
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- \
  node scripts/local/compose-apps.cjs up-all -d --no-build --force-recreate
```

컨테이너 실행 완료와 앱 준비 완료는 다르다. 각 서비스의 최종 `status`가 `UP`인지 확인한다. 초기 기동은 최대 5분 동안 재시도한다.

```sh
(
  for port in "${MEMBER_DOCKER_PORT:-8081}" "${CATALOG_DOCKER_PORT:-8082}" \
    "${COMMERCECORE_DOCKER_PORT:-8083}" \
    "${NOTIFICATION_DOCKER_PORT:-8085}" "${PAYMENT_DOCKER_PORT:-8086}"; do
    curl --fail --max-time 5 --retry 60 --retry-delay 5 --retry-all-errors --retry-max-time 300 \
      "http://localhost:${port}/actuator/health/readiness" || exit 1
  done
)
```

readiness가 `UP`이어도 모든 업무 연동·검색·CDC·메시지 처리가 검증된 것은 아니다. 기동에 실패하면 앱 로그와 DB·키·포트·Docker 자원 상태를 확인한다. 전체 앱 실행에는 개별 앱 기동보다 메모리가 더 필요하다.

방송을 포함할 때는 `COMPOSE_PROFILES=live`를 인증 묶음 생성과 전체 실행에 공통 적용하고 Live DB와 이미지를 추가로 준비한다. 방송 컨테이너의 readiness 포트는 기본 8084다.

## 선택 실행·재빌드

`up`에 서비스 이름을 지정하면 해당 앱만 실행하고 기존 Live도 그대로 둔다. 일반 모드로 전체 전환하려면 위의 `up-all`을 사용한다. 의존 앱은 자동 기동하지 않는다. 아래는 Core와 Payment만 실행한다. 인증이 필요한 요청에는 Member도 실행하거나 Member 주소를 호스트 서비스로 지정해야 한다.

```sh
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- \
  node scripts/local/compose-apps.cjs up -d --no-build --force-recreate commercecore payment

# Core 소스 수정 후 Core만 빌드·교체한다.
node scripts/local/compose-apps.cjs build commercecore &&
node scripts/local/auth-env.cjs exec apps --env "$AUTH_ENV" -- \
  node scripts/local/compose-apps.cjs up -d --no-build --force-recreate commercecore
```

## 로그·상태·종료

인증 파일이나 DB 비밀번호 없이 사용할 수 있다. 사용자 지정 프로젝트 이름을 사용했다면 `BACKEND_DOCKER_PROJECT`를 유지한다. `down`은 `COMPOSE_PROFILES`와 관계없이 모든 앱 프로필을 종료·제거한다. 로그 따라보기를 마치려면 `Ctrl+C`를 누른다.

```sh
node scripts/local/compose-apps.cjs logs -f --tail 100 commercecore
node scripts/local/compose-apps.cjs ps
# 선택한 앱만 종료·제거한다.
node scripts/local/compose-apps.cjs stop commercecore
node scripts/local/compose-apps.cjs rm -f commercecore
# 전체 앱을 종료·제거한다. Infra·외부 네트워크·Core 이미지 볼륨은 보존한다.
node scripts/local/compose-apps.cjs down
```

Core 이미지는 외부 named volume에, Catalog 이미지는 이 프로젝트의 `catalog-images` 볼륨에 남는다. 기존 호스트 이미지 파일을 자동 이전하지 않는다.

## 포트·환경변수

| 서비스 | 기본 공개 포트 | DB | 앱 간 기본 연결 |
|---|---:|---|---|
| member | 8081 | member | JWT 서명·세션 확인 |
| catalog | 8082 | catalog | Member·Core, 기존 Elasticsearch |
| commercecore | 8083 | commercecore | Member·Payment·Catalog |
| live | 8084 | live | Member·Core·Redis |
| notification | 8085 | notification | Member |
| payment | 8086 | payment | Kafka·Infra 가짜 토스 |

모든 앱은 `local` 프로필과 컨테이너 포트 `8080`을 사용하고 호스트 `127.0.0.1`에 공개한다. 미들웨어 주소는 `postgres:5432`, `kafka:9092`, Live의 Redis는 `redis:6379`다. DB 비밀번호는 `POSTGRES_PASSWORD`, 계정은 `POSTGRES_USER`로 전달하며 앱에는 Spring datasource 환경변수로 주입한다.

| 설정 | 기본값·용도 |
|---|---|
| `BACKEND_DOCKER_PROJECT` | `shoppinglive-apps` |
| `BACKEND_DOCKER_NETWORK` | 기존 외부 네트워크 `shoppinglive-local_default` |
| `<서비스 대문자>_DOCKER_PORT` | 서비스별 호스트 포트. 예: `COMMERCECORE_DOCKER_PORT=18083` |
| `<서비스 대문자>_DOCKER_DATABASE_URL` | `jdbc:postgresql://postgres:5432/<서비스 DB>` |
| `<서비스 대문자>_DOCKER_IMAGE` | `shoppinglive-<서비스>:local` |
| `<호출자 대문자>_DOCKER_MEMBER_BASE_URL` | `http://member:8080` |
| `CATALOG_DOCKER_COMMERCECORE_BASE_URL`, `LIVE_DOCKER_COMMERCECORE_BASE_URL` | `http://commercecore:8080` |
| `COMMERCECORE_DOCKER_PAYMENT_BASE_URL` | `http://payment:8080` |
| `COMMERCECORE_DOCKER_CATALOG_BASE_URL` | `http://catalog:8080` |
| `PAYMENT_DOCKER_TOSS_BASE_URL` | `http://toss-mock:8080`. 가짜 토스용이며 실제 PG 검증을 포함하지 않는다. |
| `CATALOG_ELASTICSEARCH_URIS` | `http://host.docker.internal:9200`. 기존 ES를 연결하며 새 서버는 생성하지 않는다. |
| `COMMERCECORE_DOCKER_IMAGE_VOLUME` | 기존 Core 볼륨 `shoppinglive-commercecore_images` |
| `COMMERCECORE_IMAGE_PUBLIC_BASE_URL` | `http://localhost:<Core 공개 포트>`. 프록시 사용 시 변경한다. |
| `CATALOG_IMAGE_PUBLIC_BASE_URL` | `http://localhost:<Catalog 공개 포트>/v1/product-images`. 프록시 사용 시 변경한다. |
| `COMMERCE_COMMISSION_RATE` | 기존 Core 기본값 `0.1` |

일부 앱을 호스트에서 실행할 때는 해당 앱 간 주소를 `http://host.docker.internal:<호스트 포트>`로 지정한다. Linux 호스트 서비스는 컨테이너에서 접근 가능한 주소로 수신해야 한다. Payment는 `local` 프로필의 고정 토스 주소를 실행 인자로 덮어쓰므로 `PAYMENT_TOSS_BASE_URL` 대신 위 Docker 전용 설정을 사용한다. 실제 토스용 `toss-real` 프로필과 비밀키는 이 구성에 포함하지 않는다.

`node scripts/local/compose-apps.cjs config`는 인증정보를 출력할 수 있으므로 설정 검사에는 `config --quiet`를 사용한다.
