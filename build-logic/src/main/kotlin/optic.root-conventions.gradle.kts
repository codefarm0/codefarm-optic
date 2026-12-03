// Root project: formats files that don't belong to any Java module.
plugins {
    base
    id("com.diffplug.spotless")
}

val libs = versionCatalogs.named("libs")

spotless {
    kotlinGradle {
        target("*.gradle.kts", "*/*.gradle.kts", "build-logic/src/**/*.gradle.kts")
        ktlint(libs.findVersion("ktlint").get().requiredVersion)
    }
    format("misc") {
        target(
            "*.md",
            "docs/*.md",
            ".claude/*.md",
            ".editorconfig",
            ".gitignore",
            "gradle.properties",
            "gradle/*.toml",
            ".github/**/*.yml",
            "*/src/**/*.yml",
            "*/src/**/*.properties",
            "*/src/**/*.imports",
            "*/src/**/*.html",
            "*/src/**/*.css",
            "*/src/**/*.js",
        )
        targetExclude("**/build/**", "**/*.min.js", "**/*.min.css", "docs/ui/**")
        trimTrailingWhitespace()
        endWithNewline()
    }
}
