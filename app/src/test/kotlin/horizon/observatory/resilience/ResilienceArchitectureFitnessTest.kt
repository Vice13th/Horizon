package horizon.observatory.resilience

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Architecture fitness functions: the layering, determinism and manifest non-negotiables of the
 * resilience pipeline, enforced as tests so a later change cannot erode them silently.
 *
 * Layers: the pure core (everything in this package except the declared glue) takes time only from the
 * observations it is fed, so replay is deterministic and JVM-testable. Android types live only in the
 * declared glue files. A new glue file must be registered here on purpose.
 */
class ResilienceArchitectureFitnessTest {
    private val androidGlue = setOf(
        "ResilientLocationProvider.kt",
        "ResilienceModeControllers.kt",
        "ConstellationNavDecoder.kt",
        "EmergencyDeadReckoningProcess.kt"
    )
    private val coroutineGlue = setOf("ContinuityStatusHub.kt")

    private fun resilienceDir(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            for (rel in listOf("app/src/main/kotlin", "src/main/kotlin")) {
                val f = File(d, "$rel/horizon/observatory/resilience")
                if (f.isDirectory) return f
            }
            d = d.parentFile
        }
        throw AssertionError("resilience source directory not found from ${System.getProperty("user.dir")}")
    }

    private fun files(): List<File> = resilienceDir().listFiles { f -> f.extension == "kt" }!!.sortedBy { it.name }

    private fun code(f: File): String = f.readText().removePrefix("\uFEFF")
        .replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("//[^\\n]*"), "")

    private fun manifestFile(): File =
        File(resilienceDir().parentFile.parentFile.parentFile.parentFile, "AndroidManifest.xml")

    private fun manifest(): String = manifestFile().readText()

    @Test fun scanActuallyFindsTheCore() = assertTrue(files().size >= 14)

    @Test fun androidImportsStayInDeclaredGlue() {
        val offenders = files().filter { Regex("^import androidx?\\.", RegexOption.MULTILINE).containsMatchIn(code(it)) }
            .map { it.name }.filterNot { it in androidGlue }
        assertTrue("Android imports outside declared glue: $offenders", offenders.isEmpty())
    }

    @Test fun coroutineImportsStayInDeclaredGlue() {
        val offenders = files().filter { Regex("^import kotlinx\\.coroutines", RegexOption.MULTILINE).containsMatchIn(code(it)) }
            .map { it.name }.filterNot { it in coroutineGlue }
        assertTrue("Coroutine imports outside declared glue: $offenders", offenders.isEmpty())
    }

    @Test fun pureCoreReadsNoClockAndNoRandomness() {
        val forbidden = listOf(
            "System.currentTimeMillis", "System.nanoTime", "SystemClock", "Instant.now", "LocalDateTime.now",
            "Math.random", "kotlin.random", "java.util.Random", "TimestampEngine", "Date()"
        )
        val hits = files().filter { it.name !in androidGlue && it.name !in coroutineGlue }
            .flatMap { f -> forbidden.filter { code(f).contains(it) }.map { "${f.name}: $it" } }
        assertTrue("Pure core must take time only from observations: $hits", hits.isEmpty())
    }

    @Test fun locationFixSourceDeclaresItsElapsedRealtimeTimestampDomain() {
        val appRoot = manifestFile().parentFile.parentFile.parentFile
        val source = File(appRoot, "src/main/kotlin/horizon/observatory/acquisition/gnss/LocationFixSource.kt").readText()
        assertTrue(
            "Location.elapsedRealtimeNanos must be tagged with its Android elapsed-realtime clock domain",
            source.contains("timestampDomain = TimestampDomain.ANDROID_ELAPSED_REALTIME_NANOS")
        )
    }
    @Test fun serviceCompletesCrashRecoveryBeforeCreatingANewSession() {
        val service = File(resilienceDir().parentFile, "acquisition/service/ObservatoryService.kt").readText()
        val recoveryQuery = service.indexOf("repository.recoverUnclosedSessions()")
        val recoveryComplete = service.indexOf("sessionRecoveryReady.complete(Unit)", recoveryQuery)
        val awaitRecovery = service.indexOf("sessionRecoveryReady.await()")
        val createSession = service.indexOf("repository.createSession()", awaitRecovery)
        assertTrue("recovery query must exist", recoveryQuery >= 0)
        assertTrue("recovery must signal readiness after the recovery loop", recoveryComplete > recoveryQuery)
        assertTrue("new session creation must wait for completed recovery", awaitRecovery >= 0 && createSession > awaitRecovery)
    }
    @Test fun noBackgroundLocationPermission() = assertFalse(manifest().contains("ACCESS_BACKGROUND_LOCATION"))

    @Test fun observatoryServiceIsNotExported() {
        val service = Regex("<service[\\s\\S]*?/>").find(manifest())!!.value
        assertTrue(service.contains("ObservatoryService"))
        assertTrue(service.contains("android:exported=\"false\""))
    }

    @Test fun providerIsPermissionGated_readOnly_andNotGrantable() {
        val provider = Regex("<provider[\\s\\S]*?/>").find(manifest())!!.value
        val permission = Regex("<permission[^>]*READ_RESILIENT_LOCATION[^>]*/>").find(manifest())!!.value
        assertTrue(provider.contains("android:readPermission=\"\${applicationId}.permission.READ_RESILIENT_LOCATION\""))
        assertTrue(permission.contains("android:protectionLevel=\"signature\""))
        assertFalse(permission.contains("android:protectionLevel=\"normal\""))
        assertFalse(provider.contains("writePermission"))
        assertTrue(provider.contains("android:grantUriPermissions=\"false\""))
    }

    @Test fun onlyLauncherActivityAndProviderAreExported() =
        assertEquals(2, Regex("android:exported=\"true\"").findAll(manifest()).count())

    @Test fun canonicalInstallIdentityIsUniqueAndDoesNotExposeLegacyVariants() {
        val project = manifestFile().parentFile.parentFile.parentFile.parentFile
        val build = File(project, "app/build.gradle.kts").readText()
        val text = build.replace(" ", "")
        assertTrue(text.contains("applicationId=\"horizon.observatory.v2\""))
        assertTrue(text.contains("versionCode=3"))
        assertTrue(text.contains("versionName=\"2.0.0-alpha.2\""))
        assertFalse(text.contains("create(\"ts\")"))
        assertFalse(text.contains("create(\"t1\")"))
        assertFalse(text.contains("tsImplementation"))
        assertFalse(text.contains("t1Implementation"))
        assertFalse(text.contains("applicationIdSuffix=\".parallel\""))
        assertFalse(text.contains("manifestPlaceholders[\"resilientLocationAuthority\"]"))
        assertFalse(text.contains("manifestPlaceholders[\"resilientLocationReadPermission\"]"))
    }

    @Test fun providerIdentityIsUniqueForReleaseAndDebug() {
        val releasePackage = "horizon.observatory.v2"
        val debugPackage = "horizon.observatory.v2.debug"
        assertEquals("horizon.observatory.v2.resilient-location", ResilientLocationStore.authorityForPackage(releasePackage))
        assertEquals("horizon.observatory.v2.debug.resilient-location", ResilientLocationStore.authorityForPackage(debugPackage))
        assertEquals("horizon.observatory.v2.permission.READ_RESILIENT_LOCATION", ResilientLocationStore.readPermissionForPackage(releasePackage))
        assertEquals("horizon.observatory.v2.debug.permission.READ_RESILIENT_LOCATION", ResilientLocationStore.readPermissionForPackage(debugPackage))
        assertNotEquals(ResilientLocationStore.authorityForPackage(releasePackage), ResilientLocationStore.authorityForPackage(debugPackage))
        assertNotEquals(ResilientLocationStore.readPermissionForPackage(releasePackage), ResilientLocationStore.readPermissionForPackage(debugPackage))
    }

    @Test fun v2BuildUsesHorizonBrandAndIconSplash() {
        val project = manifestFile().parentFile.parentFile.parentFile.parentFile
        val build = File(project, "app/build.gradle.kts").readText().replace(" ", "")
        assertTrue(build.contains("manifestPlaceholders[\"appLabel\"]=\"HorizonObservatory2\""))
        assertTrue(build.contains("manifestPlaceholders[\"appIcon\"]=\"@mipmap/ic_launcher\""))
        assertTrue(build.contains("manifestPlaceholders[\"appRoundIcon\"]=\"@mipmap/ic_launcher_round\""))
        assertTrue(build.contains("manifestPlaceholders[\"appTheme\"]=\"@style/Theme.Horizon.Starting\""))
        assertFalse(build.contains("horizon.observatory.parallel"))
        val manifestText = manifest()
        assertTrue(manifestText.contains("\${applicationId}.resilient-location"))
        assertTrue(manifestText.contains("\${applicationId}.permission.READ_RESILIENT_LOCATION"))
    }

    @Test fun serviceHasASinglePublicationPath_throughTheGate() {
        val service = code(File(resilienceDir().parentFile, "acquisition/service/ObservatoryService.kt"))
        assertEquals("exactly one store.publish call", 1, Regex("resilientLocationStore\\.publish\\(").findAll(service).count())
        assertTrue(service.contains("publishGate.decide("))
    }
}
