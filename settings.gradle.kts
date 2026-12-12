pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Fallback mirror for Maven Central artifacts used by Android Lint.
        // Keep Maven Central first; Gradle falls back here when Central cannot serve an artifact.
        // This is especially important for the AGP-provided androidLintTool configuration.
        maven {
            url = uri("https://maven.wso2.org/nexus/content/repositories/central/")
        }
    }
}

rootProject.name = "MojaSzkola"
include(":app")
