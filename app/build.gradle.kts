import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}

val keystoreProperties = Properties()
val keystorePropertiesFile = project.file("keystore.properties")
val hasKeystore = keystorePropertiesFile.exists()
if (hasKeystore) keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }

// R9 — RSS and Atom feeds read on 9 keys, in the Nine suite's look, with its own reader: the
// article's text drawn natively, cleaned up for a small screen.
android {
    namespace = "dev.r9"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.ninetailsflip.r9"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    if (hasKeystore) {
        signingConfigs {
            create("release") {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // As every Nine app: a release build is much faster on a keypad phone than a debug
            // one, and the debug key lets it install over a debug build.
            signingConfig = if (hasKeystore) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            vcsInfo { include = false }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        // Like every Nine app: English-only, screens built in code from string literals.
        disable += "SetTextI18n"
        // targetSdk 34 is deliberate: the Nine suite targets exactly the Android 14 keypad phones
        // it's tested on. Lint only flags it where a newer platform is installed (CI runners).
        disable += "OldTargetApi"
        // jsoup's own newer releases; bumped deliberately, not by lint.
        disable += "GradleDependency"
        warningsAsErrors = true
        abortOnError = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":update"))
    // HTML and lenient XML parsing: feeds in the wild aren't always well-formed XML, and article
    // pages never are.
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}

// Robolectric reflectively reaches into JDK internals (e.g. FileDescriptor) that JDK 17+'s module
// system blocks by default — these opens are Robolectric's own documented requirement, needed
// only for running tests, not for building the app itself.
tasks.withType<Test> {
    jvmArgs(
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/java.util=ALL-UNNAMED",
        "--add-opens=java.base/java.io=ALL-UNNAMED",
    )
}
