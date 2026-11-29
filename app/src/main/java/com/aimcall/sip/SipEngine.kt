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

    fun makeCall(destination: String) {
        val sipCore = core ?: error("Connect the SIP account first")
        require(destination.isNotBlank()) { "Enter a phone number or SIP address" }
        check(account != null) { "SIP account is not ready" }
        val target = if (destination.startsWith("sip:", ignoreCase = true)) {
            destination
        } else {
            val domain = registeredDomain ?: error("SIP account domain is unavailable")
            "sip:${destination.trim()}@$domain"
        }
        val address = factory.createAddress(target) ?: error("Invalid destination")
        val call = sipCore.inviteAddress(address) ?: error("Could not start the call")
        activeCall = call
    }

    fun answerCall() {
        val call = activeCall ?: core?.currentCall ?: error("No incoming call")
        check(call.accept() == 0) { "Could not answer the call" }
    }

    fun declineOrHangUp() {
        val call = activeCall ?: core?.currentCall ?: return
        call.terminate()
    }

    fun setMuted(muted: Boolean) {
        val sipCore = core ?: error("Connect the SIP account first")
        check(sipCore.inCall()) { "Mute is available during a call" }
        sipCore.setMicEnabled(!muted)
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
