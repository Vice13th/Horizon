package horizon.observatory.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import horizon.observatory.analysis.orchestration.HorizonEngineDescriptor
import horizon.observatory.analysis.orchestration.HorizonEngineId
import horizon.observatory.analysis.orchestration.HorizonEnginePipelinePlan
import horizon.observatory.analysis.orchestration.HorizonEnginePipelinePlanner
import horizon.observatory.analysis.orchestration.HorizonEngineReadiness
import horizon.observatory.analysis.orchestration.HorizonEngineRegistry

@Composable
fun EngineControlCenterScreen(
    sessionActive: Boolean,
    observationCount: Int,
    fusionState: String,
    fusionSnapshotAvailable: Boolean,
    onNavigate: (Int) -> Unit
) {
    var validatedPlan by remember { mutableStateOf<HorizonEnginePipelinePlan?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = HorizonColors.instrument, contentColor = HorizonColors.text)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("HORIZON APPLICATION ENGINE CATALOG", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Five application processing domains. Each engine keeps its own implementation and explicit input/output contract; this screen validates dependencies but does not execute engines.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "LIVE SESSION: ${if (sessionActive) "ACTIVE" else "IDLE"}  •  OBSERVATIONS: $observationCount",
                    style = MaterialTheme.typography.labelMedium,
                    color = HorizonColors.observed
                )
                Text(
                    "FUSION: $fusionState  •  COMMITTED SNAPSHOT: ${if (fusionSnapshotAvailable) "AVAILABLE" else "NOT AVAILABLE"}",
                    style = MaterialTheme.typography.labelMedium
                )
                Button(
                    onClick = {
                        validatedPlan = HorizonEnginePipelinePlanner.plan(HorizonEngineRegistry.allIds())
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("VALIDATE APPLICATION DEPENDENCIES")
                }
                Text(
                    "Validation builds a deterministic dependency plan only. It does not execute engines or start sensors, inference, host Python, providers or network calls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HorizonColors.muted
                )
            }
        }

        validatedPlan?.let { PipelinePlanCard(it) }

        Text("INDEPENDENT ENGINE PANELS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        HorizonEngineRegistry.engines.forEach { engine ->
            val dynamicState = when (engine.id) {
                HorizonEngineId.GNSS_CORE -> if (sessionActive) "SESSION ACTIVE" else "INTEGRATED / IDLE"
                HorizonEngineId.FUSION -> "$fusionState / ${if (fusionSnapshotAvailable) "SNAPSHOT AVAILABLE" else "NO SNAPSHOT"}"
                HorizonEngineId.NEURAL_LAB -> "INTEGRATED / NO VALIDATED MODEL"
                HorizonEngineId.MASTER_SOLVER_FVE -> "HOST PYTHON / NOT IN APK"
                HorizonEngineId.ORBIT_CORE -> "MODULE PRESENT / PANEL PENDING"
            }
            EnginePanelCard(engine, dynamicState, onNavigate)
        }

        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = HorizonColors.surface, contentColor = HorizonColors.text)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SHARED ENGINE GOVERNANCE", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("Every future engine result must retain engine ID, schema version, input snapshot identity, time domain, source provenance, uncertainty/availability and algorithm version.")
                Text("No universal reliability score, fused PVT/INS, active neural inference or emergency transport is manufactured by this integration shell.")
                Text("Research/data workspaces and HCRS continuity remain supporting systems, not additional compute engines.")
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = HorizonColors.surface, contentColor = HorizonColors.text)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SCIENCE & RESEARCH WORKSPACE", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("Open the Science Hub for Orbital Systems. Neural intake and decision panels are integrated into Fusion.")
                OutlinedButton(onClick = { onNavigate(17) }, modifier = Modifier.fillMaxWidth()) {
                    Text("OPEN SCIENCE HUB")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun EnginePanelCard(
    engine: HorizonEngineDescriptor,
    dynamicState: String,
    onNavigate: (Int) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = HorizonColors.surface, contentColor = HorizonColors.text)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(engine.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(readinessLabel(engine.readiness), style = MaterialTheme.typography.labelSmall, color = HorizonColors.observed)
            }
            Text("RUNTIME: ${engine.runtime.name.replace('_', ' ')}", style = MaterialTheme.typography.labelSmall)
            Text("STATE: $dynamicState", style = MaterialTheme.typography.labelMedium)
            Text("INPUT: ${engine.inputContract}", style = MaterialTheme.typography.bodySmall)
            Text("OUTPUT: ${engine.outputContract}", style = MaterialTheme.typography.bodySmall)
            Text(engine.limitation, style = MaterialTheme.typography.bodySmall, color = HorizonColors.muted)
            engine.route?.let { route ->
                OutlinedButton(onClick = { onNavigate(route) }, modifier = Modifier.fillMaxWidth()) {
                    Text("OPEN ${engine.shortTitle.uppercase()} PANEL")
                }
            } ?: Text(
                "NO IN-APK ACTION — this engine requires its separate host runtime.",
                style = MaterialTheme.typography.labelSmall,
                color = HorizonColors.muted
            )
        }
    }
}

@Composable
private fun PipelinePlanCard(plan: HorizonEnginePipelinePlan) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = HorizonColors.canvas, contentColor = HorizonColors.text)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("ENGINE DEPENDENCY PLAN", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = HorizonColors.observed)
            Text("TOPOLOGY: ${if (plan.topologyValid) "VALID" else "MISSING DEPENDENCIES"}")
            Text("ORDER: ${plan.executionOrder.joinToString(" → ") { HorizonEngineRegistry.get(it).shortTitle }}")
            Text("IN-APK INTEGRATION: ${plan.inApkIntegrated.joinToString { HorizonEngineRegistry.get(it).shortTitle }}")
            Text("DEFERRED ADAPTERS: ${plan.deferredAdapters.joinToString { HorizonEngineRegistry.get(it).shortTitle }}")
            plan.missingDependencies.forEach { (engine, missing) ->
                Text("${HorizonEngineRegistry.get(engine).shortTitle} requires ${missing.joinToString { HorizonEngineRegistry.get(it).shortTitle }}")
            }
            Text("DISPATCH: NOT PERFORMED — this is a validated plan, not an execution receipt.")
        }
    }
}

private fun readinessLabel(readiness: HorizonEngineReadiness): String = when (readiness) {
    HorizonEngineReadiness.IN_APK_INTEGRATED -> "IN APK"
    HorizonEngineReadiness.MODULE_PRESENT_PANEL_PENDING -> "PANEL PENDING"
    HorizonEngineReadiness.SHADOW_ONLY -> "SHADOW"
    HorizonEngineReadiness.HOST_RUNTIME_REQUIRED -> "HOST ONLY"
}
