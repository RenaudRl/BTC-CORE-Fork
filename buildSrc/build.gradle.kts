plugins {
    `kotlin-dsl`
}

group = "com.infernalsuite"

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenLocal()
    mavenCentral()
    gradlePluginPortal()
}

fun convertPlugin(plugin: Provider<PluginDependency>): String {
    val id = plugin.get().pluginId
    return "$id:$id.gradle.plugin:${plugin.get().version}"
}

dependencies {
    // Build tooling only, never on a shipped classpath: net.minecrell plugin-yml pulls jackson 2.15.2
    // (CVE-2026-110879, CVE-2026-68497, fixed in 2.22.4); the bom raises every jackson module of the build to it.
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.22.4"))
    implementation(files(libs.javaClass.superclass.protectionDomain.codeSource.location))
    implementation(convertPlugin(libs.plugins.blossom))
    implementation(convertPlugin(libs.plugins.profiles))
    implementation(convertPlugin(libs.plugins.kotlin.jvm))
    implementation(convertPlugin(libs.plugins.lombok))
    implementation(convertPlugin(libs.plugins.paperweight.patcher))
    implementation(convertPlugin(libs.plugins.plugin.yml.paper))
    implementation(convertPlugin(libs.plugins.shadow))
}
