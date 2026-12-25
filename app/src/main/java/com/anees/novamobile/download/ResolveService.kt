package com.anees.novamobile.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import com.anees.novamobile.MainActivity
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.notify.NotifyChannels
import kotlinx.coroutines.*

/**
 * Keeps the app alive from the moment something is queued until it is done: while a stream is being looked up,
 * while a failed download waits for its next try, and while downloads run without Media3's own service (Android
 * refuses to start that one from the background). Shares its notification, so there is only ever one.
 */
@UnstableApi
class ResolveService : Service() {
    private val scope = MainScope()
    private val lock by lazy {
        getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:resolve")?.apply { setReferenceCounted(false) }
    }

    companion object {
        private const val TAG = "NovaDL"
        private const val LOCK_MS = 10 * 60_000L

        private fun needed(ctx: Context) = DownloadStarter.busy || NovaDownloads.working(ctx) || SubAligner.busy || PublicExport.busy

        /** Call while the app is still visible (Android won't allow starting it from the background). */
        fun startIfNeeded(ctx: Context) {
            LocalStore.init(ctx)
            if (!needed(ctx)) return
            runCatching { androidx.core.content.ContextCompat.startForegroundService(ctx, Intent(ctx, ResolveService::class.java)) }
                .onFailure { Log.w(TAG, "can't keep downloads alive in the background: ${it.message}") }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LocalStore.init(this)
        val ok = runCatching {
            ServiceCompat.startForeground(this, NovaDownloadService.NOTE_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }.onFailure { Log.w(TAG, "foreground refused: ${it.message}") }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        DownloadStarter.resume(this)
        scope.coroutineContext.cancelChildren()
        scope.launch {
            var idle = 0
            var shown = ""
            // Three quiet looks in a row: the gap between "source found" and "download running" must not end it.
            // What only waits for the app to open, for Wi-Fi or for storage doesn't count as work.
            while (isActive && idle < 3) {
                runCatching { lock?.acquire(LOCK_MS) }   // screen off: the search needs the CPU too
                delay(2_000)
                idle = if (needed(this@ResolveService)) 0 else idle + 1
                if (idle != 0) continue
                if (NovaDownloadService.running) { shown = ""; continue }   // it shows its own under the same ID
                val note = notification()
                val now = note.extras.run { "${getCharSequence(Notification.EXTRA_TITLE)}|${getCharSequence(Notification.EXTRA_TEXT)}|${getInt(Notification.EXTRA_PROGRESS)}" }
                if (now == shown) continue
                shown = now
                runCatching { getSystemService(NotificationManager::class.java).notify(NovaDownloadService.NOTE_ID, note) }
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val searching = if (DownloadStarter.busy) LocalStore.pendingDownloads().size else 0
        val running = NovaDownloads.manager(this).currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }
        val done = running.map { it.percentDownloaded }.filter { it >= 0 }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).putExtra("open", "downloads"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, NotifyChannels.DL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(when (running.size) { 0 -> "Preparing downloads"; 1 -> DownloadMeta.of(running[0])?.let { DownloadNotifier.name(it) } ?: "Downloading"; else -> "Downloading ${running.size} videos" })
            .setContentText(when {
                running.size == 1 -> DlStats.line(this, running[0])
                searching == 1 -> "Finding a source…"
                searching > 1 -> "Finding sources for $searching videos…"
                SubAligner.busy || PublicExport.busy -> "Finishing up…"
                else -> null
            })
            .setProgress(100, done ?: 0, done == null)
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { if (lock?.isHeld == true) lock?.release() }
        super.onDestroy()
    }
}
