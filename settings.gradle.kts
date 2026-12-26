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
        // VOICEVOX CORE for Android, fetched by scripts/fetch_voicevox.sh (optional).
        maven { url = uri("${rootDir}/third_party/voicevox-maven") }
    }
}

rootProject.name = "cocoa"
include(":app")
include(":mailer")
include(":recorder")
include(":phone")
include(":shield")
include(":launcher")
include(":maps")
include(":guide-core")
include(":guide")
include(":filemanager")
include(":browser")
