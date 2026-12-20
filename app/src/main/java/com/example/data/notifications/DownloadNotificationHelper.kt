package com.example.data.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object DownloadNotificationHelper {

    private const val CHANNEL_ID = "quadribox_downloads"
    private const val CHANNEL_NAME = "Downloads de Quadrinhos"
    private const val CHANNEL_DESC = "Avisos quando uma HQ ou pasta termina de ser importada"

    const val PROGRESS_CHANNEL_ID = "quadribox_bg_import"
    private const val PROGRESS_CHANNEL_NAME = "Importação em Segundo Plano"
    private const val PROGRESS_CHANNEL_DESC = "Progresso na barra superior ao catalogar pastas do Drive, baixar ou descompactar HQs"

    const val FOREGROUND_IMPORT_NOTIFICATION_ID = 4201
    const val DOWNLOAD_COMPLETED_NOTIFICATION_ID = 4202
    const val ACTION_CANCEL_BACKGROUND_IMPORT = "com.example.action.CANCEL_BG_IMPORT"
    const val EXTRA_OPEN_COMIC_ID = "extra_open_comic_id"

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = CHANNEL_DESC
                }
                manager.createNotificationChannel(channel)
            }
            if (manager.getNotificationChannel(PROGRESS_CHANNEL_ID) == null) {
                val progressChannel = NotificationChannel(
                    PROGRESS_CHANNEL_ID,
                    PROGRESS_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = PROGRESS_CHANNEL_DESC
                    setShowBadge(false)
                }
                manager.createNotificationChannel(progressChannel)
            }
        }
    }

    fun buildOngoingProgressNotification(
        context: Context,
        title: String,
        statusText: String,
        progress: Float, // 0f..1f or <0 for indeterminate
        cancelServiceIntent: PendingIntent? = null
    ): Notification {
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            FOREGROUND_IMPORT_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val indeterminate = progress < 0f
        val percent = if (indeterminate) 0 else (progress * 100f).toInt().coerceIn(0, 100)

        val builder = NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(if (indeterminate) statusText else "$percent% • $statusText")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent, indeterminate)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)

        if (cancelServiceIntent != null) {
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancelar",
                cancelServiceIntent
            )
        }
        return builder.build()
    }

    fun notifyImportCompleted(
        context: Context,
        title: String,
        summary: String,
        isError: Boolean = false,
        comicId: Long? = null,
        notificationId: Int? = null
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (comicId != null && comicId > 0L) {
                putExtra(EXTRA_OPEN_COMIC_ID, comicId)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            (comicId?.toInt() ?: title.hashCode()),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (isError) "Aviso na importação" else title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(comicId != null)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (!isError && comicId != null && comicId > 0L) {
            builder.addAction(
                android.R.drawable.ic_media_play,
                "Abrir",
                pendingIntent
            )
        }

        val resolvedId = notificationId ?: (title.hashCode() and 0x7FFFFFFF).coerceAtLeast(200)
        runCatching {
            NotificationManagerCompat.from(context).notify(resolvedId, builder.build())
        }
    }

    fun notifyComicDownloaded(
        context: Context,
        title: String,
        folderSummary: String,
        comicId: Long? = null
    ) {
        notifyImportCompleted(
            context = context,
            title = "Download completo: $title",
            summary = folderSummary,
            isError = false,
            comicId = comicId,
            notificationId = DOWNLOAD_COMPLETED_NOTIFICATION_ID
        )
    }

    /**
     * Immediately removes all QuadriBox download/import completion notifications from the Android
     * notification shade so hiding a comic or folder leaves zero visible traces.
     */
    fun cancelAllDownloadNotifications(context: Context) {
        runCatching {
            val nmCompat = NotificationManagerCompat.from(context)
            nmCompat.cancel(DOWNLOAD_COMPLETED_NOTIFICATION_ID)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager != null) {
                for (active in manager.activeNotifications) {
                    if (active.id != FOREGROUND_IMPORT_NOTIFICATION_ID) {
                        manager.cancel(active.tag, active.id)
                    }
                }
            }
        }
    }
}
