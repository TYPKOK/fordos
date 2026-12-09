plugins {
    kotlin("multiplatform")
    id("com.android.library")
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "FordosCore"
            isStatic = true
        }
    }

    // Expliciet: anders schakelt de handmatige jvmCommonMain-koppeling de standaardhiërarchie (iosMain) uit.
    applyDefaultHierarchyTemplate()

    sourceSets {
        val commonMain by getting
        val jvmCommonMain by creating { dependsOn(commonMain) }
        val jvmMain by getting { dependsOn(jvmCommonMain) }
        val androidMain by getting { dependsOn(jvmCommonMain) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

android {
    namespace = "nl.fordos.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
