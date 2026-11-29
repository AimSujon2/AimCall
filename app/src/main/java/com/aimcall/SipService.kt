package com.aimcall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.aimcall.sip.SipEngine
import com.aimcall.telecom.TelecomCallController
import org.linphone.core.Call
import org.linphone.core.RegistrationState

/**
 * Owns the SIP engine independently of MainActivity.
 *
 * The service is started when the account is configured and bound by the UI.
 * During an established media session it promotes itself to a microphone
 * foreground service so Android is aware that an ongoing call is using audio.
 */
class SipService : Service() {
    inner class LocalBinder : Binder() {
        fun service(): SipService = this@SipService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registrationCallback: ((RegistrationState, String) -> Unit)? = null
    private var callCallback: ((Call?, Call.State?, String) -> Unit)? = null
    private lateinit var sipEngine: SipEngine
    private var callForeground = false
    private lateinit var telecomController: TelecomCallController

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        sipEngine = SipEngine(
            applicationContext,
            onRegistrationChanged = { state, message ->
                mainHandler.post { registrationCallback?.invoke(state, message) }
            },
            onCallChanged = { call, state, message ->
                mainHandler.post {
                    callCallback?.invoke(call, state, message)
                    when (state) {
                        Call.State.IncomingReceived -> {
                            val address = call?.remoteAddress?.asStringUriOnly() ?: "sip:unknown@aimcall.local"
                            telecomController.registerCall("Incoming call", address, true)
                            startCallForeground()
                        }
                        Call.State.OutgoingInit -> {
                            val address = call?.remoteAddress?.asStringUriOnly() ?: "sip:outgoing@aimcall.local"
                            telecomController.registerCall("Outgoing call", address, false)
                            startCallForeground()
                        }
                        Call.State.StreamsRunning -> {
                            telecomController.markConnected()
                            startCallForeground()
                        }
                        Call.State.End, Call.State.Released, Call.State.Error -> {
                            telecomController.markRemoteEnded()
                            stopCallForeground()
                        }
                        else -> Unit
                    }
                }
            }
        )
        telecomController = TelecomCallController(
            applicationContext,
            onAnswerRequested = { runCatching { sipEngine.answerCall() } },
            onDisconnectRequested = { runCatching { sipEngine.declineOrHangUp() } }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_NOTIFICATION_HANGUP) {
            declineOrHangUp()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setCallbacks(
        onRegistrationChanged: ((RegistrationState, String) -> Unit)?,
        onCallChanged: ((Call?, Call.State?, String) -> Unit)?
    ) {
        registrationCallback = onRegistrationChanged
        callCallback = onCallChanged
    }

    fun register(username: String, password: String, domain: String, port: Int) =
        sipEngine.register(username, password, domain, port)

    fun makeCall(destination: String) = sipEngine.makeCall(destination)
    fun answerCall() {
        if (!::telecomController.isInitialized || !telecomController.answerFromUi()) sipEngine.answerCall()
    }
    fun declineOrHangUp() {
        if (!::telecomController.isInitialized || !telecomController.disconnectFromUi()) sipEngine.declineOrHangUp()
    }
    fun setMuted(muted: Boolean) = sipEngine.setMuted(muted)

    fun unregister() {
        sipEngine.unregister()
        stopCallForeground()
    }

    private fun startCallForeground() {
        if (callForeground) return
        val notification = buildCallNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                    } else {
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    }
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            callForeground = true
        } catch (_: SecurityException) {
            // A microphone FGS can only be promoted while the app meets Android's
            // while-in-use permission rules. The call remains managed by this service.
        } catch (_: IllegalStateException) {
            // Android may reject promotion if the service was started from background.
        }
    }

    private fun stopCallForeground() {
        if (!callForeground) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        callForeground = false
    }

    private fun buildCallNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hangUpIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SipService::class.java).setAction(ACTION_NOTIFICATION_HANGUP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val caller = Person.Builder().setName("AimCall").build()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("AimCall")
            .setContentText("Call active")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(openApp)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, hangUpIntent))
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ongoing calls",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shows when an AimCall conversation is active" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        registrationCallback = null
        callCallback = null
        if (::telecomController.isInitialized) telecomController.close()
        if (::sipEngine.isInitialized) sipEngine.unregister()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "aimcall_active_call"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_NOTIFICATION_HANGUP = "com.aimcall.action.NOTIFICATION_HANGUP"
    }
}
