package com.aimcall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import com.aimcall.sip.SipEngine
import com.aimcall.telecom.AudioEndpoint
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
    private var lastRegistrationState: RegistrationState? = null
    private var lastRegistrationMessage: String = "Restoring saved SIP account…"
    private var callCallback: ((Call?, Call.State?, String) -> Unit)? = null
    private var audioEndpointsCallback: ((List<AudioEndpoint>, AudioEndpoint?) -> Unit)? = null
    private var speakerStateCallback: ((Boolean) -> Unit)? = null
    private var historyCallback: ((List<CallHistoryEntry>) -> Unit)? = null
    private lateinit var callHistoryStore: CallHistoryStore
    private lateinit var sipAccountStore: SecureSipAccountStore
    private var activeCallDirection = "OUTGOING"
    private var activeCallAddress = "Unknown"
    private var activeCallStartedAt = 0L
    private var activeCallConnectedAt = 0L
    private var activeCallAnswered = false
    private var activeCallRecorded = false
    private lateinit var sipEngine: SipEngine
    private var callForeground = false
    private var serviceForeground = false
    private var incomingCall = false
    private var externalTelecomCall = false
    private var pendingExternalDestination: String? = null
    private var pendingExternalTimeout: Runnable? = null
    private var externalCallSetupTimeout: Runnable? = null
    private var registrationRetryCount = 0
    private var registrationRetryRunnable: Runnable? = null
    private var sipCallInProgress = false
    private var hangupFinalizing = false
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkWasLost = false
    private var networkRecoveryRunnable: Runnable? = null
    private var callWakeLock: PowerManager.WakeLock? = null
    private lateinit var telecomController: TelecomCallController

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkCallback()
        callWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AimCall:ActiveCall").apply {
                setReferenceCounted(false)
            }
        callHistoryStore = CallHistoryStore(applicationContext)
        sipAccountStore = SecureSipAccountStore(applicationContext)
        sipEngine = SipEngine(
            applicationContext,
            onRegistrationChanged = { state, message ->
                mainHandler.post {
                    lastRegistrationState = state
                    lastRegistrationMessage = message
                    registrationCallback?.invoke(state, message)
                    val wasExternalRegistration = pendingExternalDestination != null || externalTelecomCall
                    completePendingExternalCall(state, message)
                    when (state) {
                        RegistrationState.Ok -> cancelRegistrationRetry(resetAttempts = true)
                        RegistrationState.Failed -> if (!wasExternalRegistration) scheduleRegistrationRetry(message)
                        else -> Unit
                    }
                }
            },
            onSpeakerStateChanged = { enabled ->
                mainHandler.post { speakerStateCallback?.invoke(enabled) }
            },
            onCallChanged = { call, state, message ->
                mainHandler.post {
                    Log.i(TAG, "SIP call state=${state ?: "null"}; external=$externalTelecomCall; message=$message")
                    callCallback?.invoke(call, state, message)
                    when (state) {
                        Call.State.IncomingReceived -> {
                            hangupFinalizing = false
                            sipCallInProgress = true
                            incomingCall = true
                            activeCallDirection = "INCOMING"
                            activeCallAddress = call?.remoteAddress?.asStringUriOnly() ?: "Unknown"
                            activeCallStartedAt = System.currentTimeMillis()
                            activeCallConnectedAt = 0L
                            activeCallAnswered = false
                            activeCallRecorded = false
                            val address = call?.remoteAddress?.asStringUriOnly() ?: "sip:unknown@aimcall.local"
                            externalTelecomCall = true
                            val foregroundReady = startCallForeground()
                            runCatching {
                                check(foregroundReady) { "Android did not allow AimCall to start its call foreground service" }
                                SipPhoneAccountManager.register(applicationContext)
                                SipPhoneAccountManager.addIncomingCall(applicationContext, address)
                            }.onFailure {
                                // Keep the in-app call UI as a fallback if the OEM Telecom
                                // implementation refuses the system incoming-call surface.
                                externalTelecomCall = false
                                telecomController.registerCall("Incoming call", address, true)
                            }
                        }
                        Call.State.OutgoingInit -> {
                            hangupFinalizing = false
                            sipCallInProgress = true
                            incomingCall = false
                            activeCallDirection = "OUTGOING"
                            activeCallAddress = call?.remoteAddress?.asStringUriOnly() ?: "Unknown"
                            activeCallStartedAt = System.currentTimeMillis()
                            activeCallConnectedAt = 0L
                            activeCallAnswered = false
                            activeCallRecorded = false
                            val address = call?.remoteAddress?.asStringUriOnly() ?: "sip:outgoing@aimcall.local"
                            if (!externalTelecomCall) telecomController.registerCall("Outgoing call", address, false)
                            AimCallConnectionService.onSipCallState(state, message)
                        }
                        Call.State.StreamsRunning -> {
                            cancelExternalCallSetupTimeout()
                            // Treat confirmed media as authoritative evidence of an active call,
                            // even if an earlier init/progress callback was missed.
                            sipCallInProgress = true
                            activeCallAnswered = true
                            if (activeCallConnectedAt == 0L) activeCallConnectedAt = System.currentTimeMillis()
                            if (!externalTelecomCall) telecomController.markConnected()
                            AimCallConnectionService.onSipCallState(state)
                            incomingCall = false
                            if (callForeground) updateCallNotification() else startCallForeground()
                        }
                        Call.State.End, Call.State.Released, Call.State.Error -> {
                            hangupFinalizing = false
                            cancelExternalCallSetupTimeout()
                            sipCallInProgress = false
                            if (state == Call.State.End || state == Call.State.Error) recordFinishedCall(state)
                            incomingCall = false
                            if (!externalTelecomCall) telecomController.markRemoteEnded()
                            AimCallConnectionService.onSipCallState(state)
                            externalTelecomCall = false
                            pendingExternalDestination = null
                            pendingExternalTimeout?.let(mainHandler::removeCallbacks)
                            pendingExternalTimeout = null
                            stopCallForeground()
                        }
                        else -> Unit
                    }
                }
            }
        )
        telecomController = TelecomCallController(
            applicationContext,
            onAnswerRequested = { runCatching { sipEngine.answerCall(telecomManagedAudio = true) } },
            onDisconnectRequested = { terminateAndFinishCall("Call ended") },
            onCallAdded = { startCallForeground(); Unit }
        )
        // Restore the last account only after the SIP engine and callbacks are ready.
        sipAccountStore.load()?.let { account ->
            lastRegistrationState = RegistrationState.Progress
            lastRegistrationMessage = "Restoring saved SIP account…"
            try {
                SipPhoneAccountManager.register(applicationContext)
                sipEngine.register(account.username, account.password, account.domain, account.port, account.tlsEnabled, account.srtpEnabled, account.stunEnabled, account.iceEnabled, account.stunServer)
            } catch (error: Exception) {
                reportRegistrationStartFailure(error, "Could not restore saved SIP account")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_NOTIFICATION_ANSWER -> answerCall()
            ACTION_NOTIFICATION_HANGUP, ACTION_EXTERNAL_HANGUP -> declineOrHangUp()
            ACTION_EXTERNAL_ANSWER -> answerCall()
            ACTION_EXTERNAL_AUDIO_STATE -> {
                if (externalTelecomCall) {
                    sipEngine.syncTelecomAudioState(
                        intent.getBooleanExtra(EXTRA_EXTERNAL_AUDIO_MUTED, false)
                    )
                }
            }
            ACTION_EXTERNAL_CALL -> intent.getStringExtra(EXTRA_EXTERNAL_DESTINATION)?.let(::handleExternalCall)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /** Called by the visible Activity after it reaches the foreground. */
    fun prepareForExternalCalls(): Boolean = if (callForeground) true else ensureMicrophoneReadyForeground()

    fun setCallbacks(
        onRegistrationChanged: ((RegistrationState, String) -> Unit)?,
        onCallChanged: ((Call?, Call.State?, String) -> Unit)?,
        onAudioEndpointsChanged: ((List<AudioEndpoint>, AudioEndpoint?) -> Unit)?,
        onHistoryChanged: ((List<CallHistoryEntry>) -> Unit)?,
        onSpeakerStateChanged: ((Boolean) -> Unit)? = null
    ) {
        registrationCallback = onRegistrationChanged
        callCallback = onCallChanged
        audioEndpointsCallback = onAudioEndpointsChanged
        historyCallback = onHistoryChanged
        speakerStateCallback = onSpeakerStateChanged
        audioEndpointsCallback?.invoke(emptyList(), null)
        speakerStateCallback?.invoke(sipEngine.isSpeakerEnabled())
        lastRegistrationState?.let { state ->
            onRegistrationChanged?.invoke(state, lastRegistrationMessage)
        }
        onHistoryChanged?.invoke(callHistoryStore.getAll())
    }

    private fun recordFinishedCall(state: Call.State) {
        if (activeCallRecorded || activeCallStartedAt == 0L) return
        activeCallRecorded = true
        val duration = if (activeCallConnectedAt > 0L) {
            ((System.currentTimeMillis() - activeCallConnectedAt) / 1000L).coerceAtLeast(0L)
        } else 0L
        val result = when {
            activeCallDirection == "INCOMING" && !activeCallAnswered -> "MISSED"
            state == Call.State.Error -> "FAILED"
            else -> "COMPLETED"
        }
        callHistoryStore.add(
            CallHistoryEntry(activeCallDirection, activeCallAddress, activeCallStartedAt, duration, result)
        )
        historyCallback?.invoke(callHistoryStore.getAll())
    }

    fun register(username: String, password: String, domain: String, port: Int, tlsEnabled: Boolean = false, srtpEnabled: Boolean = false, stunEnabled: Boolean = false, iceEnabled: Boolean = false, stunServer: String = "") {
        // SipEngine.register() replaces the existing Linphone Core. Never allow
        // that operation to tear down an established or pending call.
        requireNoActiveCallForAccountChange()
        cancelRegistrationRetry(resetAttempts = true)
        cancelNetworkRecovery()
        require(username.isNotBlank() && password.isNotBlank() && domain.isNotBlank()) {
            "SIP username, password and server are required"
        }
        require(port in 1..65535) { "SIP port must be between 1 and 65535" }
        sipAccountStore.save(SipAccount(username, password, domain, port, tlsEnabled, srtpEnabled, stunEnabled, iceEnabled, stunServer))
        lastRegistrationState = RegistrationState.Progress
        lastRegistrationMessage = "Connecting securely to your SIP provider…"
        registrationCallback?.invoke(RegistrationState.Progress, lastRegistrationMessage)
        try {
            ensureMicrophoneReadyForeground()
            SipPhoneAccountManager.register(applicationContext)
            sipEngine.register(username, password, domain, port, tlsEnabled, srtpEnabled, stunEnabled, iceEnabled, stunServer)
        } catch (error: Exception) {
            reportRegistrationStartFailure(error, "Could not start SIP registration")
        }
    }

    private fun reportRegistrationStartFailure(error: Exception, fallback: String) {
        lastRegistrationState = RegistrationState.Failed
        lastRegistrationMessage = error.message ?: fallback
        registrationCallback?.invoke(RegistrationState.Failed, lastRegistrationMessage)
        scheduleRegistrationRetry(lastRegistrationMessage)
    }

    fun reconnectSavedAccount() {
        check(!sipCallInProgress && !externalTelecomCall) { "End the active call before reconnecting" }
        val saved = sipAccountStore.load() ?: error("No saved SIP account is available. Enter your SIP details and connect first.")
        cancelRegistrationRetry(resetAttempts = true)
        cancelNetworkRecovery()
        lastRegistrationState = RegistrationState.Progress
        lastRegistrationMessage = "Manually reconnecting to your SIP provider…"
        registrationCallback?.invoke(RegistrationState.Progress, lastRegistrationMessage)
        try {
            ensureMicrophoneReadyForeground()
            sipEngine.register(saved.username, saved.password, saved.domain, saved.port, saved.tlsEnabled, saved.srtpEnabled, saved.stunEnabled, saved.iceEnabled, saved.stunServer)
        } catch (error: Exception) {
            reportRegistrationStartFailure(error, "Could not reconnect SIP account")
        }
    }

    fun savedSipAccounts(): List<SipAccount> = sipAccountStore.loadAll()

    fun switchSipAccount(accountId: String) {
        requireNoActiveCallForAccountChange()
        val selected = sipAccountStore.setActive(accountId) ?: error("Saved SIP account not found")
        register(selected.username, selected.password, selected.domain, selected.port, selected.tlsEnabled, selected.srtpEnabled, selected.stunEnabled, selected.iceEnabled, selected.stunServer)
    }

    fun removeSipAccount(accountId: String) {
        requireNoActiveCallForAccountChange()
        val removed = sipAccountStore.remove(accountId) ?: return
        if (sipAccountStore.load()?.id == removed.id) sipEngine.unregister()
    }
    fun setCustomRingtone(path: String?) = sipEngine.setCustomRingtone(path)
    fun makeCall(destination: String) = sipEngine.makeCall(destination, telecomManagedAudio = true)

    private fun handleExternalCall(destination: String) {
        if (destination.isBlank()) {
            AimCallConnectionService.failCall("No destination number was supplied")
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AimCallConnectionService.failCall("Microphone permission is required. Open AimCall and allow microphone access, then retry the call.")
            return
        }
        externalTelecomCall = true
        try {
            if (!sipEngine.isInitialized()) {
                val saved = sipAccountStore.load()
                    ?: error("No saved SIP account. Open AimCall and connect your SIP account first.")
                SipPhoneAccountManager.register(applicationContext)
                lastRegistrationState = null
                sipEngine.register(saved.username, saved.password, saved.domain, saved.port, saved.tlsEnabled, saved.srtpEnabled, saved.stunEnabled, saved.iceEnabled, saved.stunServer)
            }
            check(startCallForeground()) { "Android blocked the call service. Open AimCall once and allow microphone/call permissions." }
            when (lastRegistrationState) {
                RegistrationState.Ok -> startExternalSipCall(destination)
                RegistrationState.Failed, RegistrationState.Cleared ->
                    error(lastRegistrationMessage.ifBlank { "SIP account registration failed" })
                else -> {
                    pendingExternalDestination = destination
                    pendingExternalTimeout?.let(mainHandler::removeCallbacks)
                    val timeout = Runnable {
                        if (pendingExternalDestination == destination) {
                            pendingExternalDestination = null
                            pendingExternalTimeout = null
                            externalTelecomCall = false
                            stopCallForeground()
                            AimCallConnectionService.failCall("SIP registration timed out. Check your internet connection and SIP account.")
                        }
                    }
                    pendingExternalTimeout = timeout
                    mainHandler.postDelayed(timeout, EXTERNAL_REGISTRATION_TIMEOUT_MS)
                }
            }
        } catch (error: Exception) {
            pendingExternalDestination = null
            externalTelecomCall = false
            stopCallForeground()
            AimCallConnectionService.failCall(error.message ?: "AimCall could not start the SIP call")
        }
    }

    private fun startExternalSipCall(destination: String) {
        Log.i(TAG, "Starting SIP call from Android Telecom")
        sipEngine.makeCall(destination, telecomManagedAudio = true)
        cancelExternalCallSetupTimeout()
        val timeout = Runnable {
            if (externalTelecomCall && !activeCallAnswered) {
                Log.e(TAG, "SIP call setup timed out before media became active")
                externalCallSetupTimeout = null
                runCatching { sipEngine.declineOrHangUp() }
                externalTelecomCall = false
                stopCallForeground()
                AimCallConnectionService.failCall("SIP call did not connect within 45 seconds. Check the SIP server response and destination number.")
            }
        }
        externalCallSetupTimeout = timeout
        mainHandler.postDelayed(timeout, EXTERNAL_CALL_SETUP_TIMEOUT_MS)
    }

    private fun cancelExternalCallSetupTimeout() {
        externalCallSetupTimeout?.let(mainHandler::removeCallbacks)
        externalCallSetupTimeout = null
    }

    private fun completePendingExternalCall(state: RegistrationState, message: String) {
        val destination = pendingExternalDestination ?: return
        when (state) {
            RegistrationState.Ok -> {
                pendingExternalDestination = null
                pendingExternalTimeout?.let(mainHandler::removeCallbacks)
                pendingExternalTimeout = null
                runCatching { startExternalSipCall(destination) }.onFailure { error ->
                    externalTelecomCall = false
                    stopCallForeground()
                    AimCallConnectionService.failCall(error.message ?: "SIP call could not be started")
                }
            }
            RegistrationState.Failed, RegistrationState.Cleared -> {
                pendingExternalDestination = null
                pendingExternalTimeout?.let(mainHandler::removeCallbacks)
                pendingExternalTimeout = null
                externalTelecomCall = false
                stopCallForeground()
                AimCallConnectionService.failCall(message.ifBlank { "SIP account registration failed" })
            }
            else -> Unit
        }
    }
    fun answerCall() {
        if (externalTelecomCall) {
            runCatching { sipEngine.answerCall(telecomManagedAudio = true) }.onFailure { error ->
                AimCallConnectionService.failCall(error.message ?: "Could not answer SIP call")
            }
            return
        }
        if (!::telecomController.isInitialized || !telecomController.answerFromUi()) {
            // Keep the fallback on the same Telecom-owned audio path as the normal in-app answer.
            sipEngine.answerCall(telecomManagedAudio = true)
        }
    }
    fun declineOrHangUp() {
        // A pending external dial must be cancelled before it can be placed.
        if (pendingExternalDestination != null && !sipCallInProgress) {
            pendingExternalDestination = null
            pendingExternalTimeout?.let(mainHandler::removeCallbacks)
            pendingExternalTimeout = null
            externalTelecomCall = false
            AimCallConnectionService.cancelCall()
            stopCallForeground()
            return
        }
        // Do not wait for Android Telecom's asynchronous disconnect callback.
        // Send SIP BYE immediately, then ask Telecom to release its call surface.
        terminateAndFinishCall("Call ended")
    }

    private fun terminateAndFinishCall(message: String) {
        if (hangupFinalizing) return
        hangupFinalizing = true
        cancelExternalCallSetupTimeout()
        pendingExternalTimeout?.let(mainHandler::removeCallbacks)
        pendingExternalTimeout = null
        pendingExternalDestination = null
        runCatching { sipEngine.declineOrHangUp() }
            .onFailure { Log.e(TAG, "SIP BYE/terminate request failed", it) }
        if (sipCallInProgress) recordFinishedCall(Call.State.End)
        sipCallInProgress = false
        incomingCall = false
        externalTelecomCall = false
        // Release both Telecom integrations without relying on either callback
        // to initiate SIP termination.
        runCatching { if (::telecomController.isInitialized) telecomController.disconnectFromUi() }
            .onFailure { Log.w(TAG, "Could not queue Telecom disconnect", it) }
        runCatching { AimCallConnectionService.finishLocalCall() }
        callCallback?.invoke(null, Call.State.End, message)
        stopCallForeground()
        Log.i(TAG, "Hangup requested: SIP termination sent and local call UI released")
    }
    fun startCallRecording(): String = sipEngine.startRecording()
    fun stopCallRecording(): String? = sipEngine.stopRecording()
    fun setMuted(muted: Boolean) = sipEngine.setMuted(muted)
    fun setSpeakerEnabled(enabled: Boolean) {
        // Linphone alone selects the media output; Telecom is lifecycle-only.
        sipEngine.setSpeakerEnabled(enabled)
    }
    fun setCallHeld(held: Boolean) = sipEngine.setCallHeld(held)
    fun sendDtmf(digit: Char) = sipEngine.sendDtmf(digit)
    fun clearCallHistory() {
        callHistoryStore.clear()
        historyCallback?.invoke(emptyList())
    }

    fun deleteCallHistoryEntry(index: Int): Boolean {
        val removed = callHistoryStore.removeAt(index)
        if (removed) historyCallback?.invoke(callHistoryStore.getAll())
        return removed
    }
    fun selectAudioEndpoint(id: String): Boolean = false

    private fun requireNoActiveCallForAccountChange() {
        check(!sipCallInProgress && !externalTelecomCall && pendingExternalDestination == null) {
            "End the active call or cancel the pending call before disconnecting or removing the SIP account"
        }
    }

    fun unregister() {
        requireNoActiveCallForAccountChange()
        cancelRegistrationRetry(resetAttempts = true)
        cancelNetworkRecovery()
        sipEngine.unregister()
        lastRegistrationState = null
        pendingExternalDestination = null
        pendingExternalTimeout?.let(mainHandler::removeCallbacks)
        pendingExternalTimeout = null
        externalTelecomCall = false
        stopCallForeground(keepMicrophoneReady = false)
    }

    fun forgetAccount() {
        requireNoActiveCallForAccountChange()
        cancelRegistrationRetry(resetAttempts = true)
        cancelNetworkRecovery()
        sipEngine.unregister()
        sipAccountStore.clear()
        SipPhoneAccountManager.unregister(applicationContext)
        pendingExternalDestination = null
        pendingExternalTimeout?.let(mainHandler::removeCallbacks)
        pendingExternalTimeout = null
        externalTelecomCall = false
        lastRegistrationState = null
        stopCallForeground(keepMicrophoneReady = false)
    }

    private fun cancelNetworkRecovery() {
        networkRecoveryRunnable?.let(mainHandler::removeCallbacks)
        networkRecoveryRunnable = null
        networkWasLost = false
    }

    private fun registerNetworkCallback() {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = manager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                mainHandler.post {
                    if (manager.activeNetwork == null) {
                        networkWasLost = true
                        sipEngine.setNetworkReachable(false)
                        if (!sipCallInProgress && !externalTelecomCall) {
                            lastRegistrationState = RegistrationState.Failed
                            lastRegistrationMessage = "Network disconnected. Waiting for internet connection…"
                            registrationCallback?.invoke(RegistrationState.Failed, lastRegistrationMessage)
                        }
                    } else {
                        // Wi-Fi may have been replaced by mobile data already.
                        // Keep the existing Core and let Linphone rebind its transports.
                        sipEngine.setNetworkReachable(true)
                    }
                }
            }

            override fun onAvailable(network: Network) {
                mainHandler.post {
                    // onAvailable also fires during Wi-Fi <-> mobile handover while
                    // the old default network is still being torn down.
                    sipEngine.setNetworkReachable(true)
                    if (!networkWasLost) return@post
                    networkWasLost = false
                    if (sipCallInProgress || externalTelecomCall) {
                        lastRegistrationMessage = "Network restored. SIP media recovery requested…"
                        registrationCallback?.invoke(lastRegistrationState ?: RegistrationState.Progress, lastRegistrationMessage)
                        return@post
                    }
                    networkRecoveryRunnable?.let(mainHandler::removeCallbacks)
                    val recovery = Runnable {
                        networkRecoveryRunnable = null
                        // A second network loss may happen while this delayed recovery is queued.
                        // Do not rebuild the SIP Core unless Android still has an active network.
                        if (manager.activeNetwork == null) {
                            networkWasLost = true
                            return@Runnable
                        }
                        if (sipCallInProgress || pendingExternalDestination != null || externalTelecomCall) return@Runnable
                        val saved = sipAccountStore.load() ?: return@Runnable
                        lastRegistrationMessage = "Network restored. Reconnecting SIP account…"
                        registrationCallback?.invoke(RegistrationState.Progress, lastRegistrationMessage)
                        runCatching {
                            cancelRegistrationRetry(resetAttempts = true)
                            sipEngine.register(saved.username, saved.password, saved.domain, saved.port, saved.tlsEnabled, saved.srtpEnabled, saved.stunEnabled, saved.iceEnabled, saved.stunServer)
                        }.onFailure { error ->
                            lastRegistrationMessage = error.message ?: "SIP reconnection failed"
                            registrationCallback?.invoke(RegistrationState.Failed, lastRegistrationMessage)
                            scheduleRegistrationRetry(lastRegistrationMessage)
                        }
                    }
                    networkRecoveryRunnable = recovery
                    mainHandler.postDelayed(recovery, NETWORK_RECOVERY_DELAY_MS)
                }
            }
        }
        networkCallback = callback
        runCatching { manager.registerDefaultNetworkCallback(callback) }
            .onFailure { networkCallback = null }
    }

    private fun unregisterNetworkCallback() {
        networkRecoveryRunnable?.let(mainHandler::removeCallbacks)
        networkRecoveryRunnable = null
        networkCallback?.let { callback ->
            runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        connectivityManager = null
    }

    private fun scheduleRegistrationRetry(lastError: String) {
        if (registrationRetryCount >= REGISTRATION_RETRY_DELAYS_MS.size) return
        if (pendingExternalDestination != null || externalTelecomCall || sipCallInProgress) return
        // Multiple Failed callbacks for one registration attempt must not consume
        // the bounded retry budget or move the already scheduled retry forward.
        if (registrationRetryRunnable != null) return
        val saved = sipAccountStore.load() ?: return
        val delay = REGISTRATION_RETRY_DELAYS_MS[registrationRetryCount]
        registrationRetryCount += 1
        val retry = Runnable {
            registrationRetryRunnable = null
            if (pendingExternalDestination != null || externalTelecomCall || sipCallInProgress) return@Runnable
            lastRegistrationMessage = "Registration lost. Retrying automatically…"
            registrationCallback?.invoke(lastRegistrationState ?: RegistrationState.Failed, lastRegistrationMessage)
            runCatching {
                sipEngine.register(saved.username, saved.password, saved.domain, saved.port, saved.tlsEnabled, saved.srtpEnabled, saved.stunEnabled, saved.iceEnabled, saved.stunServer)
            }.onFailure { error ->
                lastRegistrationMessage = error.message ?: lastError
                registrationCallback?.invoke(RegistrationState.Failed, lastRegistrationMessage)
                scheduleRegistrationRetry(lastRegistrationMessage)
            }
        }
        registrationRetryRunnable = retry
        mainHandler.postDelayed(retry, delay)
        lastRegistrationMessage = "Registration failed. Automatic retry $registrationRetryCount/${REGISTRATION_RETRY_DELAYS_MS.size} in ${delay / 1000}s. $lastError"
        registrationCallback?.invoke(RegistrationState.Failed, lastRegistrationMessage)
    }

    private fun cancelRegistrationRetry(resetAttempts: Boolean) {
        registrationRetryRunnable?.let(mainHandler::removeCallbacks)
        registrationRetryRunnable = null
        if (resetAttempts) registrationRetryCount = 0
    }

    /**
     * Keep a microphone-capable foreground service alive while the SIP account
     * is configured. This must be entered from a visible Activity (onBind or
     * the account connect/reconnect action) because RECORD_AUDIO is while-in-use
     * on Android 14+. It allows a later stock-dialer/Telecom call to capture mic
     * audio after AimCall itself has moved to the background.
     */
    private fun ensureMicrophoneReadyForeground(): Boolean {
        if (serviceForeground && !callForeground) return true
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Microphone-ready foreground service not started: RECORD_AUDIO permission is missing")
            return false
        }
        return try {
            val notification = buildReadyNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            serviceForeground = true
            callForeground = false
            Log.i(TAG, "Microphone-ready foreground service active before app backgrounding")
            true
        } catch (error: SecurityException) {
            Log.e(TAG, "Android rejected microphone-ready foreground service", error)
            false
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Microphone-ready foreground service could not be promoted", error)
            false
        }
    }

    private fun startCallForeground(): Boolean {
        if (callForeground) return true
        val notification = buildCallNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // The microphone type is essential: Android disables AudioRecord
                // access for target-R+ foreground services unless it is active
                // in the runtime type mask as well as the manifest.
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            serviceForeground = true
            callForeground = true
            // Keep the SIP media thread scheduled while the display is off.
            // Timeout is a safety net in case Android misses a call teardown callback.
            callWakeLock?.let { lock ->
                if (!lock.isHeld) lock.acquire(4 * 60 * 60 * 1000L)
            }
            return true
        } catch (error: SecurityException) {
            Log.e(TAG, "Android rejected phone-call + microphone foreground service promotion", error)
            // Preserve the Telecom call surface if the microphone FGS cannot be
            // upgraded (for example, if AimCall was cold-started in background).
            return startPhoneCallOnlyForeground(notification)
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Phone-call + microphone foreground service could not be promoted", error)
            return startPhoneCallOnlyForeground(notification)
        }
    }

    private fun startPhoneCallOnlyForeground(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        serviceForeground = true
        callForeground = true
        callWakeLock?.let { lock -> if (!lock.isHeld) lock.acquire(4 * 60 * 60 * 1000L) }
        Log.e(TAG, "Call retained with phoneCall-only FGS; microphone capture may be blocked until AimCall is opened")
        true
    } catch (fallbackError: Exception) {
        Log.e(TAG, "Phone-call foreground service fallback also failed", fallbackError)
        false
    }

    private fun updateCallNotification() {
        if (!callForeground) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildCallNotification())
    }

    private fun stopCallForeground(keepMicrophoneReady: Boolean = true) {
        callWakeLock?.let { lock -> if (lock.isHeld) lock.release() }

        // Always remove the CallStyle notification first. Reusing the same
        // foreground notification ID without removing it can leave Android's
        // ongoing-call surface/timer visible after the SIP call has ended.
        if (serviceForeground || callForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        callForeground = false
        serviceForeground = false
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

        // Recreate only the non-call microphone-ready notification after the
        // CallStyle surface has been removed and the FGS type has been downgraded.
        if (keepMicrophoneReady && sipAccountStore.load() != null &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            ensureMicrophoneReadyForeground()
        }
        Log.i(TAG, "Call foreground teardown complete; call notification removed")
    }

    private fun buildReadyNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("AimCall")
            .setContentText("SIP account ready. Available for calls.")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("AimCall")
            .setContentText(if (incomingCall) "Incoming call" else "Call active")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp)

        if (incomingCall) {
            val answerIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, SipService::class.java).setAction(ACTION_NOTIFICATION_ANSWER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setOngoing(true)
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, hangUpIntent, answerIntent))
        } else {
            builder.setOngoing(true)
                .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, hangUpIntent))
        }
        return builder.build()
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
        cancelRegistrationRetry(resetAttempts = true)
        unregisterNetworkCallback()
        pendingExternalTimeout?.let(mainHandler::removeCallbacks)
        pendingExternalTimeout = null
        registrationCallback = null
        callCallback = null
        audioEndpointsCallback = null
        historyCallback = null

        // The SIP engine is being torn down, so the system Telecom connection
        // must not remain visible as an orphaned active/ringing call.
        pendingExternalDestination = null
        externalTelecomCall = false
        sipCallInProgress = false
        incomingCall = false
        AimCallConnectionService.cancelCall()

        if (::telecomController.isInitialized) telecomController.close()
        if (::sipEngine.isInitialized) sipEngine.unregister()
        stopCallForeground(keepMicrophoneReady = false)
        callWakeLock?.let { lock -> if (lock.isHeld) lock.release() }
        callWakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "aimcall_active_call"
        private const val NOTIFICATION_ID = 4102
        private const val EXTERNAL_REGISTRATION_TIMEOUT_MS = 30_000L
        private const val EXTERNAL_CALL_SETUP_TIMEOUT_MS = 45_000L
        private const val TAG = "AimCall-SIP"
        private const val NETWORK_RECOVERY_DELAY_MS = 2_500L
        private val REGISTRATION_RETRY_DELAYS_MS = longArrayOf(3_000L, 8_000L, 20_000L)
        private const val ACTION_NOTIFICATION_HANGUP = "com.aimcall.action.NOTIFICATION_HANGUP"
        private const val ACTION_NOTIFICATION_ANSWER = "com.aimcall.action.NOTIFICATION_ANSWER"
        const val ACTION_EXTERNAL_CALL = "com.aimcall.action.EXTERNAL_CALL"
        const val ACTION_EXTERNAL_HANGUP = "com.aimcall.action.EXTERNAL_HANGUP"
        const val ACTION_EXTERNAL_ANSWER = "com.aimcall.action.EXTERNAL_ANSWER"
        const val ACTION_EXTERNAL_AUDIO_STATE = "com.aimcall.action.EXTERNAL_AUDIO_STATE"
        const val EXTRA_EXTERNAL_AUDIO_MUTED = "com.aimcall.extra.EXTERNAL_AUDIO_MUTED"
        const val EXTRA_EXTERNAL_AUDIO_ROUTE = "com.aimcall.extra.EXTERNAL_AUDIO_ROUTE"
        const val EXTRA_EXTERNAL_DESTINATION = "com.aimcall.extra.EXTERNAL_DESTINATION"
    }
}
