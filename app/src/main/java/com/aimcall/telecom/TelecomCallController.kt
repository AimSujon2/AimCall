package com.aimcall.telecom

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.util.Log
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * Bridges the SIP call lifecycle to Android Telecom.
 * Liblinphone owns SIP media and audio-device routing. Telecom coordinates
 * system call lifecycle, activation, answer and disconnect only.
 */
data class AudioEndpoint(val id: String, val name: String, val type: Int)

class TelecomCallController(
    context: Context,
    private val onAnswerRequested: () -> Unit,
    private val onDisconnectRequested: () -> Unit,
    private val onCallAdded: () -> Unit
) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val callsManager = CallsManager(context.applicationContext).apply {
        registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var callJob: Job? = null
    private val callObserverJobs = mutableListOf<Job>()
    private var actions: Channel<Action>? = null

    private sealed interface Action {
        data object Answer : Action
        data object Disconnect : Action
        data object Activate : Action
        data object RemoteEnded : Action
    }

    fun registerCall(displayName: String, address: String, incoming: Boolean) {
        if (callJob?.isActive == true) return
        callObserverJobs.forEach { it.cancel() }
        callObserverJobs.clear()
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
                    {
                        Log.i(TAG, "Telecom onSetActive callback; audioMode=${audioManager?.mode}")
                    },
                    {
                        Log.i(TAG, "Telecom onSetInactive callback; audioMode=${audioManager?.mode}")
                    }
                ) {
                    val callControl = this
                    onCallAdded()
                    callObserverJobs += scope.launch {
                        channel.consumeAsFlow().collect { action ->
                            when (action) {
                            Action.Answer -> {
                                when (callControl.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL)) {
                                    is CallControlResult.Success -> onAnswerRequested()
                                    is CallControlResult.Error -> Unit
                                }
                            }
                            Action.Disconnect -> {
                                // This action is sent by the app after it has already
                                // initiated SIP termination. Do not call back into the
                                // service and re-enter its hangup path.
                                callControl.disconnect(DisconnectCause(DisconnectCause.LOCAL))
                            }
                            Action.Activate -> {
                                when (val result = callControl.setActive()) {
                                    is CallControlResult.Success -> {
                                        Log.i(TAG, "Telecom call setActive succeeded")
                                        delay(200)
                                        val mode = audioManager?.mode
                                        if (mode == AudioManager.MODE_IN_COMMUNICATION) {
                                            Log.i(TAG, "Telecom audio mode verified: MODE_IN_COMMUNICATION")
                                        } else {
                                            Log.w(TAG, "Telecom setActive succeeded but AudioManager mode=$mode, expected MODE_IN_COMMUNICATION")
                                        }
                                    }
                                    is CallControlResult.Error -> {
                                        Log.e(TAG, "Telecom call setActive failed: $result")
                                    }
                                }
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
                callObserverJobs.forEach(Job::cancel)
                callObserverJobs.clear()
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

    companion object { private const val TAG = "AimCall-TelecomAudio" }

    fun close() {
        callObserverJobs.forEach(Job::cancel)
        callObserverJobs.clear()
        actions?.close()
        scope.coroutineContext[Job]?.cancel()
    }
}
