pluginManagement {
    repositories {
        maven { url = uri("/home/hatch/workspace/jarvis-maven") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("/home/hatch/workspace/jarvis-maven") }
        google()
        mavenCentral()
    }
}

rootProject.name = "Jarvis"
include(":app")
