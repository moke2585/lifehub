plugins {
    alias(libs.plugins.kotlin.jvm)
    application
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
}

java {
    withSourcesJar()
}

application {
    mainClass.set("com.lifehub.devharness.MainKt")
}

dependencies {
    implementation(project(":plugin-api"))
    implementation(project(":plugin-runtime"))
    testImplementation(project(":plugin-testing"))
    testImplementation(libs.junit)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}

tasks.register<JavaExec>("validatePlugins") {
    group = "verification"
    description = "校验宿主内置示例插件包（外部插件包由各插件仓库用 dev-harness 构件自行校验）"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.lifehub.devharness.MainKt")
    args(
        rootProject.file("app/src/main/assets/plugins").absolutePath,
        rootProject.file("samples").absolutePath,
    )
}
