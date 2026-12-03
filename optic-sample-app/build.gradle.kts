plugins {
    id("optic.java-conventions")
    alias(libs.plugins.spring.boot)
}

description = "Demo app for Codefarm Optic (orders, payments, load generator)"

dependencies {
    implementation(project(":optic-spring-boot-starter"))
    implementation(libs.spring.boot.starter.webmvc)

    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.awaitility)
}
