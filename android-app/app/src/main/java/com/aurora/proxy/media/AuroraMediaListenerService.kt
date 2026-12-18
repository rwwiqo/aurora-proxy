package com.aurora.proxy.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.service.notification.NotificationListenerService
import androidx.core.graphics.createBitmap

/**
 * Lightweight NotificationListenerService used solely to grant Android's
 * MediaSessionManager access so the optional Mini Player can read track metadata,
 * fallback notification artwork, and send transport commands.
 */
class AuroraMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: AuroraMediaListenerService? = null

        fun findNotificationCover(context: Context, packageName: String): Bitmap? {
            val service = instance ?: return null
            val notifications = runCatching { service.activeNotifications }.getOrNull() ?: return null
            val match = notifications.firstOrNull { sbn ->
                sbn.packageName == packageName && sbn.notification.getLargeIcon() != null
            } ?: return null
            val icon = match.notification.getLargeIcon() ?: return null
            return runCatching {
                val drawable = icon.loadDrawable(context) ?: return@runCatching null
                if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
                    return@runCatching drawable.bitmap
                }
                val w = drawable.intrinsicWidth.coerceIn(64, 384)
                val h = drawable.intrinsicHeight.coerceIn(64, 384)
                val bmp = createBitmap(w, h)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(canvas)
                bmp
            }.getOrNull()
        }
    }
}
