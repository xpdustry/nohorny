@file:Suppress("UnstableApiUsage")

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        maven("https://maven.xpdustry.com/releases") {
            name = "xpdustry-releases"
            mavenContent { includeGroup("com.xpdustry") }
        }
        maven("https://maven.xpdustry.com/mindustry") {
            name = "anuke-xpdustry"
            mavenContent { includeGroupByRegex("^com\\.github\\.Anuken(\\.[\\w-]+)*$") }
            metadataSources {
                gradleMetadata()
                mavenPom()
                artifact()
            }
        }
    }
}

rootProject.name = "nohorny"

includeBuild("build-logic")

include("nohorny-common")
include("nohorny-plugin")
include("nohorny-frontend")
include("nohorny-server")
include("nohorny-server-standalone")
