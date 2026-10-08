package com.metoly.metochat.location

/**
 * One-shot device location implemented in Swift (`iosApp/iosApp/Location/LocationBridge.swift`),
 * because Core Location reports through a `CLLocationManagerDelegate`, which Kotlin cannot subclass.
 *
 * Contract for implementations:
 * - Asks for "when in use" authorization when it was never asked.
 * - Every [requestCurrentLocation] call MUST finish by invoking exactly one [IosLocationCallback]
 *   method, on the main thread.
 */
public interface IosLocationBridge {
    public fun requestCurrentLocation(callback: IosLocationCallback)
}
