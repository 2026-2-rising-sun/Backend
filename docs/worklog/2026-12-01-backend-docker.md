# 2026-12-01 Backend 6개 앱 Docker 실행 통합

## 범위와 변경

- [#451](https://github.com/2026-2-rising-sun/Backend/issues/451)의 Core 전용 구성을 사용자 요청으로 Member·Catalog·CommerceCore·Live·Notification·Payment [공통 Compose](../../scripts/local/docker-compose.yml)와 [실행 안내](../../scripts/local/DOCKER.md)로 통합했다. 다른 서비스의 Docker 실행 설정·문서 확장은 명시적으로 승인받았으며 업무 코드는 변경하지 않았다.
- 서비스별 기존 Dockerfile을 재사용하고 `local` 프로필·컨테이너용 DB·Kafka·Redis·서비스 간 HTTP 주소를 실행 설정에서 전달한다. Payment의 고정 로컬 토스 주소는 실행 인자로 Infra 가짜 토스 주소를 전달한다.
- `auth-env.cjs exec apps`를 추가했다. 전체 인증 묶음을 Compose에 전달하되 실제 앱에는 해당 서비스에 필요한 토큰만 주입한다. 기존 단일 서비스 모드는 유지한다.
- Member 개인키 사본의 호스트 부모 디렉터리는 `0700`, 사본 파일은 `0444`로 준비해 Member만 읽기 전용으로 마운트한다. 공개키 사본도 읽기 전용이다. 원본 키 권한은 변경하지 않는다.
- 이전 Core 프로젝트를 종료한 뒤 기존 외부 볼륨 `shoppinglive-commercecore_images`를 그대로 연결했다. Core 전용 Compose·중복 안내는 제거하고 공통 실행 안내로 정리했다.
- 업무 코드·API/이벤트 계약·DB 마이그레이션·Infra 파일 변경은 없다. 최초 Core Dockerfile의 이미지 경로 권한 보완은 유지한다.

## 환경과 초기 Core 검증

- 브랜치 `chore-commercecore-docker`, 기준 `0c47d8d5`. Docker 데몬이 내려가 있어 Docker Desktop을 시작하고 `desktop-linux` context의 기존 `shoppinglive-local_default` 네트워크를 사용했다.
- 기존 PostgreSQL 볼륨은 2026-09-15 생성되었고 분리 DB 초기화 설정은 Infra의 2026-11-18 변경에 추가됐다. 생성 목록에 `commercecore`가 있어도 기존 데이터로 인한 `Skipping initialization`이 기록돼 있었다. 실제로 `commerce`는 있고 `commercecore`는 없어 사용자 승인 후 빈 `commercecore` DB만 추가했다. 기존 Flyway 마이그레이션 36개가 적용되어 V119가 됐으며 실패 기록은 없다.
- 기동 확인용 인증 묶음은 Git에서 제외된 `build/local/docker-auth/`에 생성했다. 최종 공통 Compose도 이 묶음에서 준비한 키를 사용한다. 실제 업무 인증·PG 검증용 자격증명을 새로 발급한 것은 아니다.
- 초기 Core 전용 구성에서도 공개키 읽기·이미지 쓰기·재생성 및 종료 후 파일 보존·런타임 비밀값 분리를 확인했다. 초기 인증 도구 테스트는 3건 통과, 실패·스킵 0건이었으며 당시 문서 303개 오류 0개, MD/HTML 128쌍 불일치 0개였다. 최종 공통 구성의 검증은 아래에 구분한다.
- 임시 Java 로그 표식을 넣어 재빌드·교체된 컨테이너에 반영됨을 확인한 뒤 원본을 복구하고 최종 이미지를 다시 빌드했다. 최종 로그에는 표식이 없고 원본 Java 파일은 기준 커밋과 바이트 단위로 일치한다.
- 재생성 직후 단발성 curl 요청은 빈 응답(52)으로 실패했으나 준비 완료까지 재시도하는 검증은 통과했다. 최종 재기동의 최초 120초 대기도 시간 초과였고, 추가 대기 후 readiness `UP`과 기동 로그 239.864초를 확인했다. 당시 기존 Kubernetes 컨테이너 두 개가 약 9.2GiB를 사용했고 Core는 약 286MiB 스왑, 시스템 메모리 압력(full avg10 약 42%)이 관측됐다. OOM 종료는 없었고 초기화 중이었다. 자원 압박이 지연에 영향을 준 것으로 보이며 실행 안내의 대기를 최대 5분으로 보완했다. 기존 Kubernetes 컨테이너를 임의 종료하지 않았다.
- 기본 Python으로 검사 선택기를 실행했을 때 `tree_sitter_java` 누락으로 실패했다. 기존 `.venv-api` Python으로 다시 실행한 `scripts/verify.py --dry-run`은 통과했다. 전체 업무 회귀 대신 요청 범위의 Docker 빌드·기동·설정·인증 도구·문서를 검증했다.

## 공통 구성 검증

- 공통 Compose 설정 검사와 서비스별 프로필·포트·토큰·키 전달 범위 대조: 6개 서비스 통과. 사용자 지정 Core 포트·이미지 공개 URL·외부 네트워크 대조 통과.
- `node --test scripts/local/auth-env.test.cjs`: 4건 통과, 실패 0, 스킵 0. 전체 앱 모드와 기존 단일 서비스 전달 범위, 무관한 토큰 제거·종료 코드 전달을 확인했다.
- 실행 안내의 키 준비 명령 2회 실행: 통과. 원본 개인키 `0600` 유지, 사본 부모 `0700`과 파일 `0444` 확인.
- 기존 Dockerfile 6개로 이미지 빌드 통과. 최초 `--parallel 1 build` 호출에서도 Bake가 복수 서비스 작업을 함께 처리하는 로그가 관측되어 문서에는 서비스별 개별 build 반복문으로 순차 실행을 명시했다. 이후 문서의 반복문을 그대로 실행해 6개 순차 빌드도 통과했다.
- Member·Core·Live·Notification 4개 동시 기동 및 호스트 공개 포트 readiness `UP` 확인.
- 실제 컨테이너의 일반 사용자·키 읽기 권한·읽기 전용 마운트·Member 외 개인키 미전달을 확인했다. 6개 이미지의 환경변수·빌드 이력에 실제 DB 비밀번호와 서비스 토큰이 없음을 확인했다.
- Core만 빌드·재생성한 뒤 나머지 3개 앱의 컨테이너 ID가 유지되고 Core 파일 내용이 보존되는 것을 확인했다. 검증용 파일은 제거했다.
- 인증정보 없는 환경에서 `logs`·`ps`·`down` 통과. Infra 4개 컨테이너의 ID와 외부 Core 볼륨은 유지됐다. 이후 4개 앱을 다시 기동해 readiness `UP`과 파일 보존을 확인했다.
- 컨테이너 내부 주소로 Core → Member, Live → Core, Notification → Member readiness HTTP 요청 3건이 200을 반환했다. 업무 API 검증은 아니다.
- 기존 PostgreSQL에는 `catalog`, `payment` DB가 없어 사용자 승인 후 존재 여부를 다시 확인하고 빈 DB 두 개만 추가했다. 기존 DB·볼륨과 Infra 파일은 변경하지 않았다. 기동 시 기존 마이그레이션이 Catalog 7개(V7), Payment 5개(V5) 적용됐으며 모두 성공했다.
- 공통 Compose로 6개 전체를 재생성·기동하고 Member 8081·Catalog 8082·Core 8083·Live 8084·Notification 8085·Payment 8086의 readiness `UP`을 모두 확인했다. 실행 중인 6개 컨테이너에서도 개인키 환경변수·마운트가 Member에만 있는 것을 확인했다.
- 추가로 Core → Payment, Catalog → Core readiness HTTP 200을 확인했다. Payment 실행 인자의 `http://toss-mock:8080` 설정과 가짜 토스 TCP 연결도 확인했으며 실제 PG 호출은 수행하지 않았다.
- Live 기존 DB는 V5였으며 기동 시 기존 V6~V9 마이그레이션이 적용됐다. Member 기존 V4와 Core 기존 V119 DB는 유지하며 Notification의 기존 빈 DB는 현재 마이그레이션으로 준비됐다. 마이그레이션 파일은 수정하지 않았다.
- 전체 업무 기능·실제 PG·Elasticsearch 검색·CDC 종단 검증은 이번 작업에 포함하지 않는다. 준비되지 않은 외부 의존성을 앱 readiness 성공과 혼동하지 않는다.

## 리뷰 보완

- 실행 안내의 전체 빌드와 Core 개별 재빌드를 기동 명령에 `&&`로 연결했다. 빌드 실패 시 기존 이미지로 기동하는 문제를 수정했다.
- 문서의 실제 명령 블록을 모의 Docker 실행기로 검증했다. 전체·개별 경로 각각 빌드 실패 시 기동 차단과 성공 시 기동을 확인해 4건 통과, 실패 0건이다. 셸 문법 검사도 통과했다. 이 보완은 문서 변경이므로 실제 이미지 빌드·컨테이너 재기동은 반복하지 않았다.

## 파일 정리

- Core 전용 워크로그의 고유한 환경·실패·검증 이력을 이 문서에 합치고 중복 MD·HTML과 연결용 Core README를 제거했다. 문서 목록·참조도 공통 안내와 이 기록으로 정리했다.
- 실행에 연결되지 않은 이전 Core 검증 디렉터리, 일회성 Python 검증기·로그, 분석용 임시 코드 사본과 Python 캐시 등 임시 파일 124개를 정리했다. 현재 키 마운트 디렉터리와 원본 인증 묶음, 앱·Infra 볼륨은 보존했다.
- 삭제 경로를 참조하는 링크가 없고 문서 303개 오류 0개, MD/HTML 128쌍 불일치 0개와 diff 검사를 확인했다. 정리 후에도 6개 앱 readiness `UP`, 현재 마운트 파일과 Core 볼륨 보존을 확인했다. `build/local/`에는 인증 원본과 현재 키 디렉터리만 남겼다.

## PR 전달 전 재확인 (2026-12-03)

- 최신 `origin/dev`와 기준 커밋이 일치함을 확인했다. 기존 미커밋 변경을 유지한 채 이 작업의 실행 설정·인증 도구·문서만 PR 대상으로 정리했다.
- 인증 도구 테스트 4건 통과, 실패·스킵 0건. 문서의 전체·개별 빌드 성공/실패 모의 실행도 4건 통과했다.
- 문서 303개 오류 0개, MD/HTML 128쌍 불일치 0개, Compose 설정 검사와 diff 검사 통과. 호스트 포트 8081~8086에서 6개 앱 readiness `UP`을 다시 확인했다.

## 저장 상태

구현과 로컬 검증을 완료하고 `dev` 대상 PR로 전달한다. 위의 기동·검증 시점을 구분하며 전체 업무 기능·실제 PG·검색·CDC 종단 검증은 미실행이다.
