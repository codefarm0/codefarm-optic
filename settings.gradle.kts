pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "optic"

include(
    "optic-core",
    "optic-spring-boot",
    "optic-ui",
    "optic-spring-boot-starter",
    "optic-sample-app",
)
