package com.aimcall.telecom

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.util.Log
import android.telecom.DisconnectCause
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * Bridges the SIP call lifecycle to Android Telecom.
 * Liblinphone remains the media/signalling provider; Telecom owns system call
 * coordination and audio endpoint arbitration.
 */
data class AudioEndpoint(val id: String, val name: String, val type: Int)

class TelecomCallController(
    context: Context,
    private val onAnswerRequested: () -> Unit,
    private val onDisconnectRequested: () -> Unit,
    private val onCallAdded: () -> Unit,
    private val onAudioEndpointsChanged: (List<AudioEndpoint>, AudioEndpoint?) -> Unit
) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val callsManager = CallsManager(context.applicationContext).apply {
        registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var callJob: Job? = null
    private val callObserverJobs = mutableListOf<Job>()
    private var actions: Channel<Action>? = null
    private var latestEndpoints: List<AudioEndpoint> = emptyList()
    private var currentEndpoint: AudioEndpoint? = null
    private var latestFrameworkEndpoints: List<CallEndpointCompat> = emptyList()

    private sealed interface Action {
        data object Answer : Action
        data object Disconnect : Action
        data object Activate : Action
        data object RemoteEnded : Action
        data class SelectEndpoint(val id: String) : Action
    }

    fun registerCall(displayName: String, address: String, incoming: Boolean) {
        if (callJob?.isActive == true) return
        callObserverJobs.forEach { it.cancel() }
        callObserverJobs.clear()
        latestEndpoints = emptyList()
        latestFrameworkEndpoints = emptyList()
        currentEndpoint = null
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
                        callControl.availableEndpoints.collect { endpoints ->
                            latestFrameworkEndpoints = endpoints
                            latestEndpoints = endpoints.map {
                                AudioEndpoint(it.identifier.toString(), it.name.toString(), it.type)
                            }
                            onAudioEndpointsChanged(latestEndpoints, currentEndpoint)
                        }
                    }
                    callObserverJobs += scope.launch {
                        callControl.currentCallEndpoint.collect { endpoint ->
                            currentEndpoint = AudioEndpoint(
                                endpoint.identifier.toString(), endpoint.name.toString(), endpoint.type
                            )
                            onAudioEndpointsChanged(latestEndpoints, currentEndpoint)
                        }
                    }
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
                            is Action.SelectEndpoint -> {
                                val endpoint = latestEndpoints.firstOrNull { it.id == action.id }
                                val target = endpoint?.let { selected ->
                                    // Resolve the exact framework endpoint from the latest endpoint flow.
                                    latestFrameworkEndpoints.firstOrNull { it.identifier.toString() == selected.id }
                                }
                                if (target != null) {
                                    when (val result = callControl.requestEndpointChange(target)) {
                                        is CallControlResult.Success -> Log.i(TAG, "Telecom endpoint request accepted: id=${target.identifier}, type=${target.type}")
                                        is CallControlResult.Error -> Log.e(TAG, "Telecom endpoint request rejected: id=${target.identifier}, type=${target.type}, error=${result}")
                                    }
                                } else {
                                    Log.e(TAG, "Telecom endpoint request failed: requestedId=${action.id}; available=${latestEndpoints}")
                                }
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
                latestEndpoints = emptyList()
                latestFrameworkEndpoints = emptyList()
                currentEndpoint = null
                onAudioEndpointsChanged(emptyList(), null)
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

    fun selectEndpoint(id: String): Boolean =
        actions?.trySend(Action.SelectEndpoint(id))?.isSuccess == true

    fun selectSpeaker(enabled: Boolean): Boolean {
        val targetTypes = if (enabled) {
            listOf(CallEndpointCompat.TYPE_SPEAKER)
        } else {
            // A 3.5 mm headset replaces the earpiece route. Prefer the wired
            // endpoint when the user turns speakerphone off.
            listOf(CallEndpointCompat.TYPE_WIRED_HEADSET, CallEndpointCompat.TYPE_EARPIECE)
        }
        val endpoint = targetTypes.firstNotNullOfOrNull { type ->
            latestEndpoints.firstOrNull { it.type == type }
        } ?: run {
            Log.e(TAG, "No Telecom endpoint for speakerEnabled=$enabled; available=$latestEndpoints")
            return false
        }
        Log.i(TAG, "Selecting Telecom endpoint: speakerEnabled=$enabled; name=${endpoint.name}; type=${endpoint.type}")
        return selectEndpoint(endpoint.id)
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
