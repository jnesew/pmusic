pluginManagement {
    repositories {
        google { content { includeGroupByRegex("(com[.]android|androidx|com[.]google[.]android|com[.]google[.]testing[.]platform)([.].*)?") } }
        mavenCentral { content { excludeGroupByRegex("(com[.]android|androidx|com[.]google[.]android|com[.]google[.]testing[.]platform)([.].*)?") } }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { includeGroupByRegex("(com[.]android|androidx|com[.]google[.]android|com[.]google[.]testing[.]platform)([.].*)?") } }
        mavenCentral { content { excludeGroupByRegex("(com[.]android|androidx|com[.]google[.]android|com[.]google[.]testing[.]platform)([.].*)?") } }
    }
}
rootProject.name = "PMusic"
include(":app")
