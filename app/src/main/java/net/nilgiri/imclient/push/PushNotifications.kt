package net.nilgiri.imclient.push

import android.Manifest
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
import net.nilgiri.imclient.MainActivity
import net.nilgiri.imclient.R

/**
 * The one notification channel and the posting of game pushes.
 *
 * Payload from imserver (PR #204): `notification {title: character, body}`
 * and `data {character, kind, sessionId}`. In the background the OS draws
 * the `notification` part itself on [CHANNEL_ID] (manifest meta-data) and a
 * tap opens [MainActivity] with the `data` keys as string extras. In the
 * foreground [NilgiriFirebaseMessagingService] posts it here, with the same
 * extras, unless that character is already on screen.
 */
object PushNotifications {
    const val CHANNEL_ID = "nilgiri_im_game"
    const val EXTRA_CHARACTER = "character"
    const val EXTRA_SESSION_ID = "sessionId"
    const val EXTRA_KIND = "kind"

    /** Created at every launch (idempotent). IMPORTANCE_HIGH so tells pop up. */
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        )
        channel.description = context.getString(R.string.notification_channel_description)
        manager.createNotificationChannel(channel)
    }

    /** POST_NOTIFICATIONS is a runtime permission from Android 13 (API 33). */
    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    /** Opens [MainActivity] (singleTask) on [character]. */
    fun openIntent(context: Context, character: String?, sessionId: String?, kind: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (!character.isNullOrEmpty()) intent.putExtra(EXTRA_CHARACTER, character)
        if (!sessionId.isNullOrEmpty()) intent.putExtra(EXTRA_SESSION_ID, sessionId)
        if (!kind.isNullOrEmpty()) intent.putExtra(EXTRA_KIND, kind)
        // One PendingIntent per character, so each keeps its own extras.
        val requestCode = character?.lowercase()?.hashCode() ?: 0
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Posts one game notification. Silently skipped without permission. */
    fun post(context: Context, title: String, body: String, character: String?, sessionId: String?, kind: String?) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nilgiri)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(openIntent(context, character, sessionId, kind))
            .build()
        // One slot per character: a new tell replaces that character's last one.
        val id = character?.lowercase()?.hashCode() ?: 0
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }
}
