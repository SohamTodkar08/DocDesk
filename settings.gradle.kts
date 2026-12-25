pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
val docDeskBuildRoot = file(
    providers.environmentVariable("LOCALAPPDATA").orNull?.let { "$it/DocDeskBuild" }
        ?: "${System.getProperty("java.io.tmpdir")}/DocDeskBuild"
)
gradle.beforeProject {
    layout.buildDirectory.set(docDeskBuildRoot.resolve(name))
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "DocDesk"
include(":app")
include(":python-app")
