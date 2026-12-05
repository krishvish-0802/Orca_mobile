pluginManagement {
    includeBuild("build-logic")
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
        // Google's mirror of Maven Central first: Central itself turns CI builds away
        // with "429 Too Many Requests" now and then. Central stays as the fallback.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "OrcaMobile"

// Dependency direction: app -> feature:* -> core:domain <- core:{data,engine,printer}
//                       everything may use core:model and core:common.
include(":app")
include(":core:common")
include(":core:model")
include(":core:domain")
include(":core:data")
include(":core:engine")
include(":core:printer")
include(":core:update")
include(":core:designsystem")
include(":core:viewport")
include(":core:background")
include(":feature:home")
include(":feature:prepare")
include(":feature:settings")
include(":feature:setup")
include(":feature:devices")
include(":feature:calibration")
include(":feature:discover")
