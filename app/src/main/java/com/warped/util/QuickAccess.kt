package com.warped.util

import android.content.Context
import android.content.Intent
import com.warped.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** What a launcher surface (widget, Quick Settings tile, app shortcut) asked for. */
enum class QuickAccessAction { NEW_CHAT, OPEN_LAST_CHAT }

/**
 * Explicit intent contract shared by every quick-access surface. All of them
 * target [MainActivity] explicitly, so the actions need no intent-filter and
 * are not reachable by other apps.
 */
object QuickAccessIntents {
    const val ACTION_NEW_CHAT = "com.warped.action.NEW_CHAT"
    const val ACTION_OPEN_LAST_CHAT = "com.warped.action.OPEN_LAST_CHAT"

    /**
     * Maps an incoming intent to a request. A relaunch from Recents (the
     * system re-delivers the original intent) or a restored Activity must
     * not navigate again, so both return null.
     */
    fun parse(action: String?, launchedFromHistory: Boolean, restored: Boolean): QuickAccessAction? {
        if (launchedFromHistory || restored) return null
        return when (action) {
            ACTION_NEW_CHAT -> QuickAccessAction.NEW_CHAT
            ACTION_OPEN_LAST_CHAT -> QuickAccessAction.OPEN_LAST_CHAT
            else -> null
        }
    }

    fun parse(intent: Intent?, restored: Boolean): QuickAccessAction? = intent?.let {
        parse(
            action = it.action,
            launchedFromHistory = it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
            restored = restored,
        )
    }

    fun actionString(action: QuickAccessAction): String = when (action) {
        QuickAccessAction.NEW_CHAT -> ACTION_NEW_CHAT
        QuickAccessAction.OPEN_LAST_CHAT -> ACTION_OPEN_LAST_CHAT
    }

    /** Brings the existing task forward (singleTop → onNewIntent) or starts it. */
    fun intent(context: Context, action: QuickAccessAction): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(actionString(action))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

/** One delivery of a [QuickAccessAction]; [id] makes repeated taps distinct. */
data class QuickAccessRequest(val action: QuickAccessAction, val id: Long)

/** Where the nav graph should go for a request. */
sealed interface QuickAccessDestination {
    data object NewChat : QuickAccessDestination
    data class Conversation(val id: Long) : QuickAccessDestination
}

object QuickAccessRouter {
    /**
     * "Last chat" falls back to a new chat when there is none, or when the
     * remembered conversation no longer exists (deleted elsewhere).
     */
    suspend fun resolve(
        action: QuickAccessAction,
        lastConversationId: suspend () -> Long,
        conversationExists: suspend (Long) -> Boolean,
    ): QuickAccessDestination = when (action) {
        QuickAccessAction.NEW_CHAT -> QuickAccessDestination.NewChat
        QuickAccessAction.OPEN_LAST_CHAT -> {
            val id = lastConversationId()
            if (id > 0 && conversationExists(id)) {
                QuickAccessDestination.Conversation(id)
            } else {
                QuickAccessDestination.NewChat
            }
        }
    }
}

/**
 * Hand-off from [MainActivity] (which receives the intent) to the nav graph
 * (which navigates). Same shape as [SharedTextInbox]: offer, then consume once.
 */
@Singleton
class QuickAccessInbox @Inject constructor() {
    private val nextId = AtomicLong(0)
    private val _pending = MutableStateFlow<QuickAccessRequest?>(null)
    val pending: StateFlow<QuickAccessRequest?> = _pending.asStateFlow()

    fun offer(action: QuickAccessAction?) {
        action ?: return
        _pending.value = QuickAccessRequest(action, nextId.incrementAndGet())
    }

    /** Clears only if [request] is still pending (a newer tap is never lost). */
    fun consume(request: QuickAccessRequest) {
        _pending.compareAndSet(request, null)
    }
}
