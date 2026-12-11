import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

subprojects {
    tasks.withType<Test>().configureEach {
        maxHeapSize = "192m"
        jvmArgs("-XX:MaxMetaspaceSize=192m", "-XX:ReservedCodeCacheSize=64m")
    }
}

// 插件模块边界不再依赖根任务扫描：插件仓库独立构建后，类路径上只有 SDK 构件，
// 引用宿主内部类会直接编译失败（见 ADR-0016）。
subprojects {
    plugins.withId("maven-publish") {
        group = "com.lifehub"
        version = providers.gradleProperty("lifehubSdkVersion").get()
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "pages"
                    // CI 把该目录推送到 gh-pages，消费端通过 GitHub Pages 仓库 URL 解析。
                    url = uri(rootProject.layout.buildDirectory.dir("maven-repo"))
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    description.set("LifeHub 插件 SDK 构件：${project.name}")
                    url.set("https://github.com/moke2585/lifehub")
                    scm {
                        url.set("https://github.com/moke2585/lifehub")
                        connection.set("scm:git:https://github.com/moke2585/lifehub.git")
                    }
                }
            }
        }
    }
}
