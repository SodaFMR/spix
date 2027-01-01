import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Optional release signing: create keystore.properties with storeFile, storePassword, keyAlias and keyPassword. Falls back to the debug key
// so `assembleRelease` always produces an installable APK for personal use.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "es.vidaqr.freeflow"
    compileSdk = 36

    defaultConfig {
        applicationId = "es.vidaqr.freeflow"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "0.10.0"
    }

    // The colours to choose from, apart from the rest because there are many folders. See palettes.py.
    sourceSets["main"].res.srcDir("src/main/palettes")

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("META-INF/*.version", "kotlin/**", "DebugProbesKt.bin")
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        // Version nags need network and aren't actionable here.
        // ObsoleteSdkInt: AAPT still needs the adaptive icon under mipmap-anydpi-v26.
        disable += setOf("ObsoleteSdkInt", "NewerVersionAvailable", "AndroidGradlePluginVersion", "GradleDependency")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Intentionally no runtime dependencies beyond the Kotlin stdlib: framework widgets,
    // HttpURLConnection and MediaRecorder keep the APK tiny and the process cheap.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
