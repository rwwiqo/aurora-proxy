package com.aurora.proxy.media

import android.service.notification.NotificationListenerService

/**
 * Lightweight NotificationListenerService used solely to grant Android's
 * MediaSessionManager access so the optional Mini Player can read track metadata
 * and send Play/Pause/Next/Prev commands to Spotify, Yandex Music, SoundCloud, etc.
 */
class AuroraMediaListenerService : NotificationListenerService()
