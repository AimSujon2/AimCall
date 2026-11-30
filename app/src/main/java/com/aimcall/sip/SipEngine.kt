package com.aimcall.sip

import android.content.Context
import org.linphone.core.Account
import org.linphone.core.Core
import org.linphone.core.CoreListenerStub
import org.linphone.core.Call
import org.linphone.core.Factory
import org.linphone.core.RegistrationState
import org.linphone.core.TransportType

/**
 * Owns one Liblinphone Core instance and a single SIP account.
 * Credentials are supplied at runtime and are never written to source control.
 */
class SipEngine(
    context: Context,
    private val onRegistrationChanged: (RegistrationState, String) -> Unit,
    private val onCallChanged: (Call?, Call.State?, String) -> Unit
) {
    private val appContext = context.applicationContext
    private val factory = Factory.instance()
    private var core: Core? = null
    private var account: Account? = null
    private var activeCall: Call? = null
    private var registeredDomain: String? = null

    private val listener = object : CoreListenerStub() {
        override fun onAccountRegistrationStateChanged(
            core: Core,
            account: Account,
            state: RegistrationState,
            message: String
        ) {
            onRegistrationChanged(state, message)
        }

        override fun onCallStateChanged(
            core: Core,
            call: Call,
            state: Call.State,
            message: String
        ) {
            if (state == Call.State.StreamsRunning) {
                // Explicitly restore capture after media negotiation. CallParams only
                // controls the initial state; Call controls the live microphone.
                core.setMicEnabled(true)
                call.setMicrophoneMuted(false)
            }
            activeCall = if (state == Call.State.End || state == Call.State.Released || state == Call.State.Error) null else call
            onCallChanged(activeCall, state, message)
        }
    }

    fun register(username: String, password: String, domain: String, port: Int = 5060) {
        require(username.isNotBlank()) { "SIP username is required" }
        require(password.isNotBlank()) { "SIP password is required" }
        require(domain.isNotBlank()) { "SIP server is required" }
        require(port in 1..65535) { "Invalid SIP port" }

        unregister()
        registeredDomain = domain
        val sipCore = factory.createCore(null, null, appContext)
        core = sipCore
        sipCore.addListener(listener)
        try {
            check(sipCore.start() == 0) { "Liblinphone Core failed to start" }

        val identity = factory.createAddress("sip:$username@$domain")
            ?: error("Could not create SIP identity")
        val server = factory.createAddress("sip:$domain:$port;transport=udp")
            ?: error("Could not create SIP server address")

        val params = sipCore.createAccountParams()
        check(params.setIdentityAddress(identity) == 0) { "Invalid SIP identity" }
        check(params.setServerAddress(server) == 0) { "Invalid SIP server address" }
        params.setTransport(TransportType.Udp)
        val natPolicy = sipCore.createNatPolicy()
        natPolicy.setStunServer("stun.zoiper.com:3478")
        natPolicy.setStunEnabled(true)
        params.setNatPolicy(natPolicy)
        params.setExpires(60)
        params.setRegisterEnabled(true)

        val authInfo = factory.createAuthInfo(username, username, password, null, null, domain)
        sipCore.addAuthInfo(authInfo)

        val sipAccount = sipCore.createAccount(params)
        check(sipCore.addAccount(sipAccount) == 0) { "Could not add SIP account" }
        sipCore.setDefaultAccount(sipAccount)
        account = sipAccount
        } catch (error: Exception) {
            unregister()
            throw error
        }
    }

    fun makeCall(destination: String, telecomManagedAudio: Boolean = false) {
        val sipCore = core ?: error("Connect the SIP account first")
        require(destination.isNotBlank()) { "Enter a phone number or SIP address" }
        check(account != null) { "SIP account is not ready" }
        check(!sipCore.inCall()) { "Another call is already active. End it before placing a new call." }
        val target = if (destination.startsWith("sip:", ignoreCase = true)) {
            destination
        } else {
            val domain = registeredDomain ?: error("SIP account domain is unavailable")
            "sip:${destination.trim()}@$domain"
        }
        val address = factory.createAddress(target) ?: error("Invalid destination")

        // Build explicit bidirectional audio parameters and select the system's
        // current default microphone instead of relying on implicit SDK defaults.
        // When Android Telecom owns this call, it controls audio focus and routing.
        // Reconfiguring AudioManager here can steal the route and mute the SIP uplink.
        if (!telecomManagedAudio) sipCore.configureAudioSession()
        sipCore.setMicEnabled(true)
        val callParams = sipCore.createCallParams(null)
            ?: error("Could not create call audio parameters")
        callParams.setAudioEnabled(true)
        callParams.setMicEnabled(true)
        // Always bind the SIP uplink to Linphone's current Android microphone
        // device. Telecom-managed ConnectionService calls still need an explicit
        // capture device; Telecom owns routing/focus, not Linphone's media source.
        sipCore.defaultInputAudioDevice?.let { callParams.setInputAudioDevice(it) }

        val call = sipCore.inviteAddressWithParams(address, callParams)
            ?: error("Could not start the call")
        sipCore.defaultInputAudioDevice?.let { call.setInputAudioDevice(it) }
        call.setMicrophoneMuted(false)
        activeCall = call
    }

    fun answerCall(telecomManagedAudio: Boolean = false) {
        val sipCore = core ?: error("Connect the SIP account first")
        val call = activeCall ?: sipCore.currentCall ?: error("No incoming call")
        if (!telecomManagedAudio) sipCore.configureAudioSession()
        // Incoming Telecom-managed calls also need an explicit Linphone capture
        // device. Do not change AudioManager routing when Telecom owns the call.
        sipCore.defaultInputAudioDevice?.let { call.setInputAudioDevice(it) }
        sipCore.setMicEnabled(true)
        check(call.accept() == 0) { "Could not answer the call" }
        call.setMicrophoneMuted(false)
    }

    fun declineOrHangUp() {
        val call = activeCall ?: core?.currentCall ?: return
        call.terminate()
    }

    fun sendDtmf(digit: Char) {
        require(digit in "0123456789*#") { "Unsupported keypad tone" }
        val call = activeCall ?: core?.currentCall ?: error("No active call")
        check(call.state == Call.State.StreamsRunning) { "Keypad tones are available during an active call" }
        check(call.sendDtmf(digit) == 0) { "Could not send keypad tone" }
    }

    fun setMuted(muted: Boolean) {
        val sipCore = core ?: error("Connect the SIP account first")
        check(sipCore.inCall()) { "Mute is available during a call" }
        sipCore.setMicEnabled(!muted)
    }

    /**
     * Mirrors Android Telecom's managed-call mute state into the active
     * Liblinphone media session without changing AudioManager routing.
     */
    fun syncTelecomAudioState(muted: Boolean) {
        val sipCore = core ?: return
        if (!sipCore.inCall()) return
        sipCore.setMicEnabled(!muted)
        (activeCall ?: sipCore.currentCall)?.setMicrophoneMuted(muted)
    }

    fun unregister() {
        val oldCore = core ?: return
        try {
            account?.let { oldCore.removeAccount(it) }
            oldCore.removeListener(listener)
            oldCore.stop()
        } finally {
            account = null
            activeCall = null
            registeredDomain = null
            core = null
        }
    }

    fun isInitialized(): Boolean = core != null
}
