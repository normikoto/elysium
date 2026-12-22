import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("net.ltgt.errorprone") version "5.2.0"
}

group = "dev.biribiri"
version = "0.6.1-SNAPSHOT"
description = "elysium"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

extra["springModulithVersion"] = "2.2.0"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-session-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("com.github.ben-manes.caffeine:caffeine")
    // @NullMarked and @Nullable, which NullAway checks. Spring Framework's own APIs are annotated with them too.
    implementation("org.jspecify:jspecify")
    // Spring Boot doesn't manage these versions. Both need their Spring Boot 4 artifacts, not the ones without "4" in the name.
    implementation("com.github.kagkarlsson:db-scheduler-spring-boot-4-starter:17.3.0")
    implementation("info.picocli:picocli:4.7.7")
    // Reads Mastodon's emoji packs, which are .tar.gz. Spring Boot doesn't manage its version.
    implementation("org.apache.commons:commons-compress:1.28.0")
    // Reads and writes the CSV files of follows, blocks, and mutes that Mastodon exports. Spring Boot doesn't manage its
    // version.
    implementation("org.apache.commons:commons-csv:1.14.1")
    // Images are re-encoded as WebP, which the JDK can't write. This runs the libwebp tools that come in its JAR, so
    // nothing has to be installed.
    implementation("com.sksamuel.scrimage:scrimage-core:4.6.13")
    implementation("com.sksamuel.scrimage:scrimage-webp:4.6.13")
    // Parses statuses written in Markdown. Spring Boot doesn't manage its version.
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.33.0")
    // Reads the pages that profile fields link to, to check that they link back.
    implementation("org.jsoup:jsoup:1.24.1")
    // Two-factor login: TOTP codes, and the QR code that adds an account to an authenticator app. Neither has dependencies.
    implementation("com.eatthepath:java-otp:1.0.0")
    implementation("io.nayuki:qrcodegen:1.8.0")
    // Unlike the JDK's client, this lets each client choose how hosts resolve, which is what keeps fetches from reaching
    // private addresses.
    implementation("org.apache.httpcomponents.client5:httpclient5")
    implementation("no.bekk.db-scheduler-ui:db-scheduler-ui-spring-boot-4-starter:5.0.0")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
    implementation("org.springframework.modulith:spring-modulith-observability-api")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springframework.modulith:spring-modulith-starter-jdbc")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    // Spring Security's Argon2PasswordEncoder needs this. Spring Boot doesn't manage its version.
    runtimeOnly("org.bouncycastle:bcprov-jdk18on:1.87")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.springframework.modulith:spring-modulith-observability-core")
    developmentOnly("org.springframework.boot:spring-boot-devtools")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")
    errorprone("com.google.errorprone:error_prone_core:2.54.0")
    errorprone("com.uber.nullaway:nullaway:0.14.4")
    testImplementation("com.networknt:json-schema-validator:3.0.9")
    // Spring Boot turns metrics export off in tests, and ManagementPortIntegrationTests turns it back on with this.
    testImplementation("org.springframework.boot:spring-boot-micrometer-metrics-test")
    testImplementation("org.springframework.boot:spring-boot-starter-jdbc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-session-jdbc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-thymeleaf-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:${property("springModulithVersion")}")
    }
}

tasks.withType<JavaCompile>().configureEach {
    // serial only flags exceptions, which are never serialized. classfile is commons-csv referring to SpotBugs'
    // annotations, which aren't on the classpath, and processing is annotations that no processor claims.
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-classfile,-processing", "-Werror"))
    options.errorprone {
        disableWarningsInGeneratedCode = true
        // Javadoc here often starts with why, or has only tags, rather than a summary line.
        disable("MissingSummary")
        // A text block that ends in \s before being joined to a constant keeps the space that javac would strip.
        disable("MisleadingEscapedSpace")
        // Records of bytes only carry them between methods, and none of them is compared or used as a key.
        disable("ArrayRecordComponent")
        // && binding tighter than || is relied on, and parentheses for it would only add noise.
        disable("OperatorPrecedence")
        // Its fix is Guava's Splitter, which isn't a dependency. Where split's dropping of empty strings matters, a test
        // should catch it.
        disable("StringSplitter")
        // Methods often return List.of() early and a new collection otherwise, and no caller changes what it gets.
        disable("MixedMutabilityReturnType")
        check("NullAway", CheckSeverity.ERROR)
        // Only packages marked @NullMarked are checked, so modules can be annotated one at a time.
        option("NullAway:OnlyNullMarked", "true")
        option("NullAway:JSpecifyMode", "true")
    }
}

tasks.compileTestJava {
    options.errorprone {
        // Tests call orElseThrow to fail when setup didn't do what it should, and ignore what it returns.
        disable("ReturnValueIgnored")
        // Test data is ASCII, so neither the default charset nor the locale changes it.
        disable("DefaultCharset")
        disable("StringCaseLocaleUsage")
        // DatabaseStreamsTests has classes that only ArchUnit reads.
        disable("UnusedMethod")
        // Helpers that read a JSON path return whatever type the assertion wants.
        disable("TypeParameterUnusedInFormals")
        // Calling a stubbed method on a mock is how a test gets back the value it stubbed.
        disable("DirectInvocationOnMock")
    }
}

springBoot {
    // NodeInfo reports the version from this. Leaving out the time keeps the task up to date between builds.
    buildInfo {
        excludes = setOf("time")
    }
}

tasks.bootJar {
    // The install steps in docs/installation.md use this name, so they don't need updating whenever the version changes.
    archiveFileName = "elysium.jar"
}

tasks.bootRun {
    systemProperty("spring.profiles.active", "dev")
    // Gradle doesn't forward stdin otherwise, and commands read passwords from it.
    standardInput = System.`in`
}

tasks.bootBuildImage {
    // compose.federation.yaml runs this tag, so it doesn't need updating whenever the version changes.
    tags.add("elysium:latest")
    // Paketo writes this as the org.opencontainers.image.source label, which links the published image to the repository.
    environment.put("BP_OCI_SOURCE", "https://github.com/normikoto/elysium")
    // The Spring Boot buildpack adds Spring Cloud Bindings, which fails at startup with Spring Boot 4.2. Nothing here
    // reads bindings.
    environment.put("BP_SPRING_CLOUD_BINDINGS_DISABLED", "true")
    // Compact object headers lower memory use. This is prepended so that an operator's own JAVA_TOOL_OPTIONS comes later,
    // and can turn it off.
    environment.put("BPE_DELIM_JAVA_TOOL_OPTIONS", " ")
    environment.put("BPE_PREPEND_JAVA_TOOL_OPTIONS", "-XX:+UseCompactObjectHeaders")
    // The builder otherwise always mounts /var/run/docker.sock, which fails with rootless Docker. Binding the client's
    // socket path instead can fail with Docker Desktop or Colima, where that path isn't in the daemon's VM, so it can be
    // turned off with -PbindDockerHostToBuilder=false.
    docker {
        bindHostToBuilder = providers.gradleProperty("bindDockerHostToBuilder").map { it.toBoolean() }.orElse(true)
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("load")
    }
    // The whole suite is slow, so a local run that's already going to fail shouldn't make anyone wait for the rest of it.
    // CI turns this off with -PfailFast=false, since each run there costs a push, and its report should hold every failure.
    failFast = providers.gradleProperty("failFast").map { it.toBoolean() }.getOrElse(true)
    // Gradle's 512 MB default runs out with many cached contexts and concurrent Argon2 hashing in FirstAccountIntegrationTests.
    maxHeapSize = "2g"
    // CI turns this on with -PlogEveryTest=true, since its log is all there is to read there. A local run has the HTML report.
    if (providers.gradleProperty("logEveryTest").map { it.toBoolean() }.getOrElse(false)) {
        testLogging {
            events("passed", "skipped", "failed")
        }
    }
}

tasks.register<Test>("loadTest") {
    description = "Measures delivery under load, and how long removing old remote statuses holds up storing new ones, and prints the numbers. Takes minutes, and needs Docker."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("load")
    }
    testLogging.showStandardStreams = true
    // The numbers are the point, so a run that changes nothing still has to happen.
    outputs.upToDateWhen { false }
}
