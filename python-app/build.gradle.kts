plugins {
    id("com.android.application") version "8.8.2"
    id("com.chaquo.python") version "17.2.0"
}

android {
    namespace = "com.docdesk.python"
    compileSdk = 35
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        applicationId = "com.docdesk"
        minSdk = 28
        targetSdk = 35
        versionCode = 2
        versionName = "2.0-python"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
}

chaquopy {
    defaultConfig {
        version = "3.14"
        buildPython("py", "-3.14")
        pip {
            install("pypdf==6.4.2")
            install("markdown-it-py==4.0.0")
        }
    }
}
