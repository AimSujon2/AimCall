package com.aimcall.telecom

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch

/**
 * Bridges the SIP call lifecycle to Android Telecom.
 * Liblinphone remains the media/signalling provider; Telecom owns system call
 * coordination and audio endpoint arbitration.
 */
class TelecomCallController(
    context: Context,
    private val onAnswerRequested: () -> Unit,
    private val onDisconnectRequested: () -> Unit,
    private val onCallAdded: () -> Unit
) {
    private val callsManager = CallsManager(context.applicationContext).apply {
        registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var callJob: Job? = null
    private var actions: Channel<Action>? = null

    private sealed interface Action {
        data object Answer : Action
        data object Disconnect : Action
        data object Activate : Action
        data object RemoteEnded : Action
    }

    fun registerCall(displayName: String, address: String, incoming: Boolean) {
        if (callJob?.isActive == true) return
        val channel = Channel<Action>(Channel.UNLIMITED)
        actions = channel
        val attributes = CallAttributesCompat(
            displayName = displayName.ifBlank { "AimCall" },
            address = runCatching { Uri.parse(address) }.getOrElse { Uri.parse("sip:unknown@aimcall.local") },
            direction = if (incoming) CallAttributesCompat.DIRECTION_INCOMING else CallAttributesCompat.DIRECTION_OUTGOING,
            callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
            callCapabilities = 0
        )
        callJob = scope.launch {
            try {
                callsManager.addCall(
                    attributes,
                    { _ -> onAnswerRequested() },
                    { _ -> onDisconnectRequested() },
                    { },
                    { }
                ) {
                    val callControl = this
                    onCallAdded()
                    scope.launch {
                        channel.consumeAsFlow().collect { action ->
                            when (action) {
                            Action.Answer -> {
                                when (callControl.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL)) {
                                    is CallControlResult.Success -> onAnswerRequested()
                                    is CallControlResult.Error -> Unit
                                }
                            }
                            Action.Disconnect -> {
                                callControl.disconnect(DisconnectCause(DisconnectCause.LOCAL))
                                onDisconnectRequested()
                            }
                            Action.Activate -> {
                                callControl.setActive()
                            }
                            Action.RemoteEnded -> {
                                callControl.disconnect(DisconnectCause(DisconnectCause.REMOTE))
                            }
                        }
                    }
                    }
                }
            } catch (_: Exception) {
                // SIP remains authoritative if the system Telecom service rejects a call.
            } finally {
                channel.close()
                if (actions === channel) actions = null
                callJob = null
            }
        }
    }

    fun answerFromUi(): Boolean =
        actions?.trySend(Action.Answer)?.isSuccess == true

    fun disconnectFromUi(): Boolean =
        actions?.trySend(Action.Disconnect)?.isSuccess == true

    fun markConnected() {
        actions?.trySend(Action.Activate)
    }

    fun markRemoteEnded() {
        actions?.trySend(Action.RemoteEnded)
    }

    fun close() {
        actions?.close()
        scope.coroutineContext[Job]?.cancel()
    }
}
