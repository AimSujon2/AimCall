package com.aimcall.sip

import android.content.Context
import android.telecom.CallAudioState
import android.util.Log
import androidx.core.telecom.CallEndpointCompat
import org.linphone.core.Account
import org.linphone.core.AudioDevice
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
    @Volatile private var preferredAudioRoute: AudioDevice.Type? = null

    private val listener = object : CoreListenerStub() {
        override fun onAudioDevicesListUpdated(core: Core) {
            Log.i(TAG, "Linphone audio device list updated")
            applyPreferredAudioRoute(core, activeCall ?: core.currentCall)
        }

        override fun onAudioDeviceChanged(core: Core, audioDevice: AudioDevice) {
            Log.i(TAG, "Linphone active audio device=${audioDevice.deviceName}; type=${audioDevice.type}")
        }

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
                applyPreferredAudioRoute(core, call)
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

        // Let Linphone follow Android's active route unless Telecom has supplied
        // an explicit endpoint. Pinning the current default input here can lock
        // calls to the handset microphone after a headset is connected.
        if (!telecomManagedAudio) sipCore.configureAudioSession()
        applyPreferredAudioRoute(sipCore, null)
        sipCore.setMicEnabled(true)
        val callParams = sipCore.createCallParams(null)
            ?: error("Could not create call audio parameters")
        callParams.setAudioEnabled(true)
        callParams.setMicEnabled(true)
        preferredAudioRoute?.let {
            val devices = selectDevicesForRoute(sipCore, it)
            devices.first?.let(callParams::setInputAudioDevice)
            devices.second?.let(callParams::setOutputAudioDevice)
        }

        val call = sipCore.inviteAddressWithParams(address, callParams)
            ?: error("Could not start the call")
        applyPreferredAudioRoute(sipCore, call)
        call.setMicrophoneMuted(false)
        activeCall = call
    }

    fun answerCall(telecomManagedAudio: Boolean = false) {
        val sipCore = core ?: error("Connect the SIP account first")
        val call = activeCall ?: sipCore.currentCall ?: error("No incoming call")
        if (!telecomManagedAudio) sipCore.configureAudioSession()
        // Do not pin incoming calls to the handset microphone. Mirror the route
        // currently selected by Android Telecom, when one has been reported.
        applyPreferredAudioRoute(sipCore, call)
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

    /** Mirror the legacy ConnectionService audio route into Linphone's media devices. */
    fun syncTelecomAudioRoute(route: Int) {
        val type = when (route) {
            CallAudioState.ROUTE_BLUETOOTH -> AudioDevice.Type.Bluetooth
            CallAudioState.ROUTE_WIRED_HEADSET -> AudioDevice.Type.Headset
            CallAudioState.ROUTE_SPEAKER -> AudioDevice.Type.Speaker
            CallAudioState.ROUTE_EARPIECE -> AudioDevice.Type.Earpiece
            else -> null
        } ?: return
        preferredAudioRoute = type
        core?.let { applyPreferredAudioRoute(it, activeCall ?: it.currentCall) }
    }

    /** Mirror the AndroidX Core-Telecom endpoint used by the in-app call flow. */
    fun syncTelecomAudioEndpoint(endpointType: Int) {
        val type = when (endpointType) {
            CallEndpointCompat.TYPE_BLUETOOTH -> AudioDevice.Type.Bluetooth
            CallEndpointCompat.TYPE_WIRED_HEADSET -> AudioDevice.Type.Headset
            CallEndpointCompat.TYPE_SPEAKER -> AudioDevice.Type.Speaker
            CallEndpointCompat.TYPE_EARPIECE -> AudioDevice.Type.Earpiece
            else -> null
        } ?: return
        preferredAudioRoute = type
        core?.let { applyPreferredAudioRoute(it, activeCall ?: it.currentCall) }
    }

    private fun applyPreferredAudioRoute(sipCore: Core, call: Call?) {
        val route = preferredAudioRoute ?: return
        val (input, output) = selectDevicesForRoute(sipCore, route)
        if (input == null && output == null) {
            Log.w(TAG, "No Linphone audio device available for route=$route; devices=${describeAudioDevices(sipCore)}")
            return
        }
        input?.let {
            sipCore.setDefaultInputAudioDevice(it)
            call?.setInputAudioDevice(it)
        }
        output?.let {
            sipCore.setDefaultOutputAudioDevice(it)
            call?.setOutputAudioDevice(it)
        }
        Log.i(TAG, "Applied SIP audio route=$route input=${input?.deviceName} output=${output?.deviceName}")
    }

    private fun selectDevicesForRoute(
        sipCore: Core,
        route: AudioDevice.Type
    ): Pair<AudioDevice?, AudioDevice?> {
        val devices = sipCore.extendedAudioDevices
        fun first(types: List<AudioDevice.Type>, capability: AudioDevice.Capabilities): AudioDevice? =
            devices.firstOrNull { it.type in types && it.hasCapability(capability) }

        val inputTypes = when (route) {
            AudioDevice.Type.Bluetooth -> listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.HearingAid, AudioDevice.Type.Telephony)
            AudioDevice.Type.Headset -> listOf(AudioDevice.Type.Headset, AudioDevice.Type.GenericUsb, AudioDevice.Type.HearingAid)
            else -> emptyList()
        }
        val outputTypes = when (route) {
            AudioDevice.Type.Bluetooth -> listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.BluetoothA2DP, AudioDevice.Type.HearingAid)
            AudioDevice.Type.Headset -> listOf(AudioDevice.Type.Headset, AudioDevice.Type.Headphones, AudioDevice.Type.GenericUsb, AudioDevice.Type.HearingAid)
            AudioDevice.Type.Speaker -> listOf(AudioDevice.Type.Speaker)
            AudioDevice.Type.Earpiece -> listOf(AudioDevice.Type.Earpiece)
            else -> emptyList()
        }
        val input = first(inputTypes, AudioDevice.Capabilities.CapabilityRecord)
            ?: sipCore.defaultInputAudioDevice
            ?: first(listOf(AudioDevice.Type.Microphone), AudioDevice.Capabilities.CapabilityRecord)
        val output = first(outputTypes, AudioDevice.Capabilities.CapabilityPlay)
            ?: sipCore.defaultOutputAudioDevice
        return input to output
    }

    private fun describeAudioDevices(sipCore: Core): String =
        sipCore.extendedAudioDevices.joinToString { "${it.deviceName}:${it.type}:${it.capabilities}" }

    companion object {
        private const val TAG = "AimCall-Audio"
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
