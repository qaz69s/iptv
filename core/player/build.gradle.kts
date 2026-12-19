import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val erikaVersion = "0.3.9"
val erikaAbis = mapOf(
    "arm64-v8a" to "2b4b2f7af21a3a11ddf54cc83656a0333edd83d0e4add9ab04d9d7f62c7875e1",
)
val erikaJniDir = layout.buildDirectory.dir("generated/erika/jniLibs")

android {
    namespace = "com.streamdeck.player.core.player"
    compileSdk = 35
    defaultConfig { minSdk = 23 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.all { it.useJUnitPlatform() } }
    sourceSets["main"].jniLibs.srcDir(erikaJniDir.get().asFile)
}

kotlin { jvmToolchain(17) }

// liberika engine (https://github.com/AimesSoft/liberika, MPL-2.0): the upstream Android prebuilt is downloaded once
// into the Gradle cache, checked against its published SHA-256, stripped of debug symbols when an NDK is installed,
// and packaged for arm64 only (it is ~20 MB per ABI; 32-bit boxes keep ExoPlayer).
tasks.register("fetchErikaRuntime") {
    val abis = erikaAbis
    val version = erikaVersion
    val cacheDir = File(gradle.gradleUserHomeDir, "caches/erika/v$version")
    val outDir = erikaJniDir
    val sdkDir = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    inputs.property("version", version)
    inputs.property("abis", abis.toString())
    outputs.dir(outDir)
    doLast {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        cacheDir.mkdirs()
        for ((abi, sha) in abis) {
            val name = "erika-flutter-android-$abi"
            val zip = File(cacheDir, "$name.zip")
            if (!zip.isFile || sha256(zip) != sha) {
                val url = "https://github.com/AimesSoft/liberika/releases/download/v$version/$name.zip"
                logger.lifecycle("Downloading liberika $abi from $url")
                val part = File(cacheDir, "$name.zip.part")
                URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
                part.renameTo(zip)
            }
            val actual = sha256(zip)
            if (actual != sha) {
                zip.delete()
                throw GradleException("liberika $abi checksum mismatch: expected $sha, got $actual")
            }
            val dest = outDir.get().dir(abi).asFile.apply { mkdirs() }
            ZipFile(zip).use { z ->
                for (lib in listOf("liberika_capi.so", "libc++_shared.so")) {
                    val entry = z.getEntry("$name/lib/$lib") ?: z.getEntry("lib/$lib")
                        ?: throw GradleException("liberika $abi archive has no $lib")
                    z.getInputStream(entry).use { input -> File(dest, lib).outputStream().use { input.copyTo(it) } }
                }
            }
            // The upstream build keeps its symbol tables (~6 MB); AGP only strips when it finds an NDK of its version.
            val strip = sdkDir?.let { File(it, "ndk").listFiles() }?.sortedDescending()
                ?.flatMap { ndk -> File(ndk, "toolchains/llvm/prebuilt").listFiles()?.toList().orEmpty() }
                ?.map { File(it, "bin/llvm-strip") }?.firstOrNull { it.canExecute() }
            if (strip == null) {
                logger.warn("liberika: no NDK llvm-strip found, packaging the libraries unstripped")
            } else {
                for (lib in listOf("liberika_capi.so", "libc++_shared.so")) {
                    val p = ProcessBuilder(strip.path, "--strip-unneeded", File(dest, lib).path).inheritIO().start()
                    if (p.waitFor() != 0) logger.warn("liberika: stripping $lib failed")
                }
            }
        }
    }
}

tasks.named("preBuild") { dependsOn("fetchErikaRuntime") }

dependencies {
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.coroutines.core)
    implementation(project(":core:common"))
    implementation(project(":core:network"))
    implementation(project(":core:datastore"))
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.rtsp)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.ffmpeg)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.coroutines.test)
}
