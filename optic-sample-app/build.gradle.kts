plugins {
    id("optic.java-conventions")
    alias(libs.plugins.spring.boot)
}

description = "Demo app for Codefarm Optic (orders, payments, load generator)"

dependencies {
    implementation(project(":optic-spring-boot-starter"))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.restclient)

    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.awaitility)
}

// Each test class starts its own application on a random port and mostly waits for flushes.
tasks.test {
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 3)
}
