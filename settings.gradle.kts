pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Только TDLib (сборка tdlibx/td), больше ничего с JitPack не берём.
        maven("https://jitpack.io") { content { includeGroup("com.github.tdlibx") } }
    }
}
rootProject.name = "PhoneCalls"
include(":app")
