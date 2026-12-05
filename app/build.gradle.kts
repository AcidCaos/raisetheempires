import java.util.zip.ZipFile

plugins {
    id("com.android.application")
}

/**
 * Extracts Adobe Flash Player's native library and Java classes from the original
 * Flash Player APK so they ship inside this app (no separate Flash Player install needed).
 * The APK is not modified; its files are copied byte-for-byte.
 */
abstract class ExtractFlashPlayer : DefaultTask() {
    @get:InputFile
    abstract val flashApk: RegularFileProperty

    @get:OutputDirectory
    abstract val jniLibsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty

    @TaskAction
    fun extract() {
        val apk = flashApk.get().asFile
        val libOut = jniLibsDir.get().file("armeabi-v7a/libflashplayer.so").asFile
        val dexOut = assetsDir.get().file("flashplayer/classes.dex").asFile
        ZipFile(apk).use { zip ->
            fun copy(entryName: String, out: File) {
                val entry = zip.getEntry(entryName)
                    ?: throw GradleException("$entryName not found in ${apk.name}")
                out.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
            }
            copy("lib/armeabi-v7a/libflashplayer.so", libOut)
            copy("classes.dex", dexOut)
        }
    }
}

// Override with -PflashPlayerApk=<path> or flashPlayerApk=<path> in gradle.properties.
val flashPlayerApk: File = (findProperty("flashPlayerApk") as String?)?.let { file(it) }
    ?: rootProject.file("../flash-player-16.1.115-armeabi-v7a.apk")

val extractFlashPlayer = tasks.register<ExtractFlashPlayer>("extractFlashPlayer") {
    flashApk.set(flashPlayerApk)
    jniLibsDir.set(layout.buildDirectory.dir("generated/flashplayer/jniLibs"))
    assetsDir.set(layout.buildDirectory.dir("generated/flashplayer/assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(extractFlashPlayer, ExtractFlashPlayer::jniLibsDir)
        variant.sources.assets?.addGeneratedSourceDirectory(extractFlashPlayer, ExtractFlashPlayer::assetsDir)
    }
}

android {
    namespace = "app.flashbrowser"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.flashbrowser"
        // Android 7.0+. Upper end: anything up to Android 16/17 that can still run 32-bit apps.
        minSdk = 24
        // Kept low on purpose: Adobe's Flash Java classes run inside our process and use
        // old platform behaviour (hidden APIs, cleartext HTTP, legacy storage paths).
        // 28 is the highest level that still keeps most of that working; raise with care.
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            // libflashplayer.so only exists as 32-bit ARM. The whole app MUST be 32-bit so the
            // process can load it. arm64 phones with 32-bit support (e.g. Galaxy A52s) run
            // this APK in 32-bit mode automatically. Do NOT add arm64-v8a here.
            abiFilters += listOf("armeabi-v7a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                cppFlags += listOf("-std=c++17", "-fno-exceptions", "-fno-rtti")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Personal side-loaded build: reuse the debug key so `assembleRelease` installs.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Ship Adobe's library byte-for-byte: our code patches are verified against its
            // exact instruction bytes, so it must not be stripped or otherwise rewritten.
            keepDebugSymbols += "**/libflashplayer.so"
        }
    }

    lint {
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi", "SetJavaScriptEnabled",
                          "JavascriptInterface", "AddJavascriptInterface")
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
    // Material 3 (Google-style rounded UI, dynamic color on Android 12+).
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
}
