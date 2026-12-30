plugins {
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    id("org.jetbrains.compose") version "1.9.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
}

val number = System.getenv("GITHUB_RUN_NUMBER") ?: "1"

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.json:json:20250517")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    testImplementation("junit:junit:4.13.2")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

tasks.test {
    // Which converters to test with: the ones in this folder, or else whatever this computer has.
    listOf("convex.engines", "convex.python", "convex.helper").forEach { k -> System.getProperty(k)?.let { systemProperty(k, it) } }
    systemProperty("convex.samples", layout.buildDirectory.dir("samples").get().asFile.path)
    maxHeapSize = "2g"
    outputs.upToDateWhen { false }
}

compose.desktop.application {
    mainClass = "app.convex.MainKt"
    jvmArgs("-Xmx1g", "-XX:+UseSerialGC", "-Dconvex.version=1.0.$number")
    nativeDistributions {
        packageName = "Convex"
        packageVersion = "1.0.$number"
        description = "Convert anything into anything"
        vendor = "Convex"
        modules("java.desktop", "java.logging", "jdk.unsupported", "jdk.zipfs")
        windows { if (project.file("icons/convex.ico").exists()) iconFile.set(project.file("icons/convex.ico")) }
    }
}

extra["shipped"] = "runtimeClasspath"
apply(from = rootProject.file("gradle/privacy.gradle.kts"))
tasks.named("compileKotlin") { dependsOn("checkPrivacy") }
