package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ChatMessage
import com.example.data.local.MessageStore
import com.example.data.local.Sent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A radio's chat that turns out to be a person's: what was read stays read, and what was not does not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JoinedChatsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `unread messages survive the joining of two chats`() {
        val store = MessageStore(context, File(context.cacheDir, "joined"))
        fun add(chat: String, n: Int) = store.add(ChatMessage(0, chat, "uid$n", false, "Zoe", 1_700_000_000L + n, "text $n", null, Sent.NO, Sent.CONFIRMED, "", true, ""), "Zoe")
        add("r:1", 1); store.markRead("r:1")
        add("r:1", 2)
        add("p:zoe", 3); add("p:zoe", 4); store.markRead("p:zoe")
        assertEquals(1, store.chats().sumOf { it.unread })
        store.merge("r:1", "p:zoe", "Zoe")
        assertEquals(listOf("p:zoe" to 1), store.chats().map { it.chat to it.unread })
        store.markRead("p:zoe")
        assertEquals(0, store.chats().single().unread)
    }
}
