@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth.nativesignin

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * Remembers the activity currently in the foreground. The Credential Manager needs an
 * **activity** context to show its bottom sheet inside the app's task.
 *
 * Only a [WeakReference] is kept, so no activity is ever leaked.
 */
internal class ForegroundActivityTracker(application: Application) : Application.ActivityLifecycleCallbacks {

    private var current: WeakReference<Activity>? = null

    init {
        application.registerActivityLifecycleCallbacks(this)
    }

    /** The resumed (or last started) activity, or `null` when the app has no UI. */
    val currentActivity: Activity?
        get() = current?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    override fun onActivityResumed(activity: Activity) {
        current = WeakReference(activity)
    }

    override fun onActivityStarted(activity: Activity) {
        if (currentActivity == null) current = WeakReference(activity)
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (current?.get() === activity) current = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?): Unit = Unit
    override fun onActivityPaused(activity: Activity): Unit = Unit
    override fun onActivityStopped(activity: Activity): Unit = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle): Unit = Unit
}
