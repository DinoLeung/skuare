import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKotlinMultiplatformLibrary)
}

// Lets a composite build substitute xyz.d1n0:kasio with this project
group = "xyz.d1n0"

kotlin {
	android {
		namespace = "xyz.d1n0.kasio"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()

		// Runs commonTest on the JVM, so the tests run without a Mac
		withHostTest {}

		compilerOptions {
			jvmTarget.set(JvmTarget.JVM_11)
		}
	}

	// Apple targets only build on macOS, elsewhere Gradle skips them with a warning
	iosArm64()
	iosSimulatorArm64()
	macosArm64()

	sourceSets {
		commonMain.dependencies {
			api(libs.kotlinx.coroutines)
			api(libs.kotlinx.datetime)
			api(libs.kermit)

			implementation(libs.kable)
		}

		commonTest.dependencies {
			implementation(libs.kotlin.test)
			implementation(libs.kotlinx.coroutines.test)
		}
	}
}
