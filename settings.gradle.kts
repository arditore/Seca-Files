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
        mavenCentral()
    }
}

rootProject.name = "SecaFiles"

// The modules every Seca app shares, kept identical to the ones in the Seca repository
// (github.com/arditore/Seca): the model, the design system and the suite's common screens.
// docs/shared-modules.md says how they are brought up to date.
include(":core:model")
include(":core:design")
include(":core:suite")

// Seca Files itself: the engine (file system, trash, index, archives) and the app.
include(":core:files")
include(":apps:files")
