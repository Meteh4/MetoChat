@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One-shot positions from the platform [LocationManager] (no Google Play services needed):
 * a fix younger than [MAX_CACHED_AGE] is used at once, otherwise a fresh one is requested and the
 * best known position is the fallback when none arrives in time.
 */
internal class AndroidDeviceLocationProvider(private val context: Context) : DeviceLocationProvider {

    private val log = Logger.withTag("DeviceLocation")
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    override val isSupported: Boolean =
        manager != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION)

    @SuppressLint("MissingPermission") // Checked by hasPermission().
    override suspend fun currentLocation(): AppResult<GeoPoint, LocationError> {
        val manager = manager ?: return AppResult.Failure(LocationError.Unavailable)
        if (!hasPermission()) return AppResult.Failure(LocationError.PermissionDenied)
        if (!LocationManagerCompat.isLocationEnabled(manager)) return AppResult.Failure(LocationError.Disabled)

        return try {
            val providers = enabledProviders(manager)
            if (providers.isEmpty()) return AppResult.Failure(LocationError.Disabled)
            val lastKnown = providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
            if (lastKnown != null && lastKnown.age() <= MAX_CACHED_AGE.inWholeMilliseconds) {
                return AppResult.Success(lastKnown.toGeoPoint())
            }
            val fresh = withTimeoutOrNull(FIX_TIMEOUT) { requestFix(manager, providers.first()) }
            (fresh ?: lastKnown)?.let { AppResult.Success(it.toGeoPoint()) } ?: AppResult.Failure(LocationError.Unavailable)
        } catch (error: SecurityException) {
            log.w(error) { "Location permission was revoked" }
            AppResult.Failure(LocationError.PermissionDenied)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestFix(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val cancellation = CancellationSignal()
            continuation.invokeOnCancellation { cancellation.cancel() }
            LocationManagerCompat.getCurrentLocation(manager, provider, cancellation, ContextCompat.getMainExecutor(context)) { location ->
                if (continuation.isActive) continuation.resume(location)
            }
        }

    /** Fastest first: fused (API 31+), then network, then GPS. */
    private fun enabledProviders(manager: LocationManager): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
    }.filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }

    private fun hasPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun Location.age(): Long = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / NANOS_PER_MILLI

    private fun Location.toGeoPoint(): GeoPoint = GeoPoint(latitude = latitude, longitude = longitude)

    private companion object {
        val MAX_CACHED_AGE = 2.minutes
        val FIX_TIMEOUT = 20.seconds
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
