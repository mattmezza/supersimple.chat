pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Super Simple Chat"
include(":app")

include(":videocalls")
project(":videocalls").projectDir = file(providers.gradleProperty("videocallsDir").orElse("vendor/videocalls").get())
