/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 * This covers NotificationButton and ButtonOrder.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A button the notification can have besides Play, Previous and Next. Saved by name. */
enum class NotificationButton { Like, Shuffle, Repeat, Radio, Close }

/** The notification's buttons in the listener's order: [all] of them, and which are [off]. */
data class ButtonOrder(
    val all: List<NotificationButton> = NotificationButton.entries,
    val off: Set<NotificationButton> = setOf(NotificationButton.Shuffle),
) {
    /** The buttons shown, first to last. */
    val shown: List<NotificationButton> get() = all.filter { it !in off }

    fun with(button: NotificationButton, on: Boolean) = copy(off = if (on) off - button else off + button)

    /** The button at [from] put at [to]; unchanged when there is no such place. */
    fun move(from: Int, to: Int): ButtonOrder {
        if (from !in all.indices || to !in all.indices || from == to) return this
        return copy(all = all.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** As it is saved: the names in order, a `-` before the ones that are off. */
    fun save(): String = all.joinToString(",") { if (it in off) "-${it.name}" else it.name }

    companion object {
        /** Reads what [save] wrote. Names this version does not know go; buttons it has and [saved] does not come last. */
        fun read(saved: String?): ButtonOrder {
            if (saved == null) return ButtonOrder()
            val off = mutableSetOf<NotificationButton>()
            val known = saved.split(',').mapNotNull { part ->
                val name = part.trim()
                NotificationButton.entries.firstOrNull { it.name == name.removePrefix("-") }?.also { if (name.startsWith("-")) off += it }
            }.distinct()
            return ButtonOrder(known + NotificationButton.entries.filter { it !in known }, off)
        }
    }
}

/** Settings › Playback › Notification buttons. Read from disk once, off the main thread; until then all are on in the usual order. */
class NotificationPrefs(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("notification", Context.MODE_PRIVATE) }

    private val _buttons = MutableStateFlow(ButtonOrder())
    val buttons: StateFlow<ButtonOrder> = _buttons.asStateFlow()

    init {
        scope.launch {
            val saved = ButtonOrder.read(prefs.getString(BUTTONS, null))
            // Changed before it was read: that stands.
            _buttons.compareAndSet(ButtonOrder(), saved)
        }
    }

    fun set(order: ButtonOrder) {
        _buttons.value = order
        scope.launch { prefs.edit { putString(BUTTONS, order.save()) } }
    }

    private companion object {
        const val BUTTONS = "buttons"
    }
}
