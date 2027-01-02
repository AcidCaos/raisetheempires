import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import java.util.zip.ZipFile
import javax.inject.Inject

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
val flashPlayerApk: File = (findProperty("flashPlayerApk") as String?)?.trim()?.takeIf { it.isNotEmpty() }?.let { file(it) }
    ?: rootProject.file("../sources/flash-player-16.1.115-armeabi-v7a.apk")

val extractFlashPlayer = tasks.register<ExtractFlashPlayer>("extractFlashPlayer") {
    flashApk.set(flashPlayerApk)
    jniLibsDir.set(layout.buildDirectory.dir("generated/flashplayer/jniLibs"))
    assetsDir.set(layout.buildDirectory.dir("generated/flashplayer/assets"))
}

android {
    // The Flash host classes keep FlashBrowser's package: libflashhost.so finds them by that name (JNI).
    namespace = "app.flashbrowser"
    compileSdk = 37

    defaultConfig {
        // Own package: installs next to "Empires & Allies Ruffle" and FlashBrowser
        applicationId = "com.rte.empiresallies.flash"
        // Android 8.0+ (the game server needs API 26). Upper end: anything that can still run 32-bit apps.
        minSdk = 26
        // Kept low on purpose: Adobe's Flash Java classes run inside our process and use old platform
        // behaviour (hidden APIs, cleartext HTTP, legacy storage paths). 28 is the highest level that
        // still keeps that working; raise with care.
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"

        ndk {
            // libflashplayer.so only exists as 32-bit ARM. The whole app MUST be 32-bit so the process can load
            // it. arm64 phones with 32-bit support (e.g. Galaxy A52s) run this APK in 32-bit mode automatically.
            // Do NOT add arm64-v8a here.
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

    androidResources {
        noCompress += listOf("swf", "mp3", "png", "jpg")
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
    implementation(project(":game-shell"))
    implementation("androidx.webkit:webkit:1.18.0")
}

// ---------------------------------------------------------------------------------------
// Game files: a Raise The Empires checkout (../raisetheempires by default, or rte.dir), else downloaded from
// GitHub once at a pinned commit; patched with rte-patch/ and packed into the APK as assets.
// ---------------------------------------------------------------------------------------
val rteCommit = "55b1062" // Raise The Empires master (new tier 8-9 units, depots, Titan, World Embassy, Commando and request popups) the Java server is ported from
val rteCacheDir = rootProject.file("rte-cache")
val rteZip = File(rteCacheDir, "raisetheempires-$rteCommit.zip")
val rteDirProp = (findProperty("rte.dir") as String?)?.trim().orEmpty()
    .ifEmpty { rootProject.file("../raisetheempires").takeIf { File(it, "gamesettings-converted.json").isFile }?.path.orEmpty() }
// The Bahasa Indonesia mod is packed too (Settings -> Language); English, the game's original text, is the default.
val rteIndonesian = (findProperty("rte.indonesian") as String?)?.trim()?.toBoolean() ?: true

val downloadGame by tasks.registering {
    description = "Downloads the Raise The Empires game files (~600 MB, only once)."
    onlyIf { rteDirProp.isEmpty() && !rteZip.exists() }
    doLast {
        rteCacheDir.mkdirs()
        val part = File(rteCacheDir, rteZip.name + ".part")
        val url = uri("https://codeload.github.com/AcidCaos/raisetheempires/zip/$rteCommit").toURL()
        logger.lifecycle("Downloading Raise The Empires game files (~600 MB, only needed once)...")
        val conn = url.openConnection()
        conn.connectTimeout = 30_000
        conn.readTimeout = 300_000
        conn.getInputStream().use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var total = 0L
                var nextLog = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    if (total >= nextLog) {
                        logger.lifecycle("  downloaded ${total shr 20} MB")
                        nextLog += 50L shl 20
                    }
                }
            }
        }
        rteZip.delete()
        if (!part.renameTo(rteZip)) throw GradleException("Could not save $rteZip")
    }
}

abstract class PrepareGameAssets : DefaultTask() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val patchDirs: ConfigurableFileCollection
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val gameZip: RegularFileProperty
    @get:Optional @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val gameDir: DirectoryProperty
    @get:Input abstract val indonesian: Property<Boolean>
    @get:Inject abstract val fs: FileSystemOperations
    @get:Inject abstract val archives: ArchiveOperations

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        val gameOut = File(out, "game")

        val generated = File(temporaryDir, "generated")
        generated.deleteRecursively()
        File(generated, "mods").mkdirs()
        File(generated, "mods/mods.conf").writeText(
            "[mods]\n" +
            "active-limited-edition = false\n" +
            "gameRevision_107829_settings = false\n" +
            "gameRevision_107829_swf = false\n" +
            "gameRevision_57372 = false\n" +
            "lang-id = ${indonesian.get()}\n")

        val excludes = listOf("test/**", "build-tools/**", "redist/**", ".github/**", "**/.git/**",
            "**/__pycache__/**", "*.md", ".gitignore", ".coveragerc", "requirements.txt", "testedbuild",
            "cache/**", "instance/**", "save.db", "log.txt", "chromium/**", "**/__pycache__/**", ".idea/**",
            "tools/**", "*.txt", "*.db", "**/*.pyc",
            // the Python server is replaced by the Java port (rte-java/)
            "*.py", "**/*.py", "*.spec", "*.ini", "*.bat", "*.sh", "savespack/**",
            // never used by the server / game (old dumps, debug builds, other revisions)
            "assets/sol_assets_unknown/**", "assets/sol_assets_old/**", "assets/sol_assets_dict1_only/**",
            "assets/32995/**", "assets/cooking/**", "assets/zh_CN.xml",
            "assets/ZGame.109338.swf", "assets/ZGame.109338_tracer.swf", "assets/ZGame.109338_tracer2a.swf",
            "assets/ZGame.109338_tracer_old.swf", "assets/ZGame.109338_ruffle.swf",
            // the PC pages and Ruffle; the app has its own page (templates/flash.html) and plays in Flash Player
            "templates/mobile.html", "templates/js/ruffle/**",
            "templates/home.html", "templates/ruffle.html", "templates/nodebug.html", "templates/new.html",
            "templates/login.html", "templates/index.html", "templates/friends.html", "templates/releases.html",
            "templates/save-editor.html", "templates/changelog.txt",
            // pictures of the PC pages only (the app has its own loading screen)
            "templates/img/remake.png", "templates/img/loading_frame_remastered.png",
            "assets/29oct2012/gameSettings.xml", "assets/29oct2012/gameSettings_placeholders.xml",
            "assets/29oct2012/questSettings.xml",
            // mods that are switched off in mods.conf
            "mods/active-limited-edition/**", "mods/gameRevision_107829_settings/**",
            "mods/gameRevision_107829_swf/**", "mods/gameRevision_57372/**")

        fs.sync {
            into(gameOut)
            // First source wins: generated + patched files override the original game files.
            duplicatesStrategy = DuplicatesStrategy.EXCLUDE
            includeEmptyDirs = false
            from(generated)
            from(patchDirs)
            if (gameDir.isPresent) {
                from(gameDir) { exclude(excludes) }
            } else {
                from(archives.zipTree(gameZip)) {
                    exclude(excludes.map { "*/$it" })
                    eachFile {
                        relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray())
                    }
                }
            }
        }

        // The loading-screen pictures (44 MB of PNGs) are stored as JPEG, keeping their names (the WebView and
        // Android's image decoder go by the content, not the name). Pictures with transparency stay PNG.
        val motds = File(gameOut, "templates/img/motds").listFiles { f -> f.name.endsWith(".png") }.orEmpty()
        var saved = 0L
        for (f in motds) {
            val img = ImageIO.read(f) ?: continue
            if (img.colorModel.hasAlpha()) {
                var opaque = true
                loop@ for (y in 0 until img.height) for (x in 0 until img.width) {
                    if ((img.getRGB(x, y) ushr 24) != 0xFF) { opaque = false; break@loop }
                }
                if (!opaque) continue
            }
            val rgb = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB)
            rgb.createGraphics().apply { drawImage(img, 0, 0, null); dispose() }
            val out = ByteArrayOutputStream()
            val writer = ImageIO.getImageWritersByFormatName("jpg").next()
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = 0.86f
            }
            ImageIO.createImageOutputStream(out).use { ios ->
                writer.output = ios
                writer.write(null, IIOImage(rgb, null, null), param)
            }
            writer.dispose()
            if (out.size() < f.length()) {
                saved += f.length() - out.size()
                f.writeBytes(out.toByteArray())
            }
        }
        if (motds.isNotEmpty()) logger.lifecycle("Loading-screen pictures: ${saved shr 20} MB smaller as JPEG")

        // File list used by the app to unpack the game on first launch (with a progress bar).
        val allFiles = gameOut.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
        // Big static files are read by the app straight from the APK (see LocalAssets.java);
        // only what the Python server opens from disk gets unpacked to the phone's storage.
        val apkOnly = listOf("assets/sol_assets_octdict/", "templates/js/", "templates/img/",
            "assets/ZGame.109338_tracer2.swf", "assets/29oct2012/gameSettings_with_fixes.xml",
            "assets/29oct2012/questSettings_with_fixes.xml",
            // the language mods (5-6 MB each); only the one picked in the settings is ever read
            "mods/lang-")
        val files = allFiles.filter { f ->
            val rel = f.relativeTo(gameOut).invariantSeparatorsPath
            apkOnly.none { rel.startsWith(it) }
        }
        if (files.none { it.name == "gamesettings-converted.json" }) throw GradleException("Game files missing in $gameOut")
        File(out, "game.index").bufferedWriter().use { w ->
            w.write("#build ${System.currentTimeMillis()}\n")
            val buf = ByteArray(1 shl 16)
            for (f in files) {
                val crc = CRC32()
                f.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        crc.update(buf, 0, n)
                    }
                }
                w.write(f.relativeTo(gameOut).invariantSeparatorsPath + "\t" + f.length() + "\t" +
                        crc.value.toString(16) + "\n")
            }
        }
        logger.lifecycle("Game assets ready: ${allFiles.size} files, ${allFiles.sumOf { it.length() } shr 20} MB " +
            "(${files.sumOf { it.length() } shr 20} MB unpacked on first launch)")
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<PrepareGameAssets>("prepare${cap}GameAssets") {
            dependsOn(downloadGame)
            patchDirs.from(rootProject.file("rte-patch"))
            indonesian.set(rteIndonesian)
            if (rteDirProp.isNotEmpty()) gameDir.set(file(rteDirProp)) else gameZip.set(rteZip)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, PrepareGameAssets::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(extractFlashPlayer, ExtractFlashPlayer::jniLibsDir)
        variant.sources.assets?.addGeneratedSourceDirectory(extractFlashPlayer, ExtractFlashPlayer::assetsDir)
    }
}
