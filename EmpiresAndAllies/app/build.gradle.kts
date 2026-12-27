import java.util.zip.CRC32
import javax.inject.Inject

plugins {
    id("com.android.application")
}

android {
    namespace = "com.rte.empires"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.rte.empiresallies"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3"
        ndk {
            // Pixel / modern phones = arm64-v8a, emulator on PC = x86_64
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the release APK installs without extra setup.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    androidResources {
        noCompress += listOf("swf", "mp3", "png", "jpg")
    }

    sourceSets {
        getByName("main") {
            // The game server (Java port of Raise The Empires' Python server)
            java.srcDir(rootProject.file("rte-java/src"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


// ---------------------------------------------------------------------------------------
// Game files: downloaded from GitHub once, patched, and packed into the APK as assets.
// ---------------------------------------------------------------------------------------
val rteCommit = "46d53b261aff2e206443b81ce706cdf2aba7e752"
val rteCacheDir = rootProject.file("rte-cache")
val rteZip = File(rteCacheDir, "raisetheempires-$rteCommit.zip")
val rteDirProp = (findProperty("rte.dir") as String?)?.trim().orEmpty()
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
            "bahasa-indonesia = ${indonesian.get()}\n")

        val excludes = listOf("test/**", "build-tools/**", "redist/**", ".github/**", "**/.git/**",
            "**/__pycache__/**", "*.md", ".gitignore", ".coveragerc", "requirements.txt", "testedbuild",
            "cache/**", "instance/**", "save.db", "log.txt", "chromium/**",
            // the Python server is replaced by the Java port (rte-java/)
            "*.py", "**/*.py", "*.spec", "*.ini", "*.bat", "*.sh", "savespack/**",
            // never used by the server / game (old dumps, debug builds, other revisions)
            "assets/sol_assets_unknown/**", "assets/sol_assets_old/**", "assets/sol_assets_dict1_only/**",
            "assets/32995/**", "assets/cooking/**", "assets/zh_CN.xml",
            "assets/ZGame.109338.swf", "assets/ZGame.109338_tracer.swf", "assets/ZGame.109338_tracer2a.swf",
            "assets/ZGame.109338_tracer_old.swf",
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

        // File list used by the app to unpack the game on first launch (with a progress bar).
        val allFiles = gameOut.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
        // Big static files are read by the app straight from the APK (see LocalAssets.java);
        // only what the Python server opens from disk gets unpacked to the phone's storage.
        val apkOnly = listOf("assets/sol_assets_octdict/", "templates/js/", "templates/img/",
            "assets/ZGame.109338_tracer2.swf", "assets/29oct2012/gameSettings_with_fixes.xml",
            "assets/29oct2012/questSettings_with_fixes.xml")
        val files = allFiles.filter { f ->
            val rel = f.relativeTo(gameOut).invariantSeparatorsPath
            apkOnly.none { rel.startsWith(it) }
        }
        if (files.none { it.name == "empires-server.py" }) throw GradleException("Game files missing in $gameOut")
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
    }
}
