package com.example.acnotification.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.acnotification.R
import com.example.acnotification.climate.WinterMode

object NotificationHelper {

    const val CHANNEL_ID = "ac_proximity_v8"
    const val SERVER_CHANNEL_ID = "ac_server_status"
    const val NOTIFICATION_ID = 1001
    const val NOTIFICATION_ID_COOL = 1002
    const val NOTIFICATION_ID_SERVER_OFF = 1003
    private const val SERVER_OFF_TIMEOUT_MS = 60 * 60 * 1000L
    const val ACTION_AC_YES = "com.example.acnotification.ACTION_AC_YES"
    const val ACTION_AC_DISMISS = "com.example.acnotification.ACTION_AC_DISMISS"
    const val ACTION_AC_REPLY = "com.example.acnotification.ACTION_AC_REPLY"
    const val ACTION_AC_MARK_READ = "com.example.acnotification.ACTION_AC_MARK_READ"
    const val KEY_VOICE_REPLY = "ac_voice_reply"
    const val EXTRA_PROMPT = "ac_prompt"
    const val EXTRA_CHOICES = "ac_choices"

    // Quick replies offered in the car conversation; each one parses to the matching ReplyCommand
    val PROMPT_CHOICES = arrayOf("Turn on AC", "Not now")
    val HEAT_PROMPT_CHOICES = arrayOf("Turn on heat", "Not now")
    val ALREADY_ON_CHOICES = arrayOf("Turn off AC", "No thanks")

    /** One message in the in-car AC conversation: from the app, or the driver's own reply. */
    data class Line(val fromUser: Boolean, val text: String)

    fun createNotificationChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)

        // Delete channels from earlier versions so Android OS refreshes channel settings
        try {
            listOf(
                "ac_proximity_channel_v1", "ac_proximity_channel_v2", "ac_proximity_channel_v3",
                "ac_proximity_v4", "ac_proximity_v5", "ac_proximity_v6", "ac_proximity_v7"
            ).forEach { manager.deleteNotificationChannel(it) }
        } catch (_: Exception) {}

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        val channel = NotificationChannel(
            CHANNEL_ID,
            "AC Proximity Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications triggered when you arrive near home"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 250, 250)
            enableLights(true)
            setSound(soundUri, audioAttributes)
            setShowBadge(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)

        // Low importance: no sound, vibration or pop-up, just a line in the notification shade
        val serverChannel = NotificationChannel(
            SERVER_CHANNEL_ID,
            "Server offline notices",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "A silent note when you arrive near home and the AC server is not answering"
            setShowBadge(false)
        }
        manager.createNotificationChannel(serverChannel)
    }

    /**
     * Shown when AC is OFF — prompts user to turn it on.
     *
     * Phone: BigTextStyle with Turn on AC / Dismiss buttons.
     * Android Auto: a messaging conversation instead, the only notification Android Auto shows for sideloaded
     * apps; the driver taps Reply and says "turn on", and ACActionReceiver acts on the transcribed reply.
     */
    fun showACNotification(context: Context) = showACNotification(context, serverReachable = true)

    fun showACNotification(context: Context, serverReachable: Boolean) {
        createNotificationChannel(context)

        val heating = WinterMode.plan(prefs(context)).heating
        val question = if (heating) "Turn on the heat before you arrive home?" else "Turn on the AC before you arrive home?"
        val expandedBody = if (serverReachable) {
            question
        } else {
            "$question\nCouldn't check whether the AC is already on."
        }

        if (isConnectedToAndroidAuto(context)) {
            val prompt = "You're almost home! $expandedBody"
            val choices = if (heating) HEAT_PROMPT_CHOICES else PROMPT_CHOICES
            showConversation(context, prompt, listOf(Line(fromUser = false, text = prompt)), choices, withPhoneButtons = true)
            return
        }

        val yesPendingIntent = broadcast(context, ACTION_AC_YES, 0)
        val dismissPendingIntent = broadcast(context, ACTION_AC_DISMISS, 1)
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val bigTextStyle = NotificationCompat.BigTextStyle()
            .setBigContentTitle("You're almost home!")
            .bigText(expandedBody)

        val turnOnAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification,
            turnOnLabel(context),
            yesPendingIntent
        ).build()

        val dismissAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification,
            "Dismiss",
            dismissPendingIntent
        ).build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(themeColor(context))
            .setContentTitle("You're almost home!")
            .setContentText(question)
            .setStyle(bigTextStyle)
            .setContentIntent(yesPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 250, 250, 250))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(turnOnAction)
            .addAction(dismissAction)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** Shown when AC is already ON — informational on the phone; in the car a reply such as "turn off" still works. */
    fun showAlreadyCoolNotification(context: Context) {
        createNotificationChannel(context)

        val body = if (WinterMode.plan(prefs(context)).heating) {
            "Your AC is already on - enjoy the warmth."
        } else {
            "Your AC is already on - enjoy the cool air."
        }

        if (isConnectedToAndroidAuto(context)) {
            val prompt = "Welcome home! $body"
            showConversation(context, prompt, listOf(Line(fromUser = false, text = prompt)), ALREADY_ON_CHOICES)
            return
        }

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val bigTextStyle = NotificationCompat.BigTextStyle()
            .setBigContentTitle("Welcome home!")
            .bigText(body)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(themeColor(context))
            .setContentTitle("Welcome home!")
            .setContentText(body)
            .setStyle(bigTextStyle)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setSound(soundUri)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID_COOL, notification)
    }

    /**
     * Shown on arrival instead of the Turn on AC prompt when the quiet server check found the server off,
     * since that button could not work. Silent, opens the app when tapped, and clears itself after an hour.
     */
    fun showServerOffNotice(context: Context) {
        createNotificationChannel(context)

        val what = if (WinterMode.plan(prefs(context)).heating) "the heat" else "the AC"
        val body = "You're almost home, but the server isn't answering, so $what can't be turned on from your phone."
        val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 4, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        val notification = NotificationCompat.Builder(context, SERVER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(themeColor(context))
            .setContentTitle("AC server is offline")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(SERVER_OFF_TIMEOUT_MS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID_SERVER_OFF, notification)
    }

    /** Removes the server-offline notice once the server answers again. */
    fun clearServerOffNotice(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID_SERVER_OFF)
    }

    /**
     * Posts or updates the in-car AC conversation. [prompt] is the app's opening message and [choices] its two
     * quick replies; both ride on the reply action so later replies can rebuild the conversation.
     * [alert] = false updates it silently.
     */
    fun showConversation(
        context: Context,
        prompt: String,
        lines: List<Line>,
        choices: Array<String>,
        withPhoneButtons: Boolean = false,
        alert: Boolean = true,
        timeoutMs: Long? = null
    ) {
        createNotificationChannel(context)

        val app = Person.Builder()
            .setName("AC Notification")
            .setKey("ac_notification")
            .setBot(true)
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_launcher_custom))
            .build()
        val user = Person.Builder().setName("You").setKey("ac_notification_user").build()

        val style = NotificationCompat.MessagingStyle(user)
        val firstTimestamp = System.currentTimeMillis() - lines.size
        lines.forEachIndexed { i, line ->
            style.addMessage(line.text, firstTimestamp + i, if (line.fromUser) user else app)
        }

        val replyIntent = Intent(context, ACActionReceiver::class.java).apply {
            action = ACTION_AC_REPLY
            putExtra(EXTRA_PROMPT, prompt)
            putExtra(EXTRA_CHOICES, choices)
        }
        // Mutable so the system can attach the reply text
        val replyPendingIntent = PendingIntent.getBroadcast(
            context, 2, replyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val remoteInput = RemoteInput.Builder(KEY_VOICE_REPLY)
            .setLabel("Say \"${choices[0]}\" or \"${choices[1]}\"")
            .setChoices(choices)
            .build()
        val replyAction = NotificationCompat.Action.Builder(R.drawable.ic_notification, "Reply", replyPendingIntent)
            .addRemoteInput(remoteInput)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAllowGeneratedReplies(false)
            .build()

        // Android Auto fires mark-as-read on its own after reading the message aloud, so it never acts on the AC
        val markReadAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification, "Mark as read", broadcast(context, ACTION_AC_MARK_READ, 3)
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(themeColor(context))
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setOnlyAlertOnce(!alert)
            // Only our own quick replies: system suggestions like "Thanks!" don't map to an AC command
            .setAllowSystemGeneratedContextualActions(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (withPhoneButtons) {
            builder.addAction(R.drawable.ic_notification, turnOnLabel(context), broadcast(context, ACTION_AC_YES, 0))
        }
        builder.addAction(replyAction)
        if (withPhoneButtons) {
            builder.addAction(R.drawable.ic_notification, "Dismiss", broadcast(context, ACTION_AC_DISMISS, 1))
        }
        builder.addInvisibleAction(markReadAction)
        timeoutMs?.let { builder.setTimeoutAfter(it) }

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, builder.build())
    }

    /** True while the phone is connected to Android Auto; the same check androidx.car.app's CarConnection makes. */
    private fun isConnectedToAndroidAuto(context: Context): Boolean = try {
        context.contentResolver.query(
            Uri.Builder().scheme("content").authority("androidx.car.app.connection").build(),
            arrayOf(CarConnection.CAR_CONNECTION_STATE), null, null, null
        )?.use { cursor ->
            cursor.moveToFirst() &&
                cursor.getInt(cursor.getColumnIndexOrThrow(CarConnection.CAR_CONNECTION_STATE)) ==
                CarConnection.CONNECTION_TYPE_PROJECTION
        } ?: false
    } catch (_: Exception) {
        false
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences("ac_notification_prefs", Context.MODE_PRIVATE)

    private fun turnOnLabel(context: Context) =
        if (WinterMode.plan(prefs(context)).heating) "Turn on heat" else "Turn on AC"

    private fun broadcast(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, ACActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun themeColor(context: Context): Int {
        val prefs = context.getSharedPreferences("ac_notification_prefs", Context.MODE_PRIVATE)
        val savedHex = prefs.getString("theme_primary", null)
        return if (!savedHex.isNullOrBlank()) {
            try { android.graphics.Color.parseColor(savedHex) } catch (_: Exception) { 0xFF0284C7.toInt() }
        } else {
            ContextCompat.getColor(context, R.color.primary_dark)
        }
    }
}
