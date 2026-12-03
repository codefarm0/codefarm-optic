plugins {
    id("optic.java-library")
}

description = "Codefarm Optic starter: add this one dependency to get /optic"

dependencies {
    api(project(":optic-core"))
    api(project(":optic-spring-boot"))
    api(project(":optic-ui"))
    api(libs.spring.boot.starter.actuator)
    api(libs.spring.boot.starter.opentelemetry)
    api(libs.spring.boot.starter.thymeleaf)
    api(libs.spring.boot.starter.aspectj)
    // Deliberately no spring-boot-starter-webmvc: the host app picks its web stack.
}
