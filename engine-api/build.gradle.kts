// Engine contract. Must not depend on any upstream module.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.cmhr.box.engine.api"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Same artifact upstream ships; taken from its catalog so both stay on one version.
    api(libs.kotlinx.coroutines.core)
}
