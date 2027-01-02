package com.example.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.ChatMessage
import com.example.data.repository.Chats
import com.example.data.repository.Messenger
import com.example.data.repository.RichMessages
import com.example.ui.ROUTE_MESSAGES

/** Says that a message came, one notification per conversation. */
object MessageNotifier {
    private const val CHANNEL_ID = "ready_messages"
    private const val TAG = "message"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Messages", NotificationManager.IMPORTANCE_HIGH).apply { description = "Messages from your family, through your Hub, a MeshCore radio, Bitchat or nearby phones." }
        )
    }

    /** What a message says in one line. */
    fun line(m: ChatMessage): String = RichMessages.oneLine(m)

    fun show(context: Context, chat: String, title: String, m: ChatMessage, messenger: Messenger) {
        if (messenger.open == chat || !ReadyReminderScheduler.hasNotificationPermission(context)) return
        ensureChannel(context)
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, "$ROUTE_MESSAGES?chat=${Uri.encode(chat)}")
        }
        // Only a reaction to what this person wrote is news to them.
        val said = if (RichMessages.isReaction(m)) {
            val emoji = RichMessages.emojiOf(m.text) ?: return
            val to = messenger.reactedTo(m)?.takeIf { it.mine } ?: return
            "$emoji to “${line(to)}”"
        } else line(m)
        val text = (if (chat == Chats.FAMILY) "${m.from}: " else "") + said
        fun base() = NotificationCompat.Builder(context, CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher)
        runCatching {
            NotificationManagerCompat.from(context).notify(
                TAG, id(chat), base().setContentTitle(title).setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    // On a locked screen, only that there is one.
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(base().setContentTitle("New message").build())
                    .setContentIntent(PendingIntent.getActivity(context, id(chat), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true).build()
            )
        }
    }

    fun clear(context: Context, chat: String) = NotificationManagerCompat.from(context).cancel(TAG, id(chat))
    private fun id(chat: String) = chat.hashCode()
}
