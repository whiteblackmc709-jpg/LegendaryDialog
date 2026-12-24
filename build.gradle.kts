plugins {
    java
}

group = "com.legendarydialog"
version = "1.1.0"

// The CORE is compiled against the OLDEST supported API (Paper 1.20.4, Java 17) so it can never accidentally
// use a newer method. The optional NATIVE module (Dialog API, Paper 1.21.7+, Java 21) is a separate source set
// that is only loaded by name when the server really has the Dialog API.
val coreApi = "1.20.4-R0.1-SNAPSHOT"
val nativeApi = providers.gradleProperty("nativePaperVersion").getOrElse("1.21.7-R0.1-SNAPSHOT")

repositories {
    // Resolve platform-specific artifacts from their owning repositories before falling back to Maven Central.
    maven("https://repo.papermc.io/repository/maven-public/") { name = "papermc" }
    maven("https://repo.extendedclip.com/releases/") { name = "placeholderapi" }
    maven("https://repo.opencollab.dev/main/") { name = "opencollab" }      // Floodgate + Cumulus
    maven("https://repo.viaversion.com") { name = "viaversion" }
    maven("https://jitpack.io") { name = "jitpack" }                         // VaultAPI

    // Google-hosted Maven Central mirror reduces CI bursts; canonical Central remains the final fallback.
    maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "mavenCentralMirror" }
    mavenCentral()
}

sourceSets {
    create("nativeui") {
        compileClasspath += sourceSets["main"].output
        runtimeClasspath += sourceSets["main"].output
    }
}

// Soft-depends: provided by the server at runtime, never shaded -> no ShadowJar required.
val softDepends = listOf(
    "me.clip:placeholderapi:2.11.6",
    "com.github.MilkBowl:VaultAPI:1.7.1",
    "org.geysermc.floodgate:api:2.2.4-SNAPSHOT",
    "com.viaversion:viaversion-api:5.2.1",
    "net.luckperms:api:5.4"
)

dependencies {
    compileOnly("io.papermc.paper:paper-api:$coreApi")
    add("nativeuiCompileOnly", "io.papermc.paper:paper-api:$nativeApi")
    softDepends.forEach {
        compileOnly(it)
        add("nativeuiCompileOnly", it)
    }

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks {
    compileJava {
        options.encoding = "UTF-8"
        options.release.set(17)            // Paper 1.20.4 runs on Java 17
        options.compilerArgs.add("-parameters")
    }
    named<JavaCompile>("compileNativeuiJava") {
        options.encoding = "UTF-8"
        options.release.set(21)            // Dialog API servers (1.21.6+) always run Java 21
        options.compilerArgs.add("-parameters")
    }
    test {
        useJUnitPlatform()
    }
    processResources {
        filteringCharset = "UTF-8"
        // Only paper-plugin.yml is filtered, so '$' in other resources is never touched.
        filesMatching("paper-plugin.yml") { expand("version" to project.version) }
    }
    jar {
        archiveFileName.set("LegendaryDialog-${project.version}.jar")
        from(sourceSets["nativeui"].output)
        manifest { attributes("Implementation-Version" to project.version) }
    }
}
