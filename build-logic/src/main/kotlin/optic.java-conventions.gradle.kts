// Shared Java setup for every Optic module (libraries and the sample app).
plugins {
    java
    id("com.diffplug.spotless")
}

val libs = versionCatalogs.named("libs")

fun lib(alias: String) = libs.findLibrary(alias).get()

java {
    // DECISION: compile with --release 21 on any JDK >= 21 instead of a strict toolchain,
    // so contributors and CI don't need to download a separate JDK 21. See docs/DECISIONS.md.
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial", "-Werror"))
}

dependencies {
    val bom = platform(lib("spring-boot-dependencies"))
    implementation(bom)
    compileOnly(bom)
    annotationProcessor(bom)
    testCompileOnly(bom)

    implementation(lib("jspecify"))

    testImplementation(lib("spring-boot-starter-test"))
    testRuntimeOnly(lib("junit-platform-launcher"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Pass the test even when a module has no tests yet (M1 skeleton).
    failOnNoDiscoveredTests = false
}

spotless {
    java {
        target("src/**/*.java")
        palantirJavaFormat(libs.findVersion("palantir-java-format").get().requiredVersion)
        forbidWildcardImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}
