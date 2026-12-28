import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidApplication)
	alias(libs.plugins.composeMultiplatform)
	alias(libs.plugins.composeCompiler)
	alias(libs.plugins.ksp)
	alias(libs.plugins.room)
}

kotlin {
	compilerOptions {
		// Room generates an actual object for the expect SkuareDatabaseConstructor
		freeCompilerArgs.add("-Xexpect-actual-classes")
	}

	androidTarget {
		@OptIn(ExperimentalKotlinGradlePluginApi::class) compilerOptions {
			jvmTarget.set(JvmTarget.JVM_11)
		}
	}

	listOf(
		iosArm64(), iosSimulatorArm64()
	).forEach { iosTarget ->
		iosTarget.binaries.framework {
			baseName = "ComposeApp"
			isStatic = true
		}
	}

	sourceSets {
		// The app stores a watch's advertised name and gives it back, see useStoredAdvertisedName
		all { languageSettings.optIn("xyz.d1n0.kasio.DelicateKasioApi") }

		commonMain.dependencies {
			implementation(projects.kasio)

			implementation(libs.compose.runtime)
			implementation(libs.compose.foundation)
			implementation(libs.compose.material3)
			implementation(libs.material.icons.extended)
			implementation(libs.compose.ui)
			implementation(libs.compose.ui.tooling.preview)
			implementation(libs.compose.components.resources)
			implementation(libs.androidx.lifecycle.viewmodel)
			implementation(libs.androidx.lifecycle.runtime.compose)
			implementation(libs.androidx.lifecycle.viewmodel.compose)
			implementation(libs.androidx.navigation.common)
			implementation(libs.androidx.navigation.compose)
			implementation(libs.kotlinx.coroutines)
			implementation(libs.kotlinx.datetime)

			implementation(libs.material.icons)

			implementation(libs.kermit)
			implementation(libs.kermit.koin)

			api(libs.koin.core)
			implementation(libs.koin.compose)
			implementation(libs.koin.compose.viewmodel.navigation)

			api(libs.moko.permissions.core)
			api(libs.moko.permissions.compose)
			implementation(libs.moko.permissions.bluetooth)
			implementation(libs.moko.permissions.location)
			implementation(libs.moko.permissions.notifications)

			implementation(libs.room.runtime)
			implementation(libs.sqlite.bundled)
		}

		commonTest.dependencies {
			implementation(libs.kotlin.test)
			implementation(libs.kotlinx.coroutines.test)
			implementation(libs.koin.test)
		}

//        listOf(
//            macosX64(),
//            macosArm64(),
//        ).forEach { target ->
//            target.binaries.executable {
//                baseName = "skuare"
//                entryPoint = "xyz.d1n0"
//            }
//        }

		androidMain.dependencies {
			implementation(libs.androidx.activity.compose)
			implementation(libs.koin.android)
		}

		iosMain.dependencies {}

		// UI tests without a device, Robolectric stands in for Android
		androidUnitTest.dependencies {
			implementation(libs.robolectric)
			implementation(libs.compose.ui.test.junit4)
		}
	}
}

extensions.configure<ApplicationExtension> {
	namespace = "xyz.d1n0"
	compileSdk {
		version = release(libs.versions.android.compileSdk.get().toInt()) {
			minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
		}
	}

	defaultConfig {
		applicationId = "xyz.d1n0"
		minSdk = libs.versions.android.minSdk.get().toInt()
		targetSdk = libs.versions.android.targetSdk.get().toInt()
		versionCode = 20
		versionName = "0.2.1-rc3"
	}
	packaging {
		resources {
			excludes += "/META-INF/{AL2.0,LGPL2.1}"
		}
	}
	// F-Droid and IzzyOnDroid reject the dependency metadata block, it is encrypted with Google's key
	dependenciesInfo {
		includeInApk = false
		includeInBundle = false
	}
	signingConfigs {
		// Only set in CI (see .github/workflows/release.yml); local builds stay unsigned
		System.getenv("UPLOAD_KEYSTORE_PATH")?.let { path ->
			create("release") {
				storeFile = file(path)
				storePassword = System.getenv("UPLOAD_KEYSTORE_PASSWORD")
				keyAlias = System.getenv("UPLOAD_KEY_ALIAS")
				keyPassword = System.getenv("UPLOAD_KEY_PASSWORD")
			}
		}
	}
	buildTypes {
		getByName("release") {
			signingConfig = signingConfigs.findByName("release")
			isMinifyEnabled = true
			isShrinkResources = true
			proguardFiles(
				getDefaultProguardFile("proguard-android-optimize.txt"),
				"proguard-rules.pro"
			)
		}
	}
	testOptions {
		unitTests.isIncludeAndroidResources = true
	}
	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_11
		targetCompatibility = JavaVersion.VERSION_11
	}
}

dependencies {
	debugImplementation(libs.compose.ui.tooling)
	// the empty activity the UI tests run in
	debugImplementation(libs.compose.ui.test.manifest)

	listOf("kspAndroid", "kspIosArm64", "kspIosSimulatorArm64").forEach {
		add(it, libs.room.compiler)
	}
}

compose.resources {
	packageOfResClass = "xyz.d1n0.resources"
}

room {
	schemaDirectory("$projectDir/schemas")
}

apply(from = rootProject.file("gradle/i18n-checks.gradle.kts"))
