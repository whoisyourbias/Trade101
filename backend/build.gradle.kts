plugins {
	java
	jacoco
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.trade101"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(17)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-mail")
	implementation("org.bouncycastle:bcprov-jdk18on:1.84")
	implementation("software.amazon.awssdk:sesv2:2.57.8") {
		exclude(group = "software.amazon.awssdk", module = "apache-client")
		exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
	}
	implementation("software.amazon.awssdk:url-connection-client:2.57.8")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.flywaydb:flyway-mysql")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
	compileOnly("org.projectlombok:lombok")
	runtimeOnly("com.mysql:mysql-connector-j")
	annotationProcessor("org.projectlombok:lombok")
	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.security:spring-security-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-mysql")
	testCompileOnly("org.projectlombok:lombok")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testAnnotationProcessor("org.projectlombok:lombok")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

val mockWsVerificationTag = "kiwoom-mock-websocket"
val mockWsVerificationCase = providers.environmentVariable("TRADE101_KIWOOM_MOCK_WS_CASE").orElse("all")

val gmsLiveVerificationTag = "gms-live"

tasks.test {
    useJUnitPlatform { excludeTags(mockWsVerificationTag, gmsLiveVerificationTag, "kiwoom-mock-order") }
}

tasks.register<Test>("gmsLiveVerification") {
    description = "Runs the opt-in SSAFY GMS live text generation verification."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags(gmsLiveVerificationTag) }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Observations must come from the current GMS call") { true }
    val enabled = providers.environmentVariable("TRADE101_GMS_LIVE_VERIFY")
    doFirst {
        check(enabled.orNull == "1") { "Set TRADE101_GMS_LIVE_VERIFY=1 to run the GMS live verification." }
    }
}

tasks.register<Test>("kiwoomMockWebSocketVerification") {
    description = "Runs the opt-in Kiwoom mock WebSocket verification."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    maxParallelForks = 1
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    systemProperty("trade101.kiwoom.mock.websocket.task", "true")
    useJUnitPlatform {
        val selected = mockWsVerificationCase.get()
        includeTags(if (selected == "all") mockWsVerificationTag else "$mockWsVerificationTag-$selected")
    }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Observations must come from the current server session") { true }
    val enabled = providers.environmentVariable("TRADE101_KIWOOM_MOCK_WS_VERIFY")
    val revision = providers.exec { commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText
    doFirst {
        check(enabled.orNull == "1") { "Set TRADE101_KIWOOM_MOCK_WS_VERIFY=1 to run the mock verification." }
        check(mockWsVerificationCase.get() in setOf("all", "auth", "subscriptions", "concurrency", "registration")) {
            "Invalid TRADE101_KIWOOM_MOCK_WS_CASE. Expected all, auth, subscriptions, concurrency, or registration."
        }
        systemProperty("trade101.kiwoom.mock.websocket.revision", revision.get().trim())
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
    }
}


tasks.register<Test>("kiwoomMockOrderVerification") {
    description = "Runs opt-in mock market buy/sell of one share and verifies order logs."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    maxParallelForks = 1
    useJUnitPlatform { includeTags("kiwoom-mock-order") }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Each verification creates actual mock orders") { true }
    doFirst {
        check(System.getenv("TRADE101_KIWOOM_MOCK_ORDER_VERIFY") == "1") {
            "Set TRADE101_KIWOOM_MOCK_ORDER_VERIFY=1 and dedicated KIWOOM_MOCK_ORDER_APP_KEY/SECRET_KEY."
        }
    }
}
