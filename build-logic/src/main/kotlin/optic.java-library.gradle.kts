// Publishable Optic library module (core, autoconfigure, ui, starter).
plugins {
    id("optic.java-conventions")
    `java-library`
    `maven-publish`
}

java {
    // DECISION: no javadoc jar until we publish to a remote repository; empty modules make the javadoc
    // task fail. Javadoc correctness is checked at compile time with doclint instead (see below).
    withSourcesJar()
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.add("-Xdoclint:all,-missing")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            versionMapping {
                usage("java-api") { fromResolutionOf("runtimeClasspath") }
                usage("java-runtime") { fromResolutionResult() }
            }
        }
    }
}
