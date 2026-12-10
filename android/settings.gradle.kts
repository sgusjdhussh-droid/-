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
    }
}

rootProject.name = "Wesal"
include(":app")

// Hamama — the anonymous public-support app. A separate application module so it
// can version, sign and ship on its own track without touching Wesal's releases.
include(":hamama")
