plugins {
    id("optic.java-library")
}

description = "Optic built-in UI: controllers, Thymeleaf templates and static assets"

dependencies {
    api(project(":optic-core"))

    // The host application chooses its web stack; Optic only compiles against it.
    compileOnly(libs.spring.webmvc)
    compileOnly(libs.jakarta.servlet.api)

    testImplementation(libs.spring.boot.starter.webmvc.test)
}
