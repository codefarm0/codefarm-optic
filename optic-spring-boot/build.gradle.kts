plugins {
    id("optic.java-library")
}

description = "Optic Spring Boot auto-configuration"

dependencies {
    api(project(":optic-core"))
    implementation(libs.spring.boot.autoconfigure)
    implementation(libs.slf4j.api)

    // Optional: UI auto-configuration only activates when optic-ui is present.
    compileOnly(project(":optic-ui"))
    compileOnly(libs.spring.webmvc)
    compileOnly(libs.jakarta.servlet.api)
    compileOnly(libs.spring.boot.web.server)
    compileOnly(libs.logback.classic)
    compileOnly(libs.spring.aop)
    compileOnly(libs.aspectjweaver)
    compileOnly(libs.micrometer.tracing)
    compileOnly(libs.spring.security.config)
    compileOnly(libs.spring.security.web)

    annotationProcessor(libs.spring.boot.configuration.processor)
    annotationProcessor(libs.spring.boot.autoconfigure.processor)

    testImplementation(project(":optic-ui"))
    testImplementation(libs.spring.webmvc)
    testImplementation(libs.jakarta.servlet.api)
    testImplementation(libs.spring.boot.web.server)
    testImplementation(libs.spring.boot.micrometer.metrics)
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.logback.classic)
    testImplementation(libs.spring.aop)
    testImplementation(libs.aspectjweaver)
    testImplementation(libs.micrometer.tracing.bridge.otel)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spring.boot.starter.thymeleaf)
    testImplementation(libs.spring.boot.starter.webmvc.test)
}

// DECISION: full (non-incremental) compiles. With incremental compilation an unchanged OpticProperties reaches the
// configuration processor as a class file without Javadoc, and the generated metadata silently loses every
// property description. The module is small, so the cost is negligible.
tasks.named<JavaCompile>("compileJava") {
    options.isIncremental = false
}

// UI security modes need Spring Security on the classpath, which would change every other UI test, so they run in
// their own suite.
testing {
    suites {
        register<JvmTestSuite>("securityTest") {
            dependencies {
                implementation(project())
                implementation(project(":optic-ui"))
                implementation(platform(libs.spring.boot.dependencies))
                implementation(libs.spring.boot.starter.webmvc)
                implementation(libs.spring.boot.starter.thymeleaf)
                implementation(libs.spring.boot.starter.security)
                implementation(libs.spring.boot.starter.webmvc.test)
                implementation(libs.spring.boot.starter.test)
                implementation(libs.spring.security.test)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("securityTest"))
}
