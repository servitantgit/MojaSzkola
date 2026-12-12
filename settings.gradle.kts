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
        // Resolve Maven Central artifacts from a mirror first. Gradle sticks to the repository
        // that supplied module metadata, so a mirror placed after Maven Central cannot rescue
        // a missing JAR from that same module. This order also applies to androidLintTool.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        maven {
            url = uri("https://maven.wso2.org/nexus/content/repositories/central/")
        }
        mavenCentral()
    }
}

rootProject.name = "MojaSzkola"
include(":app")
