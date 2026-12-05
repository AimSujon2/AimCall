package com.aimcall

import android.content.Intent
import android.media.AudioManager
import android.util.Log
import android.os.Build
import android.telecom.Connection
import android.telecom.CallAudioState
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import org.linphone.core.Call

/** Bridges Android Telecom calls to the single active Linphone SIP call. */
class AimCallConnectionService : ConnectionService() {
    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val address = request.address ?: return Connection.createFailedConnection(
            DisconnectCause(DisconnectCause.ERROR, "No phone number was supplied")
        )
        val destination = if (address.scheme.equals("sip", true)) {
            address.schemeSpecificPart
        } else {
            address.schemeSpecificPart.substringBefore(";").trim()
        }
        if (destination.isBlank()) return Connection.createFailedConnection(
            DisconnectCause(DisconnectCause.ERROR, "Invalid phone number")
        )
        if (activeConnection != null) return Connection.createFailedConnection(
            DisconnectCause(DisconnectCause.BUSY, "Another AimCall call is already active")
        )

        val connection = AimCallConnection(this)
        connection.setAddress(address, TelecomManager.PRESENTATION_ALLOWED)
        connection.setCallerDisplayName(destination, TelecomManager.PRESENTATION_ALLOWED)
        connection.setAudioModeIsVoip(true)
        connection.setInitializing()
        activeConnection = connection

        try {
            val intent = Intent(this, SipService::class.java)
                .setAction(SipService.ACTION_EXTERNAL_CALL)
                .putExtra(SipService.EXTRA_EXTERNAL_DESTINATION, destination)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
            connection.setDialing()
        } catch (error: Exception) {
            connection.finish(DisconnectCause(DisconnectCause.ERROR, error.message ?: "Could not start AimCall"))
        }
        return connection
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val address = request.address ?: return Connection.createFailedConnection(
            DisconnectCause(DisconnectCause.ERROR, "Incoming caller address is unavailable")
        )
        if (activeConnection != null) return Connection.createFailedConnection(
            DisconnectCause(DisconnectCause.BUSY, "AimCall is already handling a call")
        )
        val connection = AimCallConnection(this)
        connection.setAddress(address, TelecomManager.PRESENTATION_ALLOWED)
        connection.setCallerDisplayName(
            address.schemeSpecificPart.substringBefore("@").ifBlank { "SIP caller" },
            TelecomManager.PRESENTATION_ALLOWED
        )
        connection.setAudioModeIsVoip(true)
        connection.setRinging()
        activeConnection = connection
        return connection
    }

    private class AimCallConnection(private val owner: AimCallConnectionService) : Connection() {
        private var finished = false
        private fun dispatchCallAction(action: String) {
            try {
                owner.startService(Intent(owner, SipService::class.java).setAction(action))
            } catch (error: Exception) {
                finish(DisconnectCause(DisconnectCause.ERROR, error.message ?: "Android could not deliver the call action to AimCall"))
            }
        }

        override fun onCallAudioStateChanged(state: CallAudioState) {
            super.onCallAudioStateChanged(state)
            val audioManager = owner.getSystemService(AudioManager::class.java)
            val inputDevices = audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                ?.joinToString { "${it.productName}/type=${it.type}" }
            Log.i(
                TAG,
                "Telecom audio callback: muted=${state.isMuted}; route=${state.route}; " +
                    "supportedRoutes=${state.supportedRouteMask}; mode=${audioManager?.mode}; " +
                    "systemMicMuted=${audioManager?.isMicrophoneMute}; inputs=$inputDevices"
            )
            // Telecom owns the managed call's audio focus and mute state. Keep
            // Liblinphone's live capture state synchronized with that state.
            try {
                owner.startService(
                    Intent(owner, SipService::class.java)
                        .setAction(SipService.ACTION_EXTERNAL_AUDIO_STATE)
                        .putExtra(SipService.EXTRA_EXTERNAL_AUDIO_MUTED, state.isMuted)
                )
            } catch (_: Exception) {
                // The SIP media callback also restores capture when streams start.
            }
        }

        override fun onAnswer() {
            dispatchCallAction(SipService.ACTION_EXTERNAL_ANSWER)
        }

        override fun onReject() {
            dispatchCallAction(SipService.ACTION_EXTERNAL_HANGUP)
            finish(DisconnectCause(DisconnectCause.REJECTED))
        }

        override fun onDisconnect() {
            dispatchCallAction(SipService.ACTION_EXTERNAL_HANGUP)
            finish(DisconnectCause(DisconnectCause.LOCAL))
        }

        override fun onAbort() {
            dispatchCallAction(SipService.ACTION_EXTERNAL_HANGUP)
            finish(DisconnectCause(DisconnectCause.CANCELED))
        }

        fun markActive() {
            if (!finished) {
                setActive()
                val mode = owner.getSystemService(AudioManager::class.java)?.mode
                if (mode == AudioManager.MODE_IN_COMMUNICATION) {
                    Log.i(TAG, "Legacy Telecom call activated; MODE_IN_COMMUNICATION verified")
                } else {
                    Log.w(TAG, "Legacy Telecom call activated but AudioManager mode=$mode, expected MODE_IN_COMMUNICATION")
                }
            }
        }

        fun finishLocal(cause: DisconnectCause) {
            finish(cause)
        }

        fun finish(cause: DisconnectCause) {
            if (finished) return
            finished = true
            setDisconnected(cause)
            destroy()
            if (activeConnection === this) activeConnection = null
        }
    }

    companion object {
        private const val TAG = "AimCall-Telecom"
        @Volatile private var activeConnection: AimCallConnection? = null

        fun onSipCallState(state: Call.State, message: String = "") {
            val connection = activeConnection ?: return
            when (state) {
                Call.State.OutgoingInit, Call.State.OutgoingProgress, Call.State.OutgoingRinging -> connection.setDialing()
                Call.State.StreamsRunning -> connection.markActive()
                Call.State.End, Call.State.Released, Call.State.Error -> {
                    val code = if (state == Call.State.Error) DisconnectCause.ERROR else DisconnectCause.REMOTE
                    connection.finish(DisconnectCause(code, message))
                }
                else -> Unit
            }
        }

        fun failCall(message: String) {
            activeConnection?.finish(DisconnectCause(DisconnectCause.ERROR, message))
        }

        fun cancelCall() {
            activeConnection?.finish(DisconnectCause(DisconnectCause.CANCELED, "Call cancelled"))
        }

        fun finishLocalCall() {
            activeConnection?.finishLocal(DisconnectCause(DisconnectCause.LOCAL))
        }
    }
}
