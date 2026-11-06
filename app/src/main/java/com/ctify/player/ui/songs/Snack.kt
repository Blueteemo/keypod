package com.ctify.player.ui.songs

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** App-wide short messages (from ctify); KeyPod shows them as the centre flash. */
object Snack {
    class Message(val text: String, val undo: (() -> Unit)?)

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 8)
    val messages: SharedFlow<Message> = _messages.asSharedFlow()

    fun show(text: String, undo: (() -> Unit)? = null) {
        _messages.tryEmit(Message(text, undo))
    }
}
