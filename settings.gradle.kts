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

rootProject.name = "turing-fix"

include("turingfix-core")
include("turingfix-testkit")
include("turingfix-tagvalue")
include("turingfix-dictionary")
include("turingfix-codegen")
include("turingfix-messages-fix44")
include("turingfix-observability")
include("turingfix-session")
