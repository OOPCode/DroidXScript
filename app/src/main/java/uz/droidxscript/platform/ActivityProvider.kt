package uz.droidxscript.platform

import androidx.activity.ComponentActivity
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

/**
 * Thread-safe weak holder for the currently active foreground [ComponentActivity].
 */
class ActivityProvider {
    private val currentRef = AtomicReference<WeakReference<ComponentActivity>?>(null)

    fun attach(activity: ComponentActivity) {
        currentRef.set(WeakReference(activity))
    }

    fun detach(activity: ComponentActivity) {
        val existing = currentRef.get() ?: return
        if (existing.get() === activity) {
            currentRef.compareAndSet(existing, null)
        }
    }

    fun currentActivity(): ComponentActivity? {
        val activity = currentRef.get()?.get() ?: return null
        if (activity.isFinishing || activity.isDestroyed) {
            return null
        }
        return activity
    }
}
