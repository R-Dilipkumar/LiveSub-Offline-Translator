package com.example

import android.content.Context
import com.example.service.NotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/** What an error is about, so the part that recovered can clear its own error and no other. */
enum class ErrorKind { ENGINE, CAPTURE, TRANSLATION, DOWNLOAD, STORAGE, PERMISSION }

/** [id] is new for every report, so the same problem happening twice is shown twice. */
data class AppError(val id: Long, val kind: ErrorKind, val message: String)

/**
 * The error shown in the app's banner, from any part of the app. The banner is the main place;
 * a notification is added only while the app isn't on screen, because notifications can be off.
 */
object AppErrors {
    private val nextId = AtomicLong(1)
    private val _current = MutableStateFlow<AppError?>(null)
    val current: StateFlow<AppError?> = _current.asStateFlow()

    /** Set by MainActivity. */
    @Volatile var isAppVisible = false

    fun report(context: Context, kind: ErrorKind, title: String, message: String) {
        show(kind, message)
        notifyIfHidden(context, title, message)
    }

    /** For a problem that the app shows at its own place instead of in the banner. */
    fun notifyIfHidden(context: Context, title: String, message: String) {
        if (!isAppVisible) NotificationHelper.showErrorNotification(context.applicationContext, title, message)
    }

    /** In the app only, for problems the user has just caused on screen. */
    fun show(kind: ErrorKind, message: String) {
        _current.value = AppError(nextId.getAndIncrement(), kind, message)
    }

    fun clear(vararg kinds: ErrorKind) {
        _current.update { error -> error?.takeUnless { it.kind in kinds } }
    }

    fun dismiss() {
        _current.value = null
    }
}
