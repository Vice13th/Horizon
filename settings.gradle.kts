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
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "HorizonObservatory"
include(":app", ":propagation-contract", ":orbitcore-bridge", ":orbitcore-v2")
include(":neural-lab-contracts", ":neural-lab")
include(":satscope-core")
