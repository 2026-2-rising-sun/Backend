plugins { id("org.springframework.boot") }

dependencies {
    implementation(project(":common-module"))
    testImplementation(testFixtures(project(":common-module")))
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    testImplementation("org.springframework.boot:spring-boot-starter-test")

    implementation("org.springframework.kafka:spring-kafka")
    testImplementation("org.springframework.kafka:spring-kafka-test")

    runtimeOnly("com.clickhouse:clickhouse-jdbc:0.11.3")
}

tasks.named<Jar>("jar") { enabled = false }
