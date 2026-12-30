package com.audiobook.reader.playback

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.audiobook.reader.App
import com.audiobook.reader.MainActivity
import com.audiobook.reader.R
import com.audiobook.reader.data.SleepEvent

/**
 * Records the room while the sleep function is on. Separate from playback because Android only lets a foreground
 * service of type "microphone" listen while the screen is off.
 */
class SleepSoundService : Service() {
    private var recorder: MediaRecorder? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = intent?.getLongExtra(EXTRA_SESSION, 0) ?: 0
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
            stopRecorder()
            record(session)
        } catch (e: Exception) {
            // Sleep detection works without sound, so the night goes on.
            Log.w("SleepSound", "Cannot record", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun record(session: Long) {
        val app = application as App
        val file = app.sleepFiles.sound(session)
        file.parentFile?.mkdirs()
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        this.recorder = recorder
        // This source is meant for analysis: phones apply little or no noise suppression and gain control to it.
        recorder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioChannels(1)
        recorder.setAudioSamplingRate(16_000)
        recorder.setAudioEncodingBitRate(32_000)
        recorder.setOutputFile(file.path)
        recorder.prepare()
        recorder.start()
        val event = SleepEvent(sessionId = session, at = System.currentTimeMillis(), type = SleepEvent.SOUND)
        app.sleepLog.write { insert(event) }
    }

    private fun stopRecorder() {
        recorder?.let {
            // stop() throws if nothing was captured yet.
            runCatching { it.stop() }
            it.release()
        }
        recorder = null
    }

    override fun onDestroy() {
        stopRecorder()
        super.onDestroy()
    }

    private fun notification() = run {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "수면 기록", NotificationManager.IMPORTANCE_LOW))
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("수면 소리 기록 중")
            .setContentText("이 폰에만 저장됩니다")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()
    }

    companion object {
        private const val CHANNEL = "sleep"
        private const val NOTIFICATION_ID = 2001
        private const val EXTRA_SESSION = "session"
        /** Setting: absent until the listener was asked. */
        const val PREF_RECORD = "recordSleepSound"

        fun canRecord(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context, session: Long) {
            val wanted = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(PREF_RECORD, false)
            if (!wanted || !canRecord(context)) return
            try {
                context.startForegroundService(Intent(context, SleepSoundService::class.java).putExtra(EXTRA_SESSION, session))
            } catch (e: IllegalStateException) {
                Log.w("SleepSound", "Not allowed to start from the background", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SleepSoundService::class.java))
        }
    }
}
