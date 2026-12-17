package horizon.observatory.acquisition.service

import org.junit.Assert.assertEquals
import org.junit.Test

class ObservatoryServiceStartPolicyTest {
    @Test
    fun stopRequestedDuringStartStopsTheSessionAfterInitialization() {
        assertEquals(
            ObservatoryServiceStartPolicy.PostStartAction.STOP_SESSION,
            ObservatoryServiceStartPolicy.postStartAction(stopRequested = true, sessionActive = true)
        )
    }

    @Test
    fun stopRequestedBeforeSessionCreationStopsTheServiceAfterStartAborts() {
        assertEquals(
            ObservatoryServiceStartPolicy.PostStartAction.STOP_SERVICE,
            ObservatoryServiceStartPolicy.postStartAction(stopRequested = true, sessionActive = false)
        )
    }

    @Test
    fun ordinaryStartContinuesWhenNoStopWasRequested() {
        assertEquals(
            ObservatoryServiceStartPolicy.PostStartAction.CONTINUE,
            ObservatoryServiceStartPolicy.postStartAction(stopRequested = false, sessionActive = true)
        )
    }

    @Test
    fun restartIsDeferredUntilShutdownCompletes() {
        assertEquals(
            true,
            ObservatoryServiceStartPolicy.shouldRestartAfterStop(
                shutdownCompleted = true,
                restartRequested = true
            )
        )
        assertEquals(
            false,
            ObservatoryServiceStartPolicy.shouldRestartAfterStop(
                shutdownCompleted = false,
                restartRequested = true
            )
        )
    }

    @Test
    fun explicitRecoveryActionNeverRequestsObservationStart() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.RECOVER_ONLY,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_RECOVER_STALE_SESSIONS,
                recoveryOnlyPending = false,
                continuityEnabled = true,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun recoveryOnlyPendingNullIntentCannotRestartObservation() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.RECOVER_ONLY,
            ObservatoryServiceStartPolicy.decide(
                action = null,
                recoveryOnlyPending = true,
                continuityEnabled = true,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun ordinaryNullIntentStillRestartsEnabledContinuityWhenNoRecoveryIsPending() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.START_OBSERVING,
            ObservatoryServiceStartPolicy.decide(
                action = null,
                recoveryOnlyPending = false,
                continuityEnabled = true,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun explicitStartIsBlockedWhileRecoveryOnlyLatchIsPending() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.IGNORE,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_START,
                recoveryOnlyPending = true,
                continuityEnabled = true,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun explicitStartWithoutRecoveryLatchRequestsObservationStart() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.START_OBSERVING,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_START,
                recoveryOnlyPending = false,
                continuityEnabled = false,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun unrelatedServiceActionsPassThroughWhenRecoveryIsNotPending() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.PASS_THROUGH,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_EXPORT,
                recoveryOnlyPending = false,
                continuityEnabled = true,
                sessionActive = false,
                startPending = false
            )
        )
    }

    @Test
    fun recoveryOnlyRequestCannotStopOrReplaceAnActiveSession() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.IGNORE,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_RECOVER_STALE_SESSIONS,
                recoveryOnlyPending = false,
                continuityEnabled = true,
                sessionActive = true,
                startPending = false
            )
        )
    }

    @Test
    fun recoveryOnlyRequestCannotRaceAnAcceptedSessionStart() {
        assertEquals(
            ObservatoryServiceStartPolicy.Disposition.IGNORE,
            ObservatoryServiceStartPolicy.decide(
                action = ObservatoryService.ACTION_RECOVER_STALE_SESSIONS,
                recoveryOnlyPending = false,
                continuityEnabled = true,
                sessionActive = false,
                startPending = true
            )
        )
    }
}
