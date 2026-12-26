plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
}

import java.util.Locale

android {
    namespace = "io.app.enclose"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.app.enclose"
        minSdk = 33
        //noinspection OldTargetApi
        targetSdk = 36
        // Both from gradle.properties, bumped by CI on every push to master.
        versionCode = providers.gradleProperty("enclose.versionCode").get().toInt()
        versionName = providers.gradleProperty("enclose.versionName").get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Crashlytics reports crashes from release builds only: a debug build's
        // crashes are in front of whoever is running it, and would only bury the
        // real ones. Read by the manifest's firebase_crashlytics_collection_enabled.
        manifestPlaceholders["crashlyticsEnabled"] = "true"
    }

    buildTypes {
        debug {
            manifestPlaceholders["crashlyticsEnabled"] = "false"
            // Unit test coverage (JaCoCo), for coverageSummary below. Measured
            // while the tests run; the debug APK itself is not instrumented.
            enableUnitTestCoverage = true
        }
        release {
            // R8: shrinks, obfuscates and optimises code, and strips unused
            // resources. The mapping file is embedded in the bundle, which is
            // what Play reads to deobfuscate crash and ANR stack traces.
            optimization {
                enable = true
            }
        }
    }
    packaging {
        jniLibs {
            // Prebuilt by MapLibre and androidx.graphics and shipped already
            // stripped. Asking AGP to strip them again needs an NDK, and without
            // one (CI has none) it only warns and packages them as they are.
            keepDebugSymbols += setOf("**/libmaplibre.so", "**/libandroidx.graphics.path.so")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // BuildConfig.DEBUG is what keeps the developer affordances (test mode,
        // and with it the tap-to-inject path that records no GPS at all) out of
        // the build that ships. AGP stopped generating BuildConfig by default in
        // 8.0, so this has to be asked for.
        buildConfig = true
    }
    testOptions {
        unitTests {
            // Robolectric reads the app's manifest and resources.
            isIncludeAndroidResources = true
            all {
                // The database tests build old versions from the exported schemas.
                it.systemProperty("enclose.schemas", "$projectDir/schemas")
                it.maxHeapSize = "2g"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

ksp {
    // Room writes each schema version to app/schemas. These are checked in on
    // purpose: the database carries walked territories and ships no destructive
    // fallback, so every future migration has to be written against the real
    // previous schema rather than a remembered one.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.core.ktx)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.crashlytics)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.service)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.maplibre)
    implementation(libs.play.services.location)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.work.runtime.ktx)

    implementation(libs.jts.core)

    // Galaxy Watch companion: the shared protocol, and the Data Layer.
    implementation(project(":watchlink"))
    implementation(libs.play.services.wearable)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
}

/**
 * Sums up the unit test coverage report (JaCoCo's XML) as Markdown: printed,
 * and added to the CI run's summary page when GitHub sets GITHUB_STEP_SUMMARY.
 * JaCoCo counts every class :app compiles, tested or not: the screens, which
 * unit tests can't reach here, and the code Room generates included. Also writes
 * percent.txt (lines, one decimal: the README's badge) and summary.json.
 */
abstract class CoverageSummary : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val report: RegularFileProperty

    @get:OutputDirectory
    abstract val badgeDir: DirectoryProperty

    @get:Input
    @get:Optional
    abstract val stepSummary: Property<String>

    @TaskAction
    fun summarise() {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            // JaCoCo's report names a DTD that is not shipped with it.
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val root = factory.newDocumentBuilder().parse(report.get().asFile).documentElement

        fun counters(element: org.w3c.dom.Element): Map<String, Pair<Int, Int>> {
            val out = mutableMapOf<String, Pair<Int, Int>>()
            val children = element.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? org.w3c.dom.Element ?: continue
                if (child.tagName != "counter") continue
                val missed = child.getAttribute("missed").toInt()
                val covered = child.getAttribute("covered").toInt()
                out[child.getAttribute("type")] = covered to (missed + covered)
            }
            return out
        }

        fun pct(counter: Pair<Int, Int>?) =
            if (counter == null || counter.second == 0) "—" else "%.1f%%".format(Locale.ROOT, 100.0 * counter.first / counter.second)

        val total = counters(root)
        val packages = root.getElementsByTagName("package")
        val rows = (0 until packages.length).map { packages.item(it) as org.w3c.dom.Element }
            .sortedBy { it.getAttribute("name") }
            .map { p ->
                val c = counters(p)
                "| ${p.getAttribute("name").replace('/', '.')} | ${pct(c["LINE"])} | ${pct(c["BRANCH"])} |"
            }

        val text = buildString {
            appendLine("## Test coverage")
            appendLine()
            appendLine("| | Lines | Methods | Branches | Classes |")
            appendLine("|---|---|---|---|---|")
            appendLine("| Phone app, unit tests | ${pct(total["LINE"])} | ${pct(total["METHOD"])} | ${pct(total["BRANCH"])} | ${pct(total["CLASS"])} |")
            appendLine()
            appendLine("<details><summary>By package</summary>")
            appendLine()
            appendLine("| Package | Lines | Branches |")
            appendLine("|---|---|---|")
            rows.forEach(::appendLine)
            appendLine()
            appendLine("</details>")
        }
        println(text)
        val lines = total["LINE"] ?: (0 to 0)
        val percent = if (lines.second == 0) 0.0 else 100.0 * lines.first / lines.second
        val dir = badgeDir.get().asFile.apply { mkdirs() }
        File(dir, "percent.txt").writeText("%.1f\n".format(Locale.ROOT, percent))
        File(dir, "summary.json").writeText(
            total.entries.sortedBy { it.key }.joinToString(",\n", "{\n", "\n}\n") { (type, c) ->
                "  \"${type.lowercase()}\": { \"covered\": ${c.first}, \"total\": ${c.second} }"
            },
        )
        stepSummary.orNull?.takeIf { it.isNotEmpty() }?.let { File(it).appendText(text) }
    }
}

tasks.register<CoverageSummary>("coverageSummary") {
    group = "verification"
    description = "Runs the unit tests with coverage and sums up the report."
    dependsOn(tasks.named("createDebugUnitTestCoverageReport"))
    report.set(layout.buildDirectory.file("reports/coverage/test/debug/report.xml"))
    badgeDir.set(layout.buildDirectory.dir("coverage"))
    stepSummary.set(providers.environmentVariable("GITHUB_STEP_SUMMARY"))
}

// Robolectric loads the app's classes through its own class loader, which
// JaCoCo skips unless told to: without this, what those tests run would count
// as untested. The Android plugin adds JaCoCo to the test tasks late, hence
// afterEvaluate.
afterEvaluate {
    tasks.withType<Test>().configureEach {
        extensions.findByType<JacocoTaskExtension>()?.apply {
            isIncludeNoLocationClasses = true
            excludes = listOf("jdk.internal.*")
        }
    }
}
