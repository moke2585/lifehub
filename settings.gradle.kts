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
    }
}

rootProject.name = "lifehub"

include(":app")
include(":ai-harness")
include(":plugin-api")
include(":plugin-runtime")
include(":plugin-testing")
include(":dev-harness")

// 插件仓库自 ADR-0016 起独立构建：各自拥有 settings/wrapper，通过 Maven 构件依赖本仓库的
// plugin-api / plugin-runtime / plugin-testing / dev-harness（版本见 gradle.properties 的
// lifehubSdkVersion，发布渠道为 GitHub Pages Maven 仓库）。宿主构建不再依赖同级插件目录。
