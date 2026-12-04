plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.reactiondrawer"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.reactiondrawer"
        minSdk = 28
        targetSdk = 36
        versionCode = 13
        versionName = "0.5.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    val keyPath = providers.environmentVariable("RD_KEYSTORE").orNull
    if (keyPath != null) {
        signingConfigs.create("distribution") {
            storeFile = file(keyPath)
            storePassword = System.getenv("RD_STORE_PASSWORD")
            keyAlias = System.getenv("RD_KEY_ALIAS")
            keyPassword = System.getenv("RD_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            if (keyPath != null) signingConfig = signingConfigs.getByName("distribution")
        }
    }
    splits {
        abi {
            isEnable = providers.gradleProperty("retortReleaseApks").orNull == "true"
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    buildFeatures { compose = true }
    sourceSets.named("androidTest") { assets.srcDir("schemas") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

abstract class BundleRetortLicense : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val licenseFile: RegularFileProperty

    @get:OutputDirectory
    abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun bundle() {
        val target = assetsDirectory.file("licenses/retort-GPL-3.0.txt").get().asFile
        target.parentFile.mkdirs()
        licenseFile.get().asFile.copyTo(target, overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val capitalizedVariant = variant.name.replaceFirstChar { it.uppercaseChar() }
        val licenseAssets = tasks.register<BundleRetortLicense>("bundle${capitalizedVariant}RetortLicense") {
            licenseFile.set(rootProject.layout.projectDirectory.file("LICENSE"))
            assetsDirectory.set(layout.buildDirectory.dir("generated/retortLicense/${variant.name}"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(licenseAssets, BundleRetortLicense::assetsDirectory)
    }
}

ksp { arg("room.schemaLocation", "${projectDir}/schemas") }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("com.squareup:gifencoder:0.10.1")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    ksp("androidx.room:room-compiler:2.7.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
