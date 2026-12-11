pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "AndroLLM"

include(":app")
include(":core:model")
include(":core:designsystem")
include(":core:ui")
include(":core:security")
include(":core:database")
include(":core:network")
include(":core:routing")
include(":core:analytics")
include(":core:local-llm")
include(":feature:onboarding")
include(":feature:home")
include(":feature:chat")
include(":feature:providers")
include(":feature:models")
include(":feature:playground")
include(":feature:analytics")
include(":feature:settings")
