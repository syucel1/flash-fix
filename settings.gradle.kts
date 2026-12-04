pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "flash-fix"

include("flashfix-core")
include("flashfix-testkit")
include("flashfix-tagvalue")
include("flashfix-dictionary")
include("flashfix-codegen")
include("flashfix-messages-fix44")
include("flashfix-observability")
include("flashfix-session")
