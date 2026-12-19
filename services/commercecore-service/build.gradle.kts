plugins { id("org.springframework.boot") }

dependencies {
    implementation(project(":common-module"))
    // 루트 빌드는 implementation에만 Boot BOM을 건다. Lombok 버전도 같은 BOM에서 받는다.
    val boot = platform("org.springframework.boot:spring-boot-dependencies:3.5.16")
    compileOnly(boot)
    annotationProcessor(boot)
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")
    implementation("org.springframework.kafka:spring-kafka")
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation(testFixtures(project(":common-module")))
    testImplementation("org.springframework.security:spring-security-test")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("com.querydsl:querydsl-jpa::jakarta")
    annotationProcessor("com.querydsl:querydsl-apt::jakarta")
    annotationProcessor("jakarta.persistence:jakarta.persistence-api")
    implementation("org.springframework.boot:spring-boot-starter-aop")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // Boot BOM이 관리하지 않아 버전을 직접 둔다. Spring 자동 설정이 없는 본체만 쓴다.
    implementation("org.redisson:redisson:3.52.0")
    testImplementation("org.springframework.boot:spring-boot-starter-test")

    implementation("org.flywaydb:flyway-core")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testRuntimeOnly("com.h2database:h2")
}

tasks.named<Jar>("jar") { enabled = false }

tasks.named<Test>("test") { outputs.dir(layout.buildDirectory.dir("contract-samples")) }

tasks.named<Test>("integrationTest") { useJUnitPlatform { excludeTags("sku-cdc") } }

tasks.named<Test>("postgresTest") { useJUnitPlatform { excludeTags("sku-cdc") } }

tasks.register<Test>("skuCdcTest") {
    description = "격리된 PostgreSQL·Debezium·Kafka에서 SKU 이벤트 도착을 확인한다."
    group = "verification"
    val integration = sourceSets["integrationTest"]
    testClassesDirs = integration.output.classesDirs
    classpath = integration.runtimeClasspath
    useJUnitPlatform { includeTags("sku-cdc") }
    outputs.upToDateWhen { false }
    doFirst {
        check(
            listOf(
                    "SPRING_DATASOURCE_URL",
                    "SPRING_DATASOURCE_USERNAME",
                    "SPRING_KAFKA_BOOTSTRAP_SERVERS",
                )
                .all { !System.getenv(it).isNullOrBlank() }
        ) {
            "격리 PostgreSQL과 Kafka 접속 환경을 지정해야 합니다."
        }
    }
}
