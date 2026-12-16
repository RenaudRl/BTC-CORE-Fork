plugins {
    id("asp.base-conventions")
    id("asp.publishing-conventions")
    id("net.minecrell.plugin-yml.paper")
    id("com.gradleup.shadow")
}

dependencies {
    compileOnly(project(":api"))
    compileOnly(project(":aspaper-server"))
    implementation(project(":loaders"))

    implementation(libs.configurate.yaml)
    implementation(libs.bstats)
    implementation(libs.cloud.paper)
    implementation(libs.cloud.minecraft.extras)
    implementation(libs.cloud.annotations)

    compileOnly(paperApi())
    // Bridge codec. Paper ships Gson on the server classpath, so it is never bundled here — but the
    // codec checks run outside a server and need a real Gson to run against.
    compileOnly("com.google.code.gson:gson:2.14.0")
    testRuntimeOnly("com.google.code.gson:gson:2.14.0")
    // WorldDifficultyCheck runs WorldData against the real property classes of the API (compileOnly above).
    testImplementation(project(":api"))
    // The API reads Guava (Preconditions), which Paper provides on a server; same version as aspaper-api.
    testRuntimeOnly("com.google.guava:guava:33.6.0-jre")
    // WorldData#toPropertyMap checks the difficulty and the environment against the Bukkit enums.
    testRuntimeOnly(paperApi())
    // NMS ServerLevel/ServerPlayer signatures reference DataFixerUpper (com.mojang.datafixers.util.Pair) ;
    // requis sur le classpath de compilation du plugin car compileOnly(project(":aspaper-server")) n'est pas transitif.
    compileOnly("com.mojang:datafixerupper:10.0.21")
    // Soft dependency: BTCCoreExpansion is only registered at runtime when MiniPlaceholders is installed.
    compileOnly("io.github.miniplaceholders:miniplaceholders-api:3.2.0-26.3-BTC-1")
    // Soft dependency: Floodgate resolves a session's client platform. Absent in production, so the
    // bridge states nothing rather than guessing. Snapshot pinned to its timestamp — Floodgate
    // publishes nothing else — and without transitives: a single third-party jar at compile time.
    compileOnly("org.geysermc.floodgate:api:2.2.5-20260809.110940-20") { isTransitive = false }
    // CloudNet wrapper API (Maven Central since RC17), provided by the wrapper at runtime and absent
    // outside CloudNet: only CloudNetWrapperSource touches it. Same pin as BTCVelocity's cloudnet-*.
    compileOnly("eu.cloudnetservice.cloudnet:driver-api:4.0.0-RC17")
    compileOnly("eu.cloudnetservice.cloudnet:wrapper-jvm-api:4.0.0-RC17")
}

tasks {
    withType<Jar> {
        archiveBaseName.set("btccore-plugin")
    }

    // The bridge codec checks are deliberately framework-free: they exercise wire encoding, which
    // must keep working with nothing but the JDK on the classpath. `test` cannot run them — Gradle's
    // test task discovers nothing without a test engine and fails — so they run as a plain JVM with
    // assertions on, and are wired into `check` so they actually execute.
    val bridgeCodecCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free bridge codec checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.BridgeCodecTest")
        jvmArgs("-ea")
    }

    test {
        // Nothing here uses a test engine; the real verification is bridgeCodecCheck.
        enabled = false
    }

    // Pins the frame signature to the test vector BTCVelocity pins too: a drift between the proxy's
    // copy and this one must fail a build, not refuse every bridge message on a live server.
    val bridgeFrameCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free bridge frame signature checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.BridgeFrameCheck")
        jvmArgs("-ea")
    }

    // Third of the same family, for the payload rather than the envelope: two codecs that diverge
    // on the shape of a message produce a pair that compiles, starts, and then refuses everything
    // on a live server. The literals are pinned identically in BTCVelocity's BridgeCodecTest.
    val bridgeCodecPlatformCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free origin platform codec checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.BridgeCodecPlatformCheck")
        jvmArgs("-ea")
    }

    // Same shape, same reason: the graceful-shutdown decision must be verifiable with nothing but
    // the JDK, because what it decides — whether it is safe to end a server carrying players — is
    // exactly what nobody wants to discover by trying it on production.
    val gracefulShutdownCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free graceful shutdown checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.GracefulShutdownCheck")
        jvmArgs("-ea")
    }

    // Fourth of the same family, for the configuration rather than the wire. One CloudNet template
    // is shared by every task and a service is handed no name of its own, so the backend identity
    // can only come from the orchestrator. A reference left unresolved would put the literal
    // `${env:...}` on the wire as a name — refused at the far end, with nothing here saying why.
    val bridgeEnvironmentCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free bridge environment reference checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.BridgeEnvironmentCheck")
        jvmArgs("-ea")
    }

    // Fifth of the same family. This one decides who may move players: an allow-list that matched
    // one separator too early would authorise a neighbouring task, and a suffix rule that accepted
    // anything would let `btc-proxy` in under a task named `btc`.
    val serviceIdentityCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free service identity and allow-list checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.ServiceIdentityCheck")
        jvmArgs("-ea")
    }

    // Seventh: the platform bound for a session is what the local source states, so that the
    // movement margin granted to Bedrock never rests on a guess from the UUID.
    val sessionPlatformBinderCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free session platform binder checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.SessionPlatformBinderCheck")
        jvmArgs("-ea")
    }

    // Eighth: sources.yml reads `${env:}` (AD-096). A CloudNet template carries no secret, so the
    // islands' database only opens from the environment; a refusal must name the variable, never
    // print the value.
    val sourceValuesCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free sources.yml environment reference checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("com.infernalsuite.asp.plugin.config.SourceValuesCheck")
        jvmArgs("-ea")
    }

    // Ninth: the btc:bedrock sender (task 4.1). Its frame is pinned to the vector the Geyser extension
    // (btc-bedrock) pins too, and a Java player or an unknown platform must never be sent anything.
    val bedrockChannelCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free btc:bedrock channel checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("dev.btc.core.bridge.BedrockChannelCheck")
        jvmArgs("-ea")
    }

    // Tenth: the difficulty of a game world (task 6.9). A world file without one used to run on the peaceful API default and
    // lose every hostile mob; /swm add then wrote that peaceful over the real difficulty of the file.
    val worldDifficultyCheck by registering(JavaExec::class) {
        description = "Runs the dependency-free game world difficulty checks"
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("com.infernalsuite.asp.plugin.config.WorldDifficultyCheck")
        jvmArgs("-ea")
    }

    check {
        dependsOn(worldDifficultyCheck)
        dependsOn(bedrockChannelCheck)
        dependsOn(sourceValuesCheck)
        dependsOn(sessionPlatformBinderCheck)
        dependsOn(bridgeCodecCheck)
        dependsOn(bridgeCodecPlatformCheck)
        dependsOn(gracefulShutdownCheck)
        dependsOn(bridgeFrameCheck)
        dependsOn(bridgeEnvironmentCheck)
        dependsOn(serviceIdentityCheck)
    }

    shadowJar {
        archiveClassifier.set("")
        // Both `jar` and `shadowJar` output the same file name (classifier ""), so their
        // relative order decides the final artifact. Force the fat/relocated shadowJar to run
        // last, otherwise a later `jar` run overwrites it with a dependency-less thin jar
        // (causes NoClassDefFoundError: com/mongodb/... at runtime).
        mustRunAfter(jar)

        relocate("org.bstats", "com.infernalsuite.asp.libs.bstats")
        relocate("org.spongepowered.configurate", "com.infernalsuite.asp.libs.configurate")
        relocate("com.zaxxer.hikari", "com.infernalsuite.asp.libs.hikari")
        relocate("com.mongodb", "com.infernalsuite.asp.libs.mongo")
        relocate("io.lettuce", "com.infernalsuite.asp.libs.lettuce")
        relocate("org.bson", "com.infernalsuite.asp.libs.bson")
    }

    assemble {
        dependsOn(shadowJar)
    }
}

paper {
    // Renamed from ASPaperPlugin when the BTCBridge plugin was folded in: one runtime plugin, one
    // lifecycle. Anything looking the plugin up by name must ask for BTCCore.
    name = "BTCCore"
    // Keep this short and free of colons. `processResources` runs `expand()` over paper-plugin.yml,
    // and plugin-yml wraps a long value with YAML's backslash continuation — which Groovy's template
    // engine then eats, silently collapsing the following lines. A description long enough to wrap
    // cost us `main` and `bootstrapper` and made the plugin fail to load with no obvious cause.
    description = "BTC Core runtime plugin for Paper"
    version = "\${gitCommitId}"
    apiVersion = "1.21"
    main = "com.infernalsuite.asp.plugin.SWPlugin"
    authors = listOf("InfernalSuite")
    bootstrapper = "com.infernalsuite.asp.plugin.SlimePluginBootstrap"

    // Checked by /btccore stats-sql on top of btccore.admin. Description short and without a colon, as above.
    permissions {
        register("btccore.admin.stats-sql") {
            description = "Use /btccore stats-sql (status, migrate)"
            default = net.minecrell.pluginyml.bukkit.BukkitPluginDescription.Permission.Default.OP
        }
        // The chat guard: the shipped names, which chat-guard.yml can change (bypass-permission, staff-alert.permission).
        register("btc.chatguard.admin") {
            description = "Use /chatguard (reload, status, test)"
            default = net.minecrell.pluginyml.bukkit.BukkitPluginDescription.Permission.Default.OP
        }
        register("btc.chatguard.bypass") {
            description = "Chat messages are not filtered by the chat guard"
            default = net.minecrell.pluginyml.bukkit.BukkitPluginDescription.Permission.Default.OP
        }
        register("btc.chatguard.staff") {
            description = "Receive the chat guard staff alerts"
            default = net.minecrell.pluginyml.bukkit.BukkitPluginDescription.Permission.Default.OP
        }
    }

    // Soft dependency: load MiniPlaceholders before us so the <btccore_*> expansion registers cleanly.
    serverDependencies {
        register("MiniPlaceholders") {
            required = false
            load = net.minecrell.pluginyml.paper.PaperPluginDescription.RelativeLoadOrder.BEFORE
        }
        // Without this declaration Paper keeps the classloaders apart and this plugin does NOT see
        // Floodgate even when it is installed: the bridge then states no platform, and the proxy
        // refuses every one of its transfers (CLAIM_MISSING, measured on the bench on 17/09 at
        // 00:36:31). Optional on purpose: a server without Floodgate starts and states nothing,
        // which is the intended behaviour, not a failure.
        register("floodgate") {
            required = false
            load = net.minecrell.pluginyml.paper.PaperPluginDescription.RelativeLoadOrder.BEFORE
        }
    }
}
