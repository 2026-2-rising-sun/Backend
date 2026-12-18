# syntax=docker/dockerfile:1
# build context는 레포 루트다: docker build -f services/catalog-service/Dockerfile .
FROM eclipse-temurin:21-jdk AS build

WORKDIR /workspace

COPY gradlew ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && ./gradlew --no-daemon --version

COPY settings.gradle.kts build.gradle.kts ./
COPY common-module common-module
# settings.gradle.kts가 include하는 프로젝트는 디렉터리가 실재해야 하므로(Gradle 9) 7개 서비스의 빌드 스크립트를 모두 가져온다.
# 서비스를 추가하면 settings.gradle.kts와 함께 모든 서비스 Dockerfile의 이 COPY 목록도 고칠 것.
COPY services/member-service/build.gradle.kts services/member-service/
COPY services/catalog-service/build.gradle.kts services/catalog-service/
COPY services/commercecore-service/build.gradle.kts services/commercecore-service/
COPY services/live-service/build.gradle.kts services/live-service/
COPY services/notification-service/build.gradle.kts services/notification-service/
COPY services/payment-service/build.gradle.kts services/payment-service/
COPY services/analytics-service/build.gradle.kts services/analytics-service/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :services:catalog-service:dependencies --configuration runtimeClasspath

# catalog-service가 실제로 의존하는 모듈 소스만 복사한다(common-kafka 등
# 의존하지 않는 모듈은 build.gradle.kts만 있으면 되고 전체 소스가 필요 없다). 이렇게 하면
# 이 서비스가 안 쓰는 모듈이 바뀌었을 때 이 레이어의 캐시가 불필요하게 깨지지 않는다.
COPY services/catalog-service services/catalog-service
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :services:catalog-service:bootJar

FROM eclipse-temurin:21-jre AS runtime

RUN groupadd --system spring && useradd --system --gid spring --home-dir /app spring

WORKDIR /app
COPY --from=build --chown=spring:spring /workspace/services/catalog-service/build/libs/*.jar app.jar

# 상품 이미지 저장 폴더 (S3 도입 전 로컬 저장소). 컨테이너를 재시작해도 이미지가 지워지면 안 되므로
# 볼륨으로 선언한다. k8s 에서 이 경로에 PVC 를 마운트하는 것은 Infra 레포 작업이다.
# 비루트 사용자로 쓰기 위해 USER 전환 전에 소유권을 넘긴다.
RUN mkdir -p /app/data/images && chown -R spring:spring /app/data
ENV CATALOG_IMAGE_DIR=/app/data/images
VOLUME ["/app/data/images"]

USER spring

# 컨테이너 포트는 7개 서비스 모두 8080으로 통일한다 (application.yml의 서비스별 포트는 로컬 동시 기동용).
ENV SERVER_PORT=8080
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
