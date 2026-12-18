package com.aurora.proxy.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.aurora.proxy.MainActivity
import com.aurora.proxy.data.SubscriptionRepository
import com.aurora.proxy.jni.AuroraCore
import java.util.concurrent.atomic.AtomicBoolean

class AuroraTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val isHandlingConnect = AtomicBoolean(false)

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        if (AuroraVpnService.isConnected || AuroraVpnService.isConnecting) {
            isHandlingConnect.set(false)
            setTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = if (isRussian()) "Отключено" else "Disconnected"
            )
            VpnManager.disconnect(this)
            return
        }

        if (VpnService.prepare(this) != null) {
            launchApp(autoConnect = true)
            return
        }

        if (!isHandlingConnect.compareAndSet(false, true)) {
            return
        }

        setTileState(
            state = Tile.STATE_ACTIVE,
            subtitle = if (isRussian()) "Подключение…" else "Connecting…"
        )

        val appCtx = applicationContext
        Thread {
            try {
                val res = runCatching {
                    val storagePath = appCtx.filesDir.absolutePath + "/aurora"
                    AuroraCore.init(storagePath)
                    SubscriptionRepository.restoreSelectedServer(appCtx)
                    VpnManager.connect(appCtx)
                }.getOrElse { Result.failure(it) }

                if (res.isFailure) {
                    mainHandler.post {
                        setTileState(
                            state = Tile.STATE_INACTIVE,
                            subtitle = if (isRussian()) "Нет серверов" else "No servers"
                        )
                        launchApp(autoConnect = false)
                    }
                } else {
                    requestSync(appCtx)
                }
            } finally {
                isHandlingConnect.set(false)
            }
        }.start()
    }

    private fun syncTileUi() {
        val ru = isRussian()
        when {
            AuroraVpnService.isConnected -> {
                val server = AuroraVpnService.activeServerName.takeIf { it.isNotBlank() }
                    ?: if (ru) "Подключено" else "Connected"
                setTileState(Tile.STATE_ACTIVE, server)
            }
            AuroraVpnService.isConnecting -> {
                setTileState(Tile.STATE_ACTIVE, if (ru) "Подключение…" else "Connecting…")
            }
            else -> {
                setTileState(Tile.STATE_INACTIVE, if (ru) "Отключено" else "Disconnected")
            }
        }
    }

    private fun setTileState(state: Int, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = "Aurora Proxy"
        tile.state = state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    private fun launchApp(autoConnect: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (autoConnect) {
                putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                if (autoConnect) 201 else 200,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            runCatching { startActivityAndCollapse(pi) }
        } else {
            runCatching { startActivity(intent) }
        }
    }

    private fun isRussian(): Boolean =
        getSharedPreferences("aurora_ui_prefs", MODE_PRIVATE)
            .getString("language", "ru") != "en"

    companion object {
        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, AuroraTileService::class.java)
                )
            }
        }
    }
}
