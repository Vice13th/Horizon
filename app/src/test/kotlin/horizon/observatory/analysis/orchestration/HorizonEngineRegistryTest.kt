package horizon.observatory.analysis.orchestration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonEngineRegistryTest {
    @Test
    fun registryContainsOnlyFiveApplicationDomainsAndNoExternalOrDeviceRuntime() {
        val engines = HorizonEngineRegistry.engines
        val expectedIds = setOf(
            HorizonEngineId.GNSS_CORE,
            HorizonEngineId.ORBIT_CORE,
            HorizonEngineId.FUSION,
            HorizonEngineId.NEURAL_LAB,
            HorizonEngineId.MASTER_SOLVER_FVE
        )
        assertEquals(5, engines.size)
        assertEquals(expectedIds, engines.map { it.id }.toSet())
        assertEquals(HorizonEngineRegistry.allIds(), engines.map { it.id }.toSet())
        assertEquals(
            setOf(HorizonEngineRuntime.ANDROID_IN_PROCESS, HorizonEngineRuntime.ANDROID_LIBRARY, HorizonEngineRuntime.PYTHON_HOST),
            HorizonEngineRuntime.values().toSet()
        )
        assertEquals(
            setOf(
                HorizonEngineReadiness.IN_APK_INTEGRATED,
                HorizonEngineReadiness.MODULE_PRESENT_PANEL_PENDING,
                HorizonEngineReadiness.SHADOW_ONLY,
                HorizonEngineReadiness.HOST_RUNTIME_REQUIRED
            ),
            HorizonEngineReadiness.values().toSet()
        )
    }

    @Test
    fun fusionIsTheOnlyDeclaredDependentEngineAndDependsOnGnssCore() {
        val dependent = HorizonEngineRegistry.engines.filter { it.dependencies.isNotEmpty() }
        assertEquals(1, dependent.size)
        assertEquals(HorizonEngineId.FUSION, dependent.single().id)
        assertEquals(setOf(HorizonEngineId.GNSS_CORE), dependent.single().dependencies)
    }

    @Test
    fun allEnginePlanOrdersGnssBeforeFusionAndDefersNonEmbeddedRuntimes() {
        val plan = HorizonEnginePipelinePlanner.plan(HorizonEngineRegistry.allIds())
        assertTrue(plan.topologyValid)
        assertTrue(plan.executionOrder.indexOf(HorizonEngineId.GNSS_CORE) <
            plan.executionOrder.indexOf(HorizonEngineId.FUSION))
        assertEquals(listOf(HorizonEngineId.GNSS_CORE, HorizonEngineId.FUSION), plan.inApkIntegrated)
        assertTrue(plan.deferredAdapters.contains(HorizonEngineId.MASTER_SOLVER_FVE))

        assertFalse(plan.dispatchPerformed)
    }

    @Test
    fun fusionSelectedWithoutGnssReportsMissingDependency() {
        val plan = HorizonEnginePipelinePlanner.plan(setOf(HorizonEngineId.FUSION))
        assertFalse(plan.topologyValid)
        assertEquals(setOf(HorizonEngineId.GNSS_CORE), plan.missingDependencies[HorizonEngineId.FUSION])
    }

    @Test
    fun independentEnginePlanIsDeterministic() {
        val selected = setOf(
            HorizonEngineId.ORBIT_CORE,
            HorizonEngineId.NEURAL_LAB
        )
        val first = HorizonEnginePipelinePlanner.plan(selected)
        repeat(20) {
            assertEquals(first, HorizonEnginePipelinePlanner.plan(selected))
        }
        assertEquals(
            listOf(
                HorizonEngineId.ORBIT_CORE,
                HorizonEngineId.NEURAL_LAB
            ),
            first.executionOrder
        )
    }

    @Test
    fun emptySelectionProducesAnEmptyValidPlan() {
        val plan = HorizonEnginePipelinePlanner.plan(emptySet())
        assertTrue(plan.topologyValid)
        assertTrue(plan.executionOrder.isEmpty())
        assertTrue(plan.inApkIntegrated.isEmpty())
        assertTrue(plan.deferredAdapters.isEmpty())
    }

    @Test
    fun neuralLabRemainsIndependentFromFusion() {
        val neural = HorizonEngineRegistry.get(HorizonEngineId.NEURAL_LAB)
        val fusion = HorizonEngineRegistry.get(HorizonEngineId.FUSION)
        assertTrue(neural.dependencies.isEmpty())
        assertFalse(neural.dependencies.contains(fusion.id))
        assertEquals(HorizonEngineReadiness.SHADOW_ONLY, neural.readiness)
        assertEquals(setOf(HorizonEngineId.GNSS_CORE), fusion.dependencies)
    }
}