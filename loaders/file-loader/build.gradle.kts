plugins {
    id("asp.base-conventions")
    id("asp.publishing-conventions")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(paperApi())

    // The checks run as a plain JVM, outside a server: they need what the server provides at runtime
    // (the API, slf4j through paper-api).
    testImplementation(project(":api"))
    testImplementation(paperApi())
}

publishConfiguration {
    name = "Advanced Slime Paper File Loader"
    description = "File loader for Advanced Slime Paper"
}

tasks {
    // Same idiom as :core and the plugin: dependency-free `main` + assertions, run as a JVM and wired
    // into `check`, because `test` discovers nothing without a test engine.
    val fileLoaderCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free file loader checks (6.10: a save never leaves a half-written world file)"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("com.infernalsuite.asp.loaders.file.FileLoaderCheck")
        jvmArgs("-ea")
    }

    test {
        enabled = false
    }

    check {
        dependsOn(fileLoaderCheck)
    }
}
