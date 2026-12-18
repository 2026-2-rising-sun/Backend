# syntax=docker/dockerfile:1
# build context는 레포 루트다: docker build -f services/commercecore-service/Dockerfile .
FROM eclipse-temurin:21-jdk AS build

WORKDIR /workspace

COPY gradlew ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && ./gradlew --no-daemon --version

COPY settings.gradle.kts build.gradle.kts ./
COPY common-module common-module
# Gradle이 참조하는 모든 서비스의 빌드 스크립트를 먼저 복사해 소스 변경 후에도 의존성 캐시를 재사용한다.
# settings.gradle.kts에 서비스를 추가하면 이 목록도 갱신한다.
COPY services/member-service/build.gradle.kts services/member-service/
COPY services/catalog-service/build.gradle.kts services/catalog-service/
COPY services/commercecore-service/build.gradle.kts services/commercecore-service/
COPY services/live-service/build.gradle.kts services/live-service/
COPY services/notification-service/build.gradle.kts services/notification-service/
COPY services/payment-service/build.gradle.kts services/payment-service/
COPY services/analytics-service/build.gradle.kts services/analytics-service/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :services:commercecore-service:dependencies --configuration runtimeClasspath

# commercecore-service가 사용하는 모듈 소스만 복사한다.
COPY services/commercecore-service services/commercecore-service
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :services:commercecore-service:bootJar

FROM eclipse-temurin:21-jre AS runtime

RUN groupadd --system spring && useradd --system --gid spring --home-dir /app spring

WORKDIR /app
COPY --from=build --chown=spring:spring /workspace/services/commercecore-service/build/libs/*.jar app.jar

USER spring

# CommerceCore 컨테이너는 8080을 사용한다. 로컬 실행 포트는 application.yml에서 설정한다.
ENV SERVER_PORT=8080
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
