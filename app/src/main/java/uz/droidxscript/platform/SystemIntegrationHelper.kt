package uz.droidxscript.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import uz.droidxscript.MainActivity
import uz.droidxscript.R

/**
 * Helpers for pinning DroidXScript projects to the Android Home Screen launcher.
 */
object SystemIntegrationHelper {

    const val ACTION_RUN_PROJECT = "uz.droidxscript.action.RUN_PROJECT"
    const val EXTRA_PROJECT_ID = "project_id"
    const val EXTRA_RUN_IN_BACKGROUND = "run_in_background"

    fun pinProjectShortcut(
        context: Context,
        projectId: String,
        projectName: String,
        runInBackground: Boolean = false,
    ): Result<Unit> {
        val appContext = context.applicationContext
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(appContext)) {
            return Result.failure(
                IllegalStateException("Current home launcher does not support pinned shortcuts")
            )
        }
        val cleanName = projectName.trim().ifEmpty { "DroidX Project" }
        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_RUN_PROJECT
            putExtra(EXTRA_PROJECT_ID, projectId)
            putExtra(EXTRA_RUN_IN_BACKGROUND, runInBackground)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val shortcut = ShortcutInfoCompat.Builder(appContext, "droidx_proj_$projectId")
            .setShortLabel(cleanName.take(24))
            .setLongLabel(if (runInBackground) "Run BG: $cleanName" else "Run: $cleanName")
            .setIcon(IconCompat.createWithResource(appContext, R.mipmap.ic_launcher))
            .setIntent(launchIntent)
            .build()

        val requested = ShortcutManagerCompat.requestPinShortcut(appContext, shortcut, null)
        return if (requested) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Launcher declined pin shortcut request"))
        }
    }
}
