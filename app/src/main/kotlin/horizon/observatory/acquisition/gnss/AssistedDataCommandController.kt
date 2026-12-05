package horizon.observatory.acquisition.gnss

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat

/**
 * Sends a provider-specific best-effort PSDS injection request.
 * Android's public API does not expose whether assistance was downloaded or consumed.
 * The sendExtraCommand Boolean return is not a completion receipt.
 */
class AssistedDataCommandController(private val context: Context) {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun lastAttemptUtcMs(): Long? =
        preferences.getLong(KEY_LAST_ATTEMPT_UTC_MS, 0L).takeIf { it > 0L }

    fun requestPsdsInjection(nowUtcMs: Long = System.currentTimeMillis()): AssistedDataRequestResult {
        val kind = AssistedDataRequestKind.PSDS_INJECTION
        if (nowUtcMs <= 0L) {
            return AssistedDataRequestResult(
                kind,
                AssistedDataRequestStatus.POLICY_STORAGE_FAILED,
                nowUtcMs,
                detail = "Invalid wall-clock timestamp; no provider command was sent."
            )
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return AssistedDataRequestResult(kind, AssistedDataRequestStatus.PERMISSION_DENIED, nowUtcMs,
                detail = "Fine location permission is required; no command was sent.")
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return AssistedDataRequestResult(kind, AssistedDataRequestStatus.PROVIDER_UNAVAILABLE, nowUtcMs,
                detail = "LocationManager is unavailable; no command was sent.")
        val provider = LocationManager.GPS_PROVIDER
        val enabled = runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        if (!enabled) {
            return AssistedDataRequestResult(kind, AssistedDataRequestStatus.PROVIDER_DISABLED, nowUtcMs,
                detail = "GPS provider is disabled; no command was sent.")
        }

        val lastAttempt = runCatching { lastAttemptUtcMs() }.getOrElse {
            return AssistedDataRequestResult(
                kind,
                AssistedDataRequestStatus.POLICY_STORAGE_FAILED,
                nowUtcMs,
                detail = "The persisted PSDS cooldown state could not be read; request withheld."
            )
        }
        val cooldownRemaining = AssistedDataRequestPolicy.cooldownRemainingMs(nowUtcMs, lastAttempt)
        if (cooldownRemaining != null) {
            val detail = if (cooldownRemaining == Long.MAX_VALUE) {
                "System wall clock is earlier than the previous attempt; request withheld to avoid bypassing cooldown."
            } else {
                val minutes = (cooldownRemaining + 59_999L) / 60_000L
                "Persistent 30-minute cooldown active; retry in approximately $minutes minute(s). No command was sent."
            }
            return AssistedDataRequestResult(
                kind,
                AssistedDataRequestStatus.COOLDOWN_ACTIVE,
                nowUtcMs,
                detail = detail,
                lastProviderAttemptUtcMs = lastAttempt
            )
        }

        val persisted = runCatching {
            preferences.edit().putLong(KEY_LAST_ATTEMPT_UTC_MS, nowUtcMs).commit()
        }.getOrDefault(false)
        if (!persisted) {
            return AssistedDataRequestResult(
                kind,
                AssistedDataRequestStatus.POLICY_STORAGE_FAILED,
                nowUtcMs,
                detail = "The cooldown timestamp could not be saved; no provider command was sent."
            )
        }

        return try {
            val returnValue = manager.sendExtraCommand(provider, kind.androidCommand, null)
            AssistedDataRequestResult(
                kind = kind,
                status = AssistedDataRequestStatus.REQUEST_ATTEMPTED_UNVERIFIED,
                attemptedAtUtcMs = nowUtcMs,
                providerReturnValue = returnValue,
                detail = "PSDS injection request attempted. Android exposes no app-verifiable completion state; provider return value is not proof that data was refreshed."
            )
        } catch (security: SecurityException) {
            AssistedDataRequestResult(kind, AssistedDataRequestStatus.COMMAND_EXCEPTION, nowUtcMs,
                detail = "Platform denied the provider command after an attempt was recorded; assistance refresh is unverified.")
        } catch (failure: RuntimeException) {
            AssistedDataRequestResult(kind, AssistedDataRequestStatus.COMMAND_EXCEPTION, nowUtcMs,
                detail = "Provider command failed: ${failure.javaClass.simpleName}. Assistance refresh is unverified.")
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "horizon_assisted_data_policy"
        const val KEY_LAST_ATTEMPT_UTC_MS = "last_psds_attempt_utc_ms"
    }
}
