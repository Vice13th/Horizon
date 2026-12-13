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
    fun fusionAndNeuralDecisionDependenciesAreDeclared() {
        val dependent = HorizonEngineRegistry.engines.filter { it.dependencies.isNotEmpty() }
        assertEquals(2, dependent.size)
        assertEquals(setOf(HorizonEngineId.GNSS_CORE), HorizonEngineRegistry.get(HorizonEngineId.FUSION).dependencies)
        assertEquals(setOf(HorizonEngineId.FUSION), HorizonEngineRegistry.get(HorizonEngineId.NEURAL_LAB).dependencies)
    }

    @Test
    fun allEnginePlanOrdersGnssBeforeFusionAndDefersNonEmbeddedRuntimes() {
        val plan = HorizonEnginePipelinePlanner.plan(HorizonEngineRegistry.allIds())
        assertTrue(plan.topologyValid)
        assertTrue(plan.executionOrder.indexOf(HorizonEngineId.GNSS_CORE) <
            plan.executionOrder.indexOf(HorizonEngineId.FUSION))
        assertTrue(plan.executionOrder.indexOf(HorizonEngineId.FUSION) <
            plan.executionOrder.indexOf(HorizonEngineId.NEURAL_LAB))
        assertEquals(listOf(HorizonEngineId.GNSS_CORE, HorizonEngineId.FUSION), plan.inApkIntegrated)
        assertTrue(plan.deferredAdapters.contains(HorizonEngineId.NEURAL_LAB))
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
            HorizonEngineId.MASTER_SOLVER_FVE
        )
        val first = HorizonEnginePipelinePlanner.plan(selected)
        repeat(20) {
            assertEquals(first, HorizonEnginePipelinePlanner.plan(selected))
        }
        assertEquals(
            listOf(
                HorizonEngineId.ORBIT_CORE,
                HorizonEngineId.MASTER_SOLVER_FVE
            ),
            first.executionOrder
        )
    }

    @Test
    fun neuralDecisionWithoutFusionReportsMissingCommittedEvidenceDependency() {
        val plan = HorizonEnginePipelinePlanner.plan(setOf(HorizonEngineId.NEURAL_LAB))
        assertFalse(plan.topologyValid)
        assertEquals(setOf(HorizonEngineId.FUSION), plan.missingDependencies[HorizonEngineId.NEURAL_LAB])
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
    fun neuralDecisionRunsAfterFusionOnTheUnifiedRoute() {
        val neural = HorizonEngineRegistry.get(HorizonEngineId.NEURAL_LAB)
        val fusion = HorizonEngineRegistry.get(HorizonEngineId.FUSION)
        assertEquals(setOf(fusion.id), neural.dependencies)
        assertEquals(fusion.route, neural.route)
        assertEquals(HorizonEngineReadiness.SHADOW_ONLY, neural.readiness)
        assertEquals(setOf(HorizonEngineId.GNSS_CORE), fusion.dependencies)
    }
}