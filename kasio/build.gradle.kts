import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKotlinMultiplatformLibrary)
	alias(libs.plugins.mavenPublish)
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

	// The libraries also build on Linux, but the Apple tests only run on macOS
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

// Published as xyz.d1n0:kasio by .github/workflows/kasio-release.yml
mavenPublishing {
	// Releases the upload once Central has validated it. A published version can't be changed or removed
	publishToMavenCentral(automaticRelease = true)

	// Maven Central needs signatures, publishToMavenLocal without a key still works
	if (providers.gradleProperty("signingInMemoryKey").isPresent) {
		signAllPublications()
	}

	pom {
		name.set("kasio")
		description.set("Kotlin Multiplatform library for Casio G-Shock watches over Bluetooth Low Energy")
		url.set("https://github.com/DinoLeung/skuare/tree/main/kasio")
		licenses {
			license {
				name.set("GPL-3.0-only")
				url.set("https://www.gnu.org/licenses/gpl-3.0.txt")
			}
		}
		developers {
			developer {
				id.set("DinoLeung")
				name.set("Dino Leung")
				url.set("https://github.com/DinoLeung")
			}
		}
		scm {
			url.set("https://github.com/DinoLeung/skuare")
			connection.set("scm:git:https://github.com/DinoLeung/skuare.git")
			developerConnection.set("scm:git:ssh://git@github.com/DinoLeung/skuare.git")
		}
	}
}
