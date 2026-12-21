import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.campusbox.hunau"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.campusbox.hunau"
        minSdk = 31
        targetSdk = 37
        versionCode = 6
        val versions = Properties().apply {
            rootProject.file("../Version.xcconfig").inputStream().use { load(it) }
        }
        versionName = versions.getProperty("MARKETING_VERSION")
            .also { require(it != null && it.matches(Regex("[0-9]+(\\.[0-9]+)*"))) }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("isolatedTest").isPresent) applicationIdSuffix = ".uitest"
        }
        release {
            proguardFiles("proguard-rules.pro")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

kotlin.compilerOptions {
    freeCompilerArgs.add("-Xcontext-parameters")
    optIn.add("kotlin.time.ExperimentalTime")
}

tasks.withType<Test>().configureEach {
    // Android Studio ships JBR 25 while Mockito's bundled Byte Buddy targets Java 24.
    if (JavaVersion.current().majorVersion == "25") systemProperty("net.bytebuddy.experimental", "true")
}

dependencies {
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.noties.markwon:core:4.6.2")
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockito.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
