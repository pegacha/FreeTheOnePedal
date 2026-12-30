import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// To sign your own releases, see README.md. Without a keystore they get this computer's debug key.
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

/** The credits and licences, for the app to show. */
abstract class CopyCredits : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val texts: ConfigurableFileCollection
    @get:OutputDirectory abstract val folder: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = folder.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        out.resolve("credits.txt").writeText(texts.files.joinToString("\n\n\n") { it.readText().trim() })
    }
}

val copyCredits = tasks.register<CopyCredits>("copyCredits") {
    texts.from(listOf("NOTICE.md", "LICENSE", "LICENSES/MIT.txt", "LICENSES/BSD-3-Clause-NXP.txt", "LICENSES/Apache-2.0.txt").map(rootProject::file))
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyCredits, CopyCredits::folder) }
}

android {
    namespace = "io.github.pegacha.freetheonepedal"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.pegacha.freetheonepedal"
        minSdk = 26
        targetSdk = 36
        // Raise both with every build given to a phone.
        versionCode = 32
        versionName = "0.18.1"
    }

    signingConfigs {
        local.getProperty("release.keystore")?.let {
            create("release") {
                storeFile = rootProject.file(it)
                storePassword = local.getProperty("release.password")
                keyAlias = local.getProperty("release.alias")
                keyPassword = local.getProperty("release.password")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g" }
    }
}

dependencies {
    implementation(project(":protocol"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    // Pictures of the screens: ./gradlew :app:testDebugUnitTest leaves them in app/build/screens.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
}
