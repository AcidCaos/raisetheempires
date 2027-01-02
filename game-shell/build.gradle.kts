// What both apps share around the game: loading screen, menu, save editor, save import, multiplayer.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.rte.shell"
    compileSdk = 37

    defaultConfig {
        // Android 8.0: the game server uses java.time and java.nio.file (API 26)
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        disable += listOf("SetJavaScriptEnabled", "JavascriptInterface", "AddJavascriptInterface", "SetTextI18n")
        abortOnError = false
    }
}

dependencies {
    api(project(":rte-server"))
}
