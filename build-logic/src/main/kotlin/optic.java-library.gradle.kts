// Publishable Optic library module (core, ui, autoconfigure, starter).
// Published to Maven Central through the Central Portal with com.vanniktech.maven.publish.
import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar

plugins {
    id("optic.java-conventions")
    `java-library`
    id("com.vanniktech.maven.publish")
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.add("-Xdoclint:all,-missing")
}

// Read at runtime: services tell the receiving Optic which version they run.
tasks.named<Jar>("jar") {
    manifest { attributes("Implementation-Version" to project.version) }
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        addStringOption("Xdoclint:all,-missing", "-quiet")
        encoding = "UTF-8"
    }
}

mavenPublishing {
    configure(JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = true))
    publishToMavenCentral()
    // Signs only when a key is configured, so publishToMavenLocal keeps working without GPG.
    if (providers.gradleProperty("signingInMemoryKey").isPresent ||
        providers.gradleProperty("signing.keyId").isPresent ||
        providers.gradleProperty("signing.gnupg.keyName").isPresent
    ) {
        signAllPublications()
    }

    pom {
        name.set(project.name)
        description.set(provider { project.description })
        url.set("https://github.com/codefarm0/codefarm-optic")
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("codefarm0")
                name.set("Codefarm")
                url.set("https://codefarm.in")
            }
        }
        scm {
            url.set("https://github.com/codefarm0/codefarm-optic")
            connection.set("scm:git:https://github.com/codefarm0/codefarm-optic.git")
            developerConnection.set("scm:git:ssh://git@github.com/codefarm0/codefarm-optic.git")
        }
    }
}

// Local GPG (gpg-agent) signing when signing.gnupg.keyName is set; CI uses signingInMemoryKey instead.
if (providers.gradleProperty("signing.gnupg.keyName").isPresent) {
    extensions.configure<SigningExtension> { useGpgCmd() }
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        // Publish resolved versions instead of relying on the Boot BOM import in consumers' builds.
        versionMapping {
            usage("java-api") { fromResolutionOf("runtimeClasspath") }
            usage("java-runtime") { fromResolutionResult() }
        }
    }
}
