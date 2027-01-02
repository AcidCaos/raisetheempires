// The Raise The Empires game server, ported from Python to plain Java 17 (no Android APIs, no
// third-party libraries), so it runs inside the app and on the PC for the unit tests.
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// The tests load the real game data (gamesettings-converted.json etc.) from a Raise The Empires
// checkout: -Prte.dir=<path>, default ../raisetheempires next to this project.
val rteDirProp = (findProperty("rte.dir") as String?)?.trim().orEmpty()
val testGameDir = if (rteDirProp.isNotEmpty()) file(rteDirProp) else rootProject.file("../raisetheempires")

tasks.test {
    useJUnitPlatform()
    systemProperty("rte.gameDir", testGameDir.absolutePath)
    maxHeapSize = "2g"
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
