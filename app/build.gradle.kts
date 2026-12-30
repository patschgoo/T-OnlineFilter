plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.patschgo.tonlinefilter"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.patschgo.tonlinefilter"
        minSdk = 26
        targetSdk = 34
        // Each CI build gets a higher number, so Android always sees it as an update.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0"
    }

    // A fixed private key lets each new APK install as an update over the old one.
    // CI provides it from GitHub secrets (never committed); without them the build
    // falls back to a debug key, which changes on every CI run.
    val releaseKeystore = System.getenv("RELEASE_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // The published APK is a release build (not debuggable, so it cannot be
            // inspected over USB).
            isMinifyEnabled = false
            isDebuggable = false
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE.md",
                "META-INF/NOTICE.txt",
            )
        }
    }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // JavaMail (IMAP) built for Android
    implementation("com.sun.mail:android-mail:1.6.8")
    implementation("com.sun.mail:android-activation:1.6.8")

    testImplementation("junit:junit:4.13.2")
    // In-memory IMAP server; the mail classes come from android-mail above.
    testImplementation("com.icegreen:greenmail:1.6.15") {
        exclude(group = "com.sun.mail")
        exclude(group = "com.sun.activation")
        exclude(group = "jakarta.activation")
    }
}
