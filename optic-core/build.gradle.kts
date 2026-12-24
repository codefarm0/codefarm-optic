plugins {
    id("optic.java-library")
}

description = "Optic domain model, store SPI, in-memory stores, collectors and query services"

dependencies {
    api(libs.jspecify)
    api(libs.micrometer.core)
    api(libs.micrometer.observation)
    api(libs.opentelemetry.sdk.trace)
    api(libs.spring.context)
    implementation(libs.slf4j.api)
    // Batches sent to another Optic. The starter brings no Jackson 3 otherwise.
    implementation(libs.jackson.databind)

    // Optional at runtime: only used when present on the host classpath.
    compileOnly(libs.logback.classic)
    compileOnly(libs.spring.aop)
    compileOnly(libs.aspectjweaver)
    compileOnly(libs.micrometer.tracing)

    testImplementation(libs.logback.classic)
    testImplementation(libs.spring.aop)
    testImplementation(libs.aspectjweaver)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.micrometer.tracing.bridge.otel)
    testImplementation(libs.jakarta.servlet.api)
    testImplementation(libs.spring.boot.autoconfigure)
    testImplementation(libs.spring.webmvc)
}
