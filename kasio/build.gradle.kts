import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKotlinMultiplatformLibrary)
}

// Lets a composite build substitute xyz.d1n0:kasio with this project
group = "xyz.d1n0"
version = "0.1.0"

kotlin {
	// The public API is checked against a committed dump, so every API change shows in the diff
	@OptIn(ExperimentalAbiValidation::class)
	abiValidation()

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
	// Lets the tests run in the simulator on an Intel Mac
	iosX64()
	macosArm64()

	sourceSets {
		// DemoWatchTest checks useStoredAdvertisedName. Each test compilation reads the setting
		// from its own source set, so commonTest alone isn't enough
		matching { it.name.endsWith("Test") }.configureEach {
			languageSettings.optIn("xyz.d1n0.kasio.DelicateKasioApi")
		}

		commonMain.dependencies {
			api(libs.kotlinx.coroutines)
			api(libs.kotlinx.datetime)
			// WatchNotConnectedException is an IOException
			api(libs.kotlinx.io.core)
			api(libs.kermit)

			implementation(libs.kable)
		}

		commonTest.dependencies {
			implementation(libs.kotlin.test)
			implementation(libs.kotlinx.coroutines.test)
		}
	}
}
