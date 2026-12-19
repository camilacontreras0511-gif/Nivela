package com.nivela.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

internal object ReadingNotifications {
    const val SERVICE_ID = 1
    private const val READING_ID = 2
    private const val SERVICE_CHANNEL = "gd50_sync_status"
    private const val READING_CHANNEL = "gd50_new_readings"
    private const val OPEN_READING = "com.nivela.app.OPEN_BLE_READING"

    fun canPostReading(context: Context): Boolean {
        val manager = notificationManager(context)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(READING_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    fun serviceNotification(context: Context): Notification {
        val manager = notificationManager(context)
        manager.createNotificationChannel(
            NotificationChannel(SERVICE_CHANNEL, "Sincronización automática", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(READING_CHANNEL, "Nuevas glucometrías", NotificationManager.IMPORTANCE_DEFAULT),
        )
        return NotificationCompat.Builder(context, SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_reading_notification)
            .setContentTitle("Sincronización automática de Nivela")
            .setContentText("Toca para abrir Nivela.")
            .setContentIntent(openApp(context, Intent(context, MainActivity::class.java)))
            .setShowWhen(false)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun postReading(context: Context, readingId: String) {
        if (needsPermission(context) || !canPostReading(context)) return
        val notification = NotificationCompat.Builder(context, READING_CHANNEL)
            .setSmallIcon(R.drawable.ic_reading_notification)
            .setContentTitle("Se ha registrado una nueva glucometría")
            .setContentText("Toca para confirmar el momento de la toma.")
            .setContentIntent(openApp(context, readingIntent(context, readingId)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        try {
            notificationManager(context).notify(readingId, READING_ID, notification)
        } catch (_: SecurityException) {
            // Android puede revocar el permiso entre la comprobación y el aviso.
        }
    }

    fun readingIntent(context: Context, readingId: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(OPEN_READING)
            .setData(Uri.Builder().scheme("nivela").authority("lectura").appendPath(readingId).build())

    fun readingId(intent: Intent?): String? =
        intent?.data?.takeIf { intent.action == OPEN_READING && it.scheme == "nivela" && it.host == "lectura" }
            ?.pathSegments?.singleOrNull()

    fun clearReading(context: Context, readingId: String) {
        notificationManager(context).cancel(readingId, READING_ID)
    }

    private fun notificationManager(context: Context): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun openApp(context: Context, intent: Intent): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )
}
