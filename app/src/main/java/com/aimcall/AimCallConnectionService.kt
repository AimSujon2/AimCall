package com.aimcall

import android.content.Intent
import android.os.Build
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import androidx.core.content.ContextCompat
import org.linphone.core.Call

/** Handles outgoing calls routed to AimCall by Android's default dialer. */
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

        val connection = AimCallConnection(this)
        connection.setAddress(address, android.telecom.TelecomManager.PRESENTATION_ALLOWED)
        connection.setCallerDisplayName(destination, android.telecom.TelecomManager.PRESENTATION_ALLOWED)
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

    private class AimCallConnection(private val owner: AimCallConnectionService) : Connection() {
        override fun onDisconnect() {
            owner.startService(Intent(owner, SipService::class.java).setAction(SipService.ACTION_EXTERNAL_HANGUP))
            finish(DisconnectCause(DisconnectCause.LOCAL))
        }

        override fun onAbort() {
            owner.startService(Intent(owner, SipService::class.java).setAction(SipService.ACTION_EXTERNAL_HANGUP))
            finish(DisconnectCause(DisconnectCause.CANCELED))
        }

        fun finish(cause: DisconnectCause) {
            setDisconnected(cause)
            destroy()
            if (activeConnection === this) activeConnection = null
        }
    }

    companion object {
        @Volatile private var activeConnection: AimCallConnection? = null

        fun onSipCallState(state: Call.State) {
            val connection = activeConnection ?: return
            when (state) {
                Call.State.OutgoingInit, Call.State.OutgoingProgress, Call.State.OutgoingRinging -> connection.setDialing()
                Call.State.StreamsRunning -> connection.setActive()
                Call.State.End, Call.State.Released, Call.State.Error -> {
                    val cause = if (state == Call.State.Error) DisconnectCause.ERROR else DisconnectCause.REMOTE
                    connection.finish(DisconnectCause(cause))
                }
                else -> Unit
            }
        }

        fun failCall(message: String) {
            activeConnection?.finish(DisconnectCause(DisconnectCause.ERROR, message))
        }
    }
}
