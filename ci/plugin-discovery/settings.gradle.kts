// Deliberately separate from the app: no external Gradle plugins are applied.
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
rootProject.name = "H2PluginMetadata"
