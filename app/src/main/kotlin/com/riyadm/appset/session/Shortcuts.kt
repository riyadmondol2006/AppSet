package com.riyadm.appset.session

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.riyadm.appset.data.InstalledApp
import com.riyadm.appset.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ShortcutResult { REQUESTED, UPDATED, UNSUPPORTED, FAILED }

/** Home screen shortcuts that apply a profile and then open the app. */
class Shortcuts(private val context: Context) {
    fun isSupported(): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** The current name of the shortcut for [packageName], or null when there is none. */
    suspend fun existingName(packageName: String): String? = withContext(Dispatchers.IO) { find(packageName)?.shortLabel?.toString() }

    private fun find(packageName: String): ShortcutInfoCompat? = runCatching {
        ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .firstOrNull { it.id.startsWith("open:$packageName:") && it.isEnabled }
    }.getOrNull()

    suspend fun createOrUpdate(app: InstalledApp, name: String): ShortcutResult = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext ShortcutResult.UNSUPPORTED
        val existing = find(app.packageName)
        // Launchers refuse an id they have seen removed before, so a new shortcut gets a new id.
        val id = existing?.id ?: "open:${app.packageName}:${System.currentTimeMillis()}"
        val info = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(name)
            .setLongLabel(name)
            .setIcon(IconCompat.createWithAdaptiveBitmap(adaptiveIcon(app)))
            .setIntent(
                Intent(context, LaunchActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra(LaunchActivity.EXTRA_PACKAGE, app.packageName)
                    .putExtra(LaunchActivity.EXTRA_USER, context.graph.apps.serialOf(app))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            .build()
        try {
            if (existing != null) {
                if (ShortcutManagerCompat.updateShortcuts(context, listOf(info))) ShortcutResult.UPDATED else ShortcutResult.FAILED
            } else {
                if (ShortcutManagerCompat.requestPinShortcut(context, info, null)) ShortcutResult.REQUESTED else ShortcutResult.FAILED
            }
        } catch (_: IllegalStateException) {
            ShortcutResult.FAILED
        } catch (_: IllegalArgumentException) {
            ShortcutResult.FAILED
        }
    }

    /** Draws the app's icon to the size launchers mask, so it does not end up as a small square. */
    private fun adaptiveIcon(app: InstalledApp): Bitmap {
        val drawable: Drawable = context.packageManager.getActivityIcon(app.component)
        val bitmap = createBitmap(ICON_SIZE, ICON_SIZE)
        val canvas = Canvas(bitmap)
        if (drawable is AdaptiveIconDrawable) {
            for (layer in listOf(drawable.background, drawable.foreground)) {
                layer?.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
                layer?.draw(canvas)
            }
        } else {
            canvas.drawColor(Color.WHITE)
            val inset = ICON_SIZE / 4
            drawable.setBounds(inset, inset, ICON_SIZE - inset, ICON_SIZE - inset)
            drawable.draw(canvas)
        }
        return bitmap
    }

    private companion object {
        /** Sent to the launcher in one message, which fails above roughly one megabyte. */
        const val ICON_SIZE = 324
    }
}
