import java.text.SimpleDateFormat
import java.nio.file.Files
import java.util.Collections
import java.util.Date
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

/**
 * â­â­ Release signing, read from OUTSIDE the repository.
 *
 * âš âš  `../.secrets/nightmare-keystore/` is a sibling of the repo, not a
 * gitignored path inside it. Gitignore is one `git add -f` away from
 * committing a private key; a file that is not in the tree at all cannot be
 * committed by accident.
 *
 * âš âš  A MISSING keystore is not an error. The release build still runs and
 * produces an unsigned APK, so a fresh clone on another machine can build
 * and test the release variant without holding the key. Failing here would
 * make the project unbuildable for everyone except one laptop, which is a
 * strange thing for a public repository to do.
 *
 * âš  Android identifies an app by its signature: lose this key and no future
 * build can update an installed copy. `facefusion-mobile` lost one already.
 * The README beside the keystore says what to do about it.
 */
val keystoreProps = Properties().apply {
    val f = rootProject.file("../.secrets/nightmare-keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}


android {
    namespace = "com.abrah.nightmare"
    // Compose 1.13 refuses anything under 37.1 (measured 2026-12-28). It changes nothing on the phone.
    // The compiler of libnmqnn, libnmjs and libnmmp3, named so that a new Android Gradle plugin
    // cannot change it: 9.4 would take NDK 28.2 (clang 19), 1.6.491 was built with this one (clang 18).
    ndkVersion = "27.0.12077973"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.abrah.nightmare"
        // 31 to match DreamUI. The backend and QNN runtime set the real floor;
        // there is no reason to support anything the NPU path cannot run on.
        minSdk = 31
        // 37 since 2026-12-19, for the NPU of the 8 Elite Gen 6 (docs/DEVICES.md, the v85 section): its job scheduler turns
        // away an app that targets less. What 36 and 37 change for this app: docs/DEVICES.md section 8.
        targetSdk = 37
        // âš  Bump on EVERY push. The harness prints versionName, and two builds
        // sharing a version makes a failure report unattributable -- DreamUI lost
        // five releases to this exact mistake.
        //
        // âš âš  THREE-part versionName, and an ordinary push increments the
        // PATCH: 1.2.0 -> 1.2.1 -> 1.2.2. âš âš  Getting the FORMAT right is not
        // getting the GRANULARITY right -- this went 1.0.12 -> 1.1.0 -> 1.2.0,
        // a minor bump per push, which is what the rule exists to stop. The
        // minor moves only when a release is called a release. âš  versionCode
        // stays a plain incrementing integer; Android requires that.
        versionCode = 840
        versionName = "1.6.502"
        // ⭐ Which build the logs name ([com.abrah.nightmare.ErrorReport.storeName]). ⚠ The other build flavour sets its own over this one.
        buildConfigField("boolean", "PLAY", "false")
        // A trial build for our own phone (-PengineTry, vlm/EngineTry.kt): it may load a text engine that is not published. Never a release:
        // with it, anybody with a cable could run their own code as the app. Its name says which build it is, and its code is one lower, so
        // the release of the same commit installs over it.
        val engineTry = project.hasProperty("engineTry")
        buildConfigField("boolean", "ENGINE_TRY", engineTry.toString())
        if (engineTry) {
            versionNameSuffix = "-enginetry"
            versionCode = versionCode!! - 1
        }
        // ⭐ Downloads hold Android's own transfer job on Android 14 and newer ([com.abrah.nightmare.DownloadJob]). false: the service everywhere, as before 1.6.489.
        buildConfigField("boolean", "TRANSFER_JOB", "true")
        ndk { abiFilters += "arm64-v8a" }

        // The plugin runtime and the NPU runner, both built from source.
        // âš  arm64 only, like everything else here: the NPU path has no other
        // target, and building quickjs.c (2.1 MB of C) four times for ABIs that
        // can never run a model is pure build time.
        //
        // âš âš  `c++_static`, not `none`. It was `none` while the only native code
        // was `nmjs.c` (C, no STL); `nmqnn.cpp` uses std::string/vector/mutex
        // and does not compile without one. â­ STATIC rather than shared so the
        // STL is linked into libnmqnn.so and no `libc++_shared.so` has to be
        // packaged -- libnmjs.so is C and links none of it either way.
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                // 16 KB page size support.
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    // âš  Our own C, unlike the backend: libstable_diffusion_core.so is BUILT
    // ELSEWHERE and copied into jniLibs by tools/stage_backend.ps1 (it is an
    // executable, and its tree is CC BY-NC and uncommittable). libnmjs.so is
    // ours plus MIT QuickJS, so it is a normal Gradle native build -- and that
    // means it cannot silently go stale the way a staged binary can.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(
                    "../.secrets/nightmare-keystore/" + keystoreProps.getProperty("storeFile")
                )
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
                // âš  AGP leaves v3 OFF by default, and v3 is the scheme that
                // makes KEY ROTATION possible later. It cannot be added
                // retroactively to an APK people have already installed, so it
                // goes on before the first release rather than after.
                //
                // âš âš  MEASURED 2026-09-11: with v3 on, AGP emits a v3 block
                // INSTEAD of v2, not alongside it -- `apksigner verify` reports
                // v2 false, v3 true however `enableV2Signing` is set. That is
                // fine here and only here: v3 needs API 28 and minSdk is 31, so
                // every device that can install this app can verify it. Lower
                // the minSdk and this line becomes a bug.
                //
                // v1 is dead weight at minSdk 31; v4 needs a separate .idsig
                // file that a sideloaded APK has no use for.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        // Ã¢Å¡Â  Not minified, unlike DreamUI's debug build -- and that is only
        // tenable because the dex is small. MEASURED 2026-09-07: with
        // material-icons-extended on the classpath the unminified APK was
        // 55.6 MB, of which 55.0 MB was dex (44.4 + 10.6). Dropping that one
        // unused dependency took it to the size below. DreamUI hit the identical
        // wall at 43.8 MB and solved it by minifying debug instead.
        // Ã¢â€¡â€™ Revisit the moment the dex grows again; unminified is a convenience,
        // not a principle, and stack traces are what it buys.
        debug {
            isMinifyEnabled = false
        }
        release {
            // âš  Null when there is no keystore, which leaves the APK unsigned
            // rather than failing the build.
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // ⭐ The PUSH build: what goes to the phone between releases. Signed with the
        // RELEASE key -- so it installs over the phone's release build and keeps the
        // 12 GB of models and every flow (notes/HANDOFF.md §3b) -- but with no R8 and
        // no lint. Measured 2026-09-27: assembleRelease was 89 s, of which R8 was 61 s
        // and lintVital 67 s running beside it; Kotlin itself was 11 s.
        //
        // ⚠ Not a substitute for a release: R8 cannot see calls made from C
        // (`nmjs.c` looks its JNI entry points up by string), so an R8-only failure
        // shows up ONLY in assembleRelease. A GitHub release is always built with it.
        // Same applicationId and version on purpose: it is the same app to Android.
        create("dev") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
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

    // The unit tests compile the build's own guard (StagedLibsTest).
    sourceSets.getByName("test").java.srcDir(rootProject.file("buildSrc/src/main/java"))

    // The app's own languages only: its libraries bring about 80 more, 0.8 MB that Android wants unpacked in the APK (measured on 1.6.493).
    // ⚠ Every form of Chinese by name: the libraries tell them apart, and "zh" alone drops theirs. Keep in step with res/xml/locales_config.xml.
    androidResources { localeFilters += listOf("en", "ja", "ko", "ru", "zh", "zh-rCN", "zh-rHK", "zh-rTW") }

    testOptions {
        unitTests {
            // Roborazzi renders through Robolectric, which needs real resources.
            isIncludeAndroidResources = true
        }
    }

    packaging {
        jniLibs {
            // extractNativeLibs=true: the forked backend must exist as a real
            // file in nativeLibraryDir so it can be exec'd. Execution from the
            // writable app data dir is blocked; nativeLibraryDir is not
            // writable, so it is the one allowed location. Set now so the
            // packaging is right before the binary arrives.
            useLegacyPackaging = true
            keepDebugSymbols += "**/libstable_diffusion_core.so"
            // ⭐ The music engines are a download (MusicEngine.MUSIC, FLASH_PACK). A build that carries them has them stripped already
            // (tools/pack_music_engine.py --stage), and MusicEngine checks their exact sizes.
            keepDebugSymbols += listOf("**/libace_*.so", "**/libyue_*.so", "**/libflash_*.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Compose BOM 2026.11.01 gives material3 1.5.0, the first set here with Material 3
    // Expressive. The app shows it only with the "Material 3 style" switch on; with the
    // switch off the parts in ui/StudioControls.kt keep the violet look. A new BOM can
    // move either look: record every picture before and after it.
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    // ⭐ Prompt translation (Russian/Chinese → English) — Foxlet, built FROM SOURCE
    // into app/libs by tools/build_foxlet.sh and gitignored like jniLibs
    // (docs/TRANSLATE.md). A local AAR carries no dependency metadata, so its
    // coroutines dependency is declared here.
    implementation(files("libs/foxlet-release.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // material3 brought these along until 1.4; 33 files draw with them.
    implementation("androidx.compose.material:material-icons-core")
    // Ã¢Å¡Â  material-icons-extended is deliberately ABSENT. It is thousands of
    // generated vector classes and costs ~55 MB of dex on its own (measured
    // above) whether or not a single icon is referenced. Add individual icons,
    // or the base `material-icons-core`, if one is actually needed.

    // â­ Tap to select (`docs/SEGMENTER.md`): SAM 2.1 on ORT's CPU build, as
    // DreamUI. NOT onnxruntime-android-qnn â€” QNN cannot create an HTP device on
    // this SoC through ORT, and the split graph costs 28 ms a tap on the CPU.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.29.0")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    // ⚠ Newer than Compose ui 1.13 asks for (1.1.0): up to 1.1.2 a menu that closed during a back swipe crashed the app, "This input is not added
    // to any dispatcher" (BackSwipeOnAClosedMenuTest). Goes once the BOM brings 1.2.0 or newer by itself.
    implementation("androidx.navigationevent:navigationevent:1.2.0")

    // Ã¢Â­Â The inner loop of docs/UI.md: previews are the agent's cheap eyes, so
    // the tooling that renders them is a first-class dependency, not an extra.
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Roborazzi: composables to PNG on the JVM, no device, no IDE.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.57.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.57.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.57.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// The prebuilt libraries are gitignored, so a new pin does not move a checkout's copy. A dev or release build stops when
// they are not the pinned ones: with another engine's skels every DiT model dies at its launch (2026-12-19).
val checkStagedLibs = tasks.register("checkStagedLibs") {
    val kt = file("src/main/java/com/abrah/nightmare")
    val ditlibs = file("src/main/assets/ditlibs")
    val jni = file("src/main/jniLibs/arm64-v8a")
    val ours = android.signingConfigs.findByName("release") != null
    val corePin = file("backend-core.txt")
    val root = rootDir
    // A backend built here for a test: -PlocalBackend. A release ignores it.
    val localBackend = project.hasProperty("localBackend") && gradle.startParameter.taskNames.none { it.contains("Release", true) || it.contains("bundle", true) }
    doLast {
        // Only our own builds: a clone builds its own backend, or none (docs/BUILDING.md).
        val tree = runCatching {
            val p = ProcessBuilder("git", "rev-parse", "HEAD:backend").directory(root).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().trim().takeIf { p.waitFor() == 0 && it.length == 40 }
        }.getOrNull()
        val core = if (!ours || localBackend) emptyList()
            else nightmare.StagedLibs.coreProblems(corePin.readText(), tree, File(jni, "libstable_diffusion_core.so"))
        val dit = nightmare.StagedLibs.ditProblems(File(kt, "DitEngine.kt").readText(), ditlibs, ours)
        val music = nightmare.StagedLibs.musicProblems(File(kt, "music/MusicEngine.kt").readText(), jni)
        val fused = listOf("series", "series-gpu").flatMap {
            val patches = nightmare.StagedLibs.listedPatches(root, File(root, "backend-patches/dit/$it"))
            nightmare.StagedLibs.fusedProblems(patches, File(kt, "BackendProcess.kt").readText()) +
                nightmare.StagedLibs.snapRefProblems(patches, nightmare.StagedLibs.kotlin(kt))
        }.distinct()
        val msg = buildString {
            if (fused.isNotEmpty()) append("\nThis engine and this app do not fit:\n  ${fused.joinToString("\n  ")}\n")
            if (dit.isNotEmpty()) append("\n$ditlibs does not match DitEngine.SKELS:\n  ${dit.joinToString("\n  ")}\n")
                .append("Fix: pwsh tools/stage_backend.ps1 (it copies them from LocalDream/dit-engine-<pin>/assets/ditlibs), or bash tools/fetch_prebuilt_assets.sh\n")
                .append("A NEW engine pin? Update DitEngine.SKELS in the same commit, and upload the six files beside the engine, under the name in DitEngine.SKELS_ZIP.\n")
            if (music.isNotEmpty()) append("\n$jni does not match MusicEngine.FILES / FLASH_FILES:\n  ${music.joinToString("\n  ")}\n")
                .append("Fix: delete these files (libace_*, libyue_*, libflash_*): the app downloads its music engines. A build that is to carry them: python tools/pack_music_engine.py --stage $jni\n")
            if (core.isNotEmpty()) append("\nThe C++ backend is not the pinned one:\n  ${core.joinToString("\n  ")}\n")
                .append("Fix: pwsh tools/stage_backend.ps1 -FromCI (it stages the CI build of this backend/ and writes app/backend-core.txt; commit that file).\n")
                .append("Testing a backend built here? Add -PlocalBackend.\n")
        }
        if (msg.isNotEmpty()) throw GradleException(msg)
    }
}
tasks.matching { it.name == "preDevBuild" || it.name == "preReleaseBuild" }.configureEach { dependsOn(checkStagedLibs) }

// ⭐ No APK or bundle with ONNX Runtime's own start-up component in it (Onnx.kt): read from the MERGED manifest, where a
// library's parts end up. The unit test reads the debug one; this reads the one that ships.
androidComponents.onVariants { v ->
    val cap = v.name.replaceFirstChar { it.uppercase() }
    val merged = v.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    // ⚠ Not "check…Manifest": the Android plugin has a task of that name, and the whole build then fails to configure.
    val check = tasks.register("refuseLibraryStartupIn$cap") {
        inputs.file(merged)
        doLast {
            val text = merged.get().asFile.readText()
            if ("ai.onnxruntime" in text || "onnxruntime_telemetry" in text) {
                throw GradleException("The merged manifest of ${v.name} holds a component of ONNX Runtime: its telemetry would start with the app. See Onnx.kt and the provider entry in AndroidManifest.xml.")
            }
        }
    }
    tasks.matching { it.name == "assemble$cap" || it.name == "bundle$cap" || it.name == "package$cap" }.configureEach { dependsOn(check) }
}

// ⚠ lintVital runs on every non-debuggable variant, and `dev` is one (the release
// config minus R8). It is the RELEASE gate, not the push gate.
tasks.configureEach {
    if (name.startsWith("lintVital") && name.contains("Dev")) enabled = false
}

// ⭐ The tests' own temp folder, one per worktree, emptied before and after a run (2026-12-31). Conscrypt unpacks a 2.7 MB DLL in every test
// JVM and Windows refuses to delete it while it is loaded: 3,500 copies, 9 GB, lay in %TEMP%, and C: was full again and again.
// Under the system's temp folder and not in build/: Robolectric names folders after the test, and the paths must stay short on Windows.
val testTemp = File(System.getProperty("java.io.tmpdir"), "nm-tests/${rootDir.name}-${Integer.toHexString(rootDir.path.hashCode())}")

/** ⚠ [dir] is internal: a path of this worktree as an input would end the build cache's hits between worktrees. */
class TestTemp(@get:Internal val dir: File) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Djava.io.tmpdir=${dir.path}")
}

/** ⚠ Never follows a link (`File.deleteRecursively` does, and SharedFilesTest makes some). A file in use stays until the next run. */
fun emptyTestTemp() {
    if (!testTemp.exists()) return
    Files.walk(testTemp.toPath()).use { all ->
        all.sorted(Collections.reverseOrder()).forEach { runCatching { Files.delete(it) } }
    }
}

// ⭐⭐ The unit suite in PARALLEL JVMs that are RECYCLED (2026-10-14). One JVM running every class let
// something build up (no single class does it: a bisect over the 54 suspects found none alone) until
// Compose never went idle, and 22 later Compose tests each sat out Espresso's 60 s timeout: 28 minutes
// for a 6-minute suite. A fresh JVM every [forkEvery] classes leaves nothing to build up; three at once
// use the cores (16 GB PC: ~1 GB each beside the 4 GB daemon). `FastIdle` caps any hang at 5 s.
// `-PtestOrder` logs each class as it starts: the way to bisect the next leak.
tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(TestTemp(testTemp))
    doFirst { runCatching { emptyTestTemp() }; testTemp.mkdirs() }
    maxParallelForks = 3
    // ⭐ 28: `tools/test_lanes.py` fills each JVM with classes of one graphics mode, and at 28 both kinds fit with at most 8 Compose classes in
    // each. ⚠ It reads this number: after a change here run it again, or lanes.txt mixes the modes.
    forkEvery = 28
    // ⭐ 2026-12-17, one A/B each on a 55-class run: C1 only (no C2 compile threads, the JVMs live ~60 s and spend it
    // loading classes) 118 s to 102 s; no bytecode verification (a Robolectric sandbox defines thousands of classes
    // through its own loader, and each is verified) 102 s to 93 s.
    // ⚠ C1 only also cuts the JVM's code cache from 240 to 48 MB, and a JVM's 30 classes outgrew it on 2026-12-27: "Out of space in
    // CodeCache for method handle intrinsic" ended Gradle's test loop, and the suite stood still without a word. Reserved, not used.
    jvmArgs("-XX:TieredStopAtLevel=1", "-XX:ReservedCodeCacheSize=192m", "-Xverify:none")
    if (project.hasProperty("testOrder")) testLogging { events("started") }
    // ⭐ What the tests open by path instead of from the class path. Undeclared, a change to only these (a re-recorded
    // golden, a string, an engine patch) left the task "unchanged": Gradle restored the old verdict from its build cache.
    for ((name, dir) in mapOf(
        "goldens" to "src/test/screenshots", "testSources" to "src/test/java", "mainSources" to "src/main/java",
        "resources" to "src/main/res", "enginePatches" to "../backend-patches/dit",
    )) inputs.dir(dir).withPropertyName("read.$name").withPathSensitivity(PathSensitivity.RELATIVE)
}

afterEvaluate {
    val base = tasks.named<Test>("testDebugUnitTest")

    // ⭐ The jars before the four class folders (2026-12-25): a Robolectric sandbox looks up every one of its thousands of
    // library classes on this path itself, and asked Windows for a file in each folder first.
    base.configure {
        val given = classpath
        classpath = files(given.filter { it.name.endsWith(".jar") }, given.filter { !it.name.endsWith(".jar") })
    }

    // ⭐⭐ The ORDER the classes reach the test JVMs (2026-12-17). Gradle gives class number k to worker (k mod 3), fixed in
    // advance, not to whichever worker is free: in the alphabetical order one worker was left with the heavy Compose
    // classes and the other two idle for the last 100 s of a 323 s run. `tools/test_lanes.py` writes `src/test/lanes.txt`
    // from a run's own per-class times (balanced workers, and in each JVM classes of one graphics mode only, so it builds
    // one Android and not two); this copies the compiled classes into one directory per rank, in that order, for Gradle to scan.
    // A class missing from the list still runs (last). Refresh the list after adding or slowing many classes:
    // `python tools/test_lanes.py --check` fails when more than 10 are missing.
    // ⭐⭐ `ResultsFullscreenTest` is the LAST class of all, whatever the list says. It composes the real `HarnessScreen` (sheet window,
    // view model, viewer Dialog), and something it starts outlived it: later Compose classes in its JVM failed "Compose did not get
    // idle" (2026-10-01). It had a task and a JVM of its own for that, 48 s after everything else. Behind the last class no other
    // follows in its JVM; [FastIdle] fails one that does.
    val lanes = file("src/test/lanes.txt")
    run {
        val order = if (lanes.exists()) lanes.readLines().filter { it.isNotBlank() && !it.startsWith("#") } else emptyList()
        val rank = order.withIndex().associate { (i, name) -> name to i }
        val laneRoot = layout.buildDirectory.dir("test-lanes")
        val compiled = base.get().testClassesDirs
        val laned = tasks.register<Sync>("laneTestClasses") {
            from(compiled)
            into(laneRoot)
            includeEmptyDirs = false
            eachFile {
                val outer = relativePath.pathString.removeSuffix(".class").substringBefore('$').replace('/', '.')
                relativePath = RelativePath(true, "%04d".format(if (outer.endsWith(".ResultsFullscreenTest")) order.size + 1 else rank[outer] ?: order.size), *relativePath.segments)
            }
        }
        base.configure {
            testClassesDirs = files((0..order.size + 1).map { laneRoot.get().dir("%04d".format(it)).asFile }).builtBy(laned)
        }
    }
    // ⭐ A full run's per-class times outlive the next filtered run (2026-12-24): a `--tests` rerun replaces the XML
    // folder with its few classes, and the full run's times, which `tools/test_lanes.py` needs, were lost. Each run of
    // 200+ classes, passed or not, is copied to build/test-times/<when>/; the newest 3 are kept. A finalizer, so the
    // test task itself stays as it was (cacheable), and it does nothing when the tests were up to date.
    // ⭐ The PC's clock, free RAM and Defender beside them (`tools/test_load.ps1`): the same code has taken 71 s and 13 min here, and
    // without this nobody could say afterwards whether it was the tests or the machine. Windows only; it never fails a run.
    val load = layout.buildDirectory.file("test-load.csv").get().asFile
    val sampler = rootProject.file("tools/test_load.ps1")
    var sampling: Process? = null
    base.configure {
        doFirst {
            load.delete()
            if (System.getProperty("os.name").startsWith("Windows")) runCatching {
                sampling = ProcessBuilder(
                    "powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", sampler.path,
                    "-Out", load.path, "-Parent", ProcessHandle.current().pid().toString(),
                ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            }
        }
    }
    val keepTimes = tasks.register("keepTestTimes") {
        val xmlDir = base.get().reports.junitXml.outputLocation
        val keptTimes = layout.buildDirectory.dir("test-times")
        doLast {
            runCatching { emptyTestTemp() }
            val sampled = sampling != null
            sampling?.destroy()
            sampling = null
            val xmls = xmlDir.get().asFile.listFiles().orEmpty().filter { it.name.startsWith("TEST-") && it.name.endsWith(".xml") }
            if (xmls.size >= 200) {
                val root = keptTimes.get().asFile
                val into = File(root, SimpleDateFormat("yyyyMMdd-HHmmss").format(Date()))
                into.mkdirs()
                xmls.forEach { it.copyTo(File(into, it.name), overwrite = true) }
                if (sampled && load.exists()) load.copyTo(File(into, "load.csv"), overwrite = true)
                root.listFiles().orEmpty().filter { it.isDirectory }.sortedByDescending { it.name }.drop(3).forEach { it.deleteRecursively() }
            }
        }
    }
    base.configure { finalizedBy(keepTimes) }
}
