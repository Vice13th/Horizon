package horizon.observatory.analysis.orchestration

/** Stable identity of each processing domain exposed by the Horizon application. */
enum class HorizonEngineId {
    GNSS_CORE, ORBIT_CORE, FUSION, NEURAL_LAB, MASTER_SOLVER_FVE
}

enum class HorizonEngineRuntime {
    ANDROID_IN_PROCESS, ANDROID_LIBRARY, PYTHON_HOST
}

enum class HorizonEngineReadiness {
    IN_APK_INTEGRATED, MODULE_PRESENT_PANEL_PENDING, SHADOW_ONLY, HOST_RUNTIME_REQUIRED
}

data class HorizonEngineDescriptor(
    val id: HorizonEngineId,
    val title: String,
    val shortTitle: String,
    val runtime: HorizonEngineRuntime,
    val readiness: HorizonEngineReadiness,
    val route: Int?,
    val dependencies: Set<HorizonEngineId>,
    val inputContract: String,
    val outputContract: String,
    val limitation: String
)

/**
 * Descriptive registry only. It never constructs, starts or executes engine implementations.
 * The app module is the composition root; engine modules remain independent.
 */
object HorizonEngineRegistry {
    val engines: List<HorizonEngineDescriptor> = listOf(
        HorizonEngineDescriptor(
            id = HorizonEngineId.GNSS_CORE,
            title = "GNSS Observatory Core",
            shortTitle = "GNSS Core",
            runtime = HorizonEngineRuntime.ANDROID_IN_PROCESS,
            readiness = HorizonEngineReadiness.IN_APK_INTEGRATED,
            route = 1,
            dependencies = emptySet(),
            inputContract = "Android GNSS/Location observations and committed session snapshot",
            outputContract = "Provider fix and versioned analysis snapshot with source provenance",
            limitation = "Raw-to-PVT scientific qualification remains open; no accuracy claim is implied."
        ),
        HorizonEngineDescriptor(
            id = HorizonEngineId.ORBIT_CORE,
            title = "OrbitCore / Propagation",
            shortTitle = "OrbitCore",
            runtime = HorizonEngineRuntime.ANDROID_LIBRARY,
            readiness = HorizonEngineReadiness.MODULE_PRESENT_PANEL_PENDING,
            route = 18,
            dependencies = emptySet(),
            inputContract = "Time-tagged orbital elements and propagation request",
            outputContract = "Propagated state in a declared frame and epoch",
            limitation = "The library/bridge is present, but the current Orbital Systems screen is a placeholder; no live pipeline adapter is claimed."
        ),
        HorizonEngineDescriptor(
            id = HorizonEngineId.FUSION,
            title = "Fusion Engine",
            shortTitle = "Fusion",
            runtime = HorizonEngineRuntime.ANDROID_IN_PROCESS,
            readiness = HorizonEngineReadiness.IN_APK_INTEGRATED,
            route = 12,
            dependencies = setOf(HorizonEngineId.GNSS_CORE),
            inputContract = "Existing immutable committed session evidence and source summaries",
            outputContract = "Versioned Fusion diagnostics, bounded decision tensor, and separately labelled advisory panels",
            limitation = "Fusion remains diagnostics-only; no active neural model, qualified GNSS/INS estimator, or calibrated accuracy claim is available."
        ),
        HorizonEngineDescriptor(
            id = HorizonEngineId.NEURAL_LAB,
            title = "Neural Lab",
            shortTitle = "Neural Decision",
            runtime = HorizonEngineRuntime.ANDROID_IN_PROCESS,
            readiness = HorizonEngineReadiness.SHADOW_ONLY,
            route = 12,
            dependencies = setOf(HorizonEngineId.FUSION),
            inputContract = "Versioned feature tensor derived only from the same immutable committed Fusion window; optional CSV intake remains separate research context",
            outputContract = "Separate advisory decision panels with explicit abstention, model readiness, and accuracy/error limitations",
            limitation = "No validated inference runtime, model asset, labeled evaluation set, or calibration receipt is available; learned inference remains unavailable."
        ),
        HorizonEngineDescriptor(
            id = HorizonEngineId.MASTER_SOLVER_FVE,
            title = "Master-Solver / FVE",
            shortTitle = "Master-Solver",
            runtime = HorizonEngineRuntime.PYTHON_HOST,
            readiness = HorizonEngineReadiness.HOST_RUNTIME_REQUIRED,
            route = null,
            dependencies = emptySet(),
            inputContract = "Host task contract, bounded input bundle and provenance",
            outputContract = "Structured solve/evidence/verification receipt",
            limitation = "Canonical Python runtime remains on the host; no Python runtime or provider credentials are bundled in this APK."
        ),
    )

    private val byId = engines.associateBy { it.id }

    fun get(id: HorizonEngineId): HorizonEngineDescriptor =
        requireNotNull(byId[id]) { "Unknown Horizon engine: $id" }

    fun allIds(): Set<HorizonEngineId> = engines.mapTo(linkedSetOf()) { it.id }
}

data class HorizonEnginePipelinePlan(
    val requestedEngines: List<HorizonEngineId>,
    val executionOrder: List<HorizonEngineId>,
    val missingDependencies: Map<HorizonEngineId, Set<HorizonEngineId>>,
    val inApkIntegrated: List<HorizonEngineId>,
    val deferredAdapters: List<HorizonEngineId>
) {
    val topologyValid: Boolean
        get() = missingDependencies.isEmpty()

    /** A topology plan is not an execution receipt. */
    val dispatchPerformed: Boolean = false
}

object HorizonEnginePipelinePlanner {
    fun plan(selected: Set<HorizonEngineId>): HorizonEnginePipelinePlan {
        val registryOrder = HorizonEngineRegistry.engines
            .mapIndexed { index, item -> item.id to index }.toMap()
        val requested = HorizonEngineRegistry.engines.map { it.id }.filter { it in selected }

        val missing = requested.mapNotNull { id ->
            val absent = HorizonEngineRegistry.get(id).dependencies - selected
            if (absent.isEmpty()) null else id to absent
        }.toMap()

        val visited = mutableSetOf<HorizonEngineId>()
        val visiting = mutableSetOf<HorizonEngineId>()
        val ordered = mutableListOf<HorizonEngineId>()

        fun visit(id: HorizonEngineId) {
            if (id in visited) return
            check(visiting.add(id)) { "Engine dependency cycle at $id" }
            HorizonEngineRegistry.get(id).dependencies
                .filter { it in selected }
                .sortedBy { registryOrder[it] ?: Int.MAX_VALUE }
                .forEach(::visit)
            visiting.remove(id)
            visited.add(id)
            ordered += id
        }

        requested.forEach(::visit)

        val integrated = ordered.filter {
            HorizonEngineRegistry.get(it).readiness == HorizonEngineReadiness.IN_APK_INTEGRATED
        }
        val deferred = ordered.filterNot { it in integrated }

        return HorizonEnginePipelinePlan(
            requestedEngines = requested,
            executionOrder = ordered,
            missingDependencies = missing,
            inApkIntegrated = integrated,
            deferredAdapters = deferred
        )
    }
}
