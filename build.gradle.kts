import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.kotlin.dsl.register

plugins {
    java
    id("io.papermc.paperweight.patcher")
}

paperweight {
    upstreams.paper {
        ref = providers.gradleProperty("paperRef")

        // Setup file patches for build scripts
        patchFile {
            path = "paper-api/build.gradle.kts"
            outputFile = file("aspaper-api/build.gradle.kts")
            patchFile = file("aspaper-api/build.gradle.kts.patch")
        }
        patchFile {
            path = "paper-server/build.gradle.kts"
            outputFile = file("aspaper-server/build.gradle.kts")
            patchFile = file("aspaper-server/build.gradle.kts.patch")
        }
        patchFile {
            path = "paper-checkstyle/build.gradle.kts"
            outputFile = file("aspaper-checkstyle/build.gradle.kts")
            patchFile = file("aspaper-checkstyle/build.gradle.kts.patch")
        }
        patchDir("paperCheckstyle") {
            upstreamPath = "paper-checkstyle"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("aspaper-checkstyle/paper-patches")
            outputDir = file("paper-checkstyle")
        }
        patchDir("paperApi") {
            upstreamPath = "paper-api"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("aspaper-api/paper-patches")
            outputDir = file("paper-api")
        }
        patchDir("paperCheckstyleConfig") {
            upstreamPath = ".checkstyle"
            patchesDir = file("aspaper-checkstyle/config-patches")
            outputDir = file(".checkstyle")
        }
    }
}

// paperweight (jst) and mache (codebook) request moving -SNAPSHOT build tools: pin them to the timestamped builds whose
// sums are in gradle/verification-metadata.xml. Any other requested version is left alone and fails verification.
allprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "io.papermc.jst" && requested.name == "jst-cli-bundle" && requested.version == "1.0.68+paper.2-SNAPSHOT") {
                useVersion("1.0.68+paper.2-20260919.111043-2")
            } else if (requested.group == "io.papermc.codebook" && requested.name == "codebook-cli" && requested.version == "2.0.1-SNAPSHOT") {
                useVersion("2.0.1-20261104.030308-7")
            }
        }
    }
}

// BTC Core patches — applied after Paperweight patches
// These handle build.gradle.kts modifications that ASP patches no longer support
tasks.register("applyBTCCorePatches") {
    group = "btccore"
    description = "Applies BTC Core build patches after Paperweight"

    doLast {
        // Patch aspaper-server/build.gradle.kts
        val serverBuild = file("aspaper-server/build.gradle.kts")
        if (serverBuild.exists()) {
            var content = serverBuild.readText()
            // Replace paper-api dependency with aspaper-api
            if (content.contains("implementation(project(\":paper-api\"))")) {
                content = content.replace("implementation(project(\":paper-api\"))",
                    "implementation(project(\":aspaper-api\")) //BTC")
                serverBuild.writeText(content)
                logger.lifecycle("[BTCCore] Patched aspaper-server/build.gradle.kts dependencies")
            }
            // Add aspaper fork config if missing
            if (!content.contains("val aspaper = forks.register")) {
                val oldBlock = """    updatingMinecraft {
        // oldPaperCommit = "d4fe85375af18bfa88f44d7c1e6a61904ae550cc"
    }"""
                val newBlock = """    val aspaper = forks.register("aspaper") {
        upstream.patchDir("paperServer") {
            upstreamPath = "paper-server"
            excludes = setOf("src/minecraft", "patches", "build.gradle.kts")
            patchesDir = rootDirectory.dir("aspaper-server/paper-patches")
            outputDir = rootDirectory.dir("paper-server")
        }
    }

    activeFork = aspaper

//    updatingMinecraft {
//        oldPaperCommit = "d4fe85375af18bfa88f44d7c1e6a61904ae550cc"
//    }"""
                if (content.contains(oldBlock)) {
                    content = content.replace(oldBlock, newBlock)
                    serverBuild.writeText(content)
                    logger.lifecycle("[BTCCore] Patched aspaper-server/build.gradle.kts paperweight config")
                }
            }
        }

        // Patch aspaper-api/build.gradle.kts
        val apiBuild = file("aspaper-api/build.gradle.kts")
        if (apiBuild.exists()) {
            var content = apiBuild.readText()
            if (!content.contains("api(project(\":api\")) //BTC")) {
                content = content.replace("dependencies {\n    // api dependencies are listed transitively to API consumers",
                    "dependencies {\n    api(project(\":api\")) //BTC\n    // api dependencies are listed transitively to API consumers")
                apiBuild.writeText(content)
                logger.lifecycle("[BTCCore] Patched aspaper-api/build.gradle.kts")
            }
        }
    }
}

// Make patch tasks depend on our custom task (Paperweight v2 uses 'applyPatches')
afterEvaluate {
    tasks.findByName("applyAllPatches")?.dependsOn("applyBTCCorePatches")
    tasks.findByName("applyPatches")?.dependsOn("applyBTCCorePatches")
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(JAVA_VERSION)
        }
    }

    repositories {
        mavenCentral()
        maven(PAPER_MAVEN_PUBLIC_URL)
        // API Floodgate, en compileOnly seulement : rien n'en est embarque dans le jar.
        // Restreint a ce groupe pour qu'un incident sur ce depot tiers ne puisse pas fournir
        // une dependance du coeur du serveur.
        maven("https://repo.opencollab.dev/main/") {
            content {
                includeGroup("org.geysermc.floodgate")
            }
        }
    }

    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
    tasks.withType<JavaCompile> {
        options.encoding = Charsets.UTF_8.name()
        options.release = JAVA_VERSION
        options.isFork = true
    }
    tasks.withType<Javadoc> {
        options.encoding = Charsets.UTF_8.name()
    }
    tasks.withType<ProcessResources> {
        filteringCharset = Charsets.UTF_8.name()
    }
    tasks.withType<Test> {
        testLogging {
            showStackTraces = true
            exceptionFormat = TestExceptionFormat.FULL
            events(TestLogEvent.STANDARD_OUT)
        }
    }
}

tasks.register<DefaultTask>("createMojmapPaperclipJar") {
    description = "Fallback to the old mojmap naming for our CI... Yes this was the easiest fix I could come up with."
    dependsOn(":aspaper-server:createPaperclipJar")
}