package com.aimcall.sip

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Environment
import android.util.Log
import org.linphone.core.Account
import org.linphone.core.AudioDevice
import org.linphone.core.Core
import org.linphone.core.CoreListenerStub
import org.linphone.core.Call
import org.linphone.core.Factory
import org.linphone.core.RegistrationState
import org.linphone.core.TransportType
import androidx.core.telecom.CallEndpointCompat
import java.io.File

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
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val factory = Factory.instance()
    private var core: Core? = null
    private var account: Account? = null
    private var activeCall: Call? = null
    private var registeredDomain: String? = null
    private var recordingFile: File? = null
    private var recordingActive = false
    @Volatile private var requestedTelecomEndpointType: Int? = null
    @Volatile private var requestedTelecomAudioRoute: Int? = null

    private val listener = object : CoreListenerStub() {
        override fun onAudioDevicesListUpdated(core: Core) {
            Log.i(
                TAG,
                "Linphone devices updated: ${describeAudioDevices(core)}; " +
                    "defaultInput=${core.defaultInputAudioDevice?.deviceName}; " +
                    "defaultOutput=${core.defaultOutputAudioDevice?.deviceName}"
            )
            val call = activeCall ?: core.currentCall
            requestedTelecomEndpointType?.let { applyTelecomOutputRoute(core, call, it) }
            requestedTelecomAudioRoute?.let { applyTelecomAudioRoute(core, call, it) }
        }

        override fun onAudioDeviceChanged(core: Core, audioDevice: AudioDevice) {
            Log.i(
                TAG,
                "Linphone active device=${audioDevice.deviceName}; type=${audioDevice.type}; " +
                    "input=${core.inputAudioDevice?.deviceName}; output=${core.outputAudioDevice?.deviceName}; " +
                    "androidRoute={${describeAndroidAudioRouting()}}"
            )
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
                // Telecom may select its communication route after SIP media starts.
                // Re-bind the live call to Linphone's current default input device.
                val input = core.defaultInputAudioDevice
                if (input != null) {
                    core.setDefaultInputAudioDevice(input)
                    call.setInputAudioDevice(input)
                }
                core.setMicEnabled(true)
                call.setMicrophoneMuted(false)
                requestedTelecomEndpointType?.let { applyTelecomOutputRoute(core, call, it) }
                requestedTelecomAudioRoute?.let { applyTelecomAudioRoute(core, call, it) }
                logCaptureDiagnostics(core, call, "StreamsRunning")
            }
            if (state == Call.State.End || state == Call.State.Released || state == Call.State.Error) {
                if (recordingActive) runCatching { call.stopRecording() }
                recordingActive = false
                activeCall = null
            } else {
                activeCall = call
            }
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
            // Android Telecom owns the physical communication route for both the
            // Core-Telecom and legacy ConnectionService call paths. Linphone's
            // Android AudioManager routing must therefore stay disabled; otherwise
            // its sound card can independently force speaker/Bluetooth routing and
            // race Telecom's selected endpoint. We still mirror Telecom's confirmed
            // endpoint into the active Linphone Call/Core AudioDevice selection.
            sipCore.config.setBool("sound", "android_disable_audio_route_changes", true)
            Log.i(
                TAG,
                "Liblinphone AudioManager route changes disabled for Telecom ownership: " +
                    sipCore.config.getBool("sound", "android_disable_audio_route_changes", false)
            )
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

        // Configure the Linphone media session before creating its audio stream.
        // Core-Telecom still owns the physical endpoint request; this configures
        // Linphone's VoIP audio session so its stream participates in call routing.
        runCatching { sipCore.configureAudioSession() }
            .onFailure { Log.e(TAG, "Could not configure Linphone audio session before outgoing call", it) }
        Log.i(
            TAG,
            "Outgoing audio session prepared: telecomManaged=${telecomManagedAudio}; " +
                "audioMode=${audioManager.mode}; stream=STREAM_VOICE_CALL expected by Core-Telecom"
        )
        sipCore.setMicEnabled(true)
        val callParams = sipCore.createCallParams(null)
            ?: error("Could not create call audio parameters")
        callParams.setAudioEnabled(true)
        callParams.setMicEnabled(true)
        recordingFile = createRecordingFile()
        callParams.setRecordFile(recordingFile?.absolutePath)
        // Setting an output file does not start recording. Recording remains opt-in.
        // Bind the capture endpoint into call creation, not only after media starts.
        sipCore.defaultInputAudioDevice?.let(callParams::setInputAudioDevice)
        val call = sipCore.inviteAddressWithParams(address, callParams)
            ?: error("Could not start the call")
        sipCore.defaultInputAudioDevice?.let(call::setInputAudioDevice)
        call.setMicrophoneMuted(false)
        activeCall = call
    }

    fun answerCall(telecomManagedAudio: Boolean = false) {
        val sipCore = core ?: error("Connect the SIP account first")
        val call = activeCall ?: sipCore.currentCall ?: error("No incoming call")
        // Prepare the Linphone VoIP audio session before accepting media.
        // Telecom remains responsible for choosing the physical audio endpoint.
        runCatching { sipCore.configureAudioSession() }
            .onFailure { Log.e(TAG, "Could not configure Linphone audio session before answering", it) }
        Log.i(
            TAG,
            "Answer audio session prepared: telecomManaged=${telecomManagedAudio}; " +
                "audioMode=${audioManager.mode}; stream=STREAM_VOICE_CALL expected by Core-Telecom"
        )
        sipCore.setMicEnabled(true)
        sipCore.defaultInputAudioDevice?.let(call::setInputAudioDevice)
        val callParams = sipCore.createCallParams(call) ?: error("Could not prepare incoming call parameters")
        callParams.setAudioEnabled(true)
        callParams.setMicEnabled(true)
        recordingFile = createRecordingFile()
        callParams.setRecordFile(recordingFile?.absolutePath)
        check(call.acceptWithParams(callParams) == 0) { "Could not answer the call" }
        call.setMicrophoneMuted(false)
    }

    fun declineOrHangUp() {
        val call = activeCall ?: core?.currentCall ?: return
        call.terminate()
    }

    private fun createRecordingFile(): File {
        val musicDirectory = appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(appContext.filesDir, "Music")
        val directory = File(musicDirectory, "AimCall")
        check(directory.exists() || directory.mkdirs()) { "Could not create the call-recording folder" }
        return File(directory, "AimCall_${System.currentTimeMillis()}.wav")
    }

    fun startRecording(): String {
        val sipCore = core ?: error("SIP engine is not ready")
        val call = activeCall ?: sipCore.currentCall ?: error("No active call")
        check(call.state == Call.State.StreamsRunning) { "Connect the call before starting a recording" }
        check(!recordingActive) { "Call recording is already active" }
        val output = recordingFile ?: createRecordingFile().also { recordingFile = it }
        call.startRecording()
        recordingActive = true
        Log.i(TAG, "Call recording started: " + output.name)
        return output.absolutePath
    }

    fun stopRecording(): String? {
        val call = activeCall ?: core?.currentCall
        if (!recordingActive) return recordingFile?.absolutePath
        runCatching { call?.stopRecording() }
            .onFailure { Log.e(TAG, "Could not stop call recording cleanly", it) }
        recordingActive = false
        val path = recordingFile?.absolutePath
        Log.i(TAG, "Call recording stopped: " + recordingFile?.name)
        return path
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
        val call = activeCall ?: sipCore.currentCall
        // Keep both the Core capture gate and the active Call mute state in sync.
        sipCore.setMicEnabled(!muted)
        call?.setMicrophoneMuted(muted)
        Log.i(TAG, "Local mute changed: muted=${muted}; coreMic=${sipCore.isMicEnabled()}; callMuted=${call?.getMicrophoneMuted()}")
    }

    fun setSpeakerEnabled(enabled: Boolean) {
        val sipCore = core ?: error("Connect the SIP account first")
        val call = activeCall ?: sipCore.currentCall ?: error("No active call")
        check(call.state == Call.State.StreamsRunning || call.state == Call.State.Paused) {
            "Speaker is available during a connected call"
        }
        val outputTypes = if (enabled) {
            listOf(AudioDevice.Type.Speaker)
        } else {
            // On Android a connected 3.5 mm headset replaces the earpiece route.
            // Prefer its playback device instead of explicitly selecting Earpiece.
            listOf(AudioDevice.Type.Headset, AudioDevice.Type.Headphones, AudioDevice.Type.Earpiece)
        }
        val output = outputTypes.firstNotNullOfOrNull { type ->
            sipCore.extendedAudioDevices.firstOrNull {
                it.type == type && it.hasCapability(AudioDevice.Capabilities.CapabilityPlay)
            }
        } ?: error(if (enabled) "Speaker output is not available" else "Wired headset or earpiece output is not available")
        // Apply to the current call and Core so the selected route remains consistent.
        call.setOutputAudioDevice(output)
        sipCore.setOutputAudioDevice(output)
        Log.i(TAG, "Speaker route changed: enabled=${enabled}; output=${output.deviceName}; type=${output.type}")
    }

    fun setCallHeld(held: Boolean) {
        val sipCore = core ?: error("Connect the SIP account first")
        val call = activeCall ?: sipCore.currentCall ?: error("No active call")
        check(call.state == Call.State.StreamsRunning || call.state == Call.State.Paused) {
            "Hold is available during a connected call"
        }
        val result = if (held) call.pause() else call.resume()
        check(result == 0) { if (held) "Could not put the call on hold" else "Could not resume the call" }
    }

    /**
     * Mirrors Android Telecom's managed-call mute state into the active
     * Liblinphone media session without changing AudioManager routing.
     */
    fun syncTelecomAudioState(muted: Boolean) {
        val sipCore = core ?: return
        if (!sipCore.inCall()) return
        val call = activeCall ?: sipCore.currentCall
        sipCore.setMicEnabled(!muted)
        if (!muted && call != null) {
            // Telecom's audio-state callback may arrive after StreamsRunning.
            sipCore.defaultInputAudioDevice?.let(call::setInputAudioDevice)
        }
        call?.setMicrophoneMuted(muted)
        Log.i(
            TAG,
            "Telecom audio state: muted=$muted; coreMic=${sipCore.isMicEnabled()}; " +
                "callMuted=${call?.getMicrophoneMuted()}; input=${call?.inputAudioDevice?.deviceName}; " +
                "defaultInput=${sipCore.defaultInputAudioDevice?.deviceName}"
        )
    }

    /**
     * Android's legacy Telecom ConnectionService reports the selected route as
     * CallAudioState bit flags. Previously this method only logged the route,
     * leaving Linphone's media engine on its own (often speaker) output.
     */
    fun syncTelecomAudioRoute(route: Int) {
        requestedTelecomEndpointType = null
        requestedTelecomAudioRoute = route
        Log.i(TAG, "Legacy Telecom route received: route=$route; androidRoute={${describeAndroidAudioRouting()}}")
        val sipCore = core ?: return
        applyTelecomAudioRoute(sipCore, activeCall ?: sipCore.currentCall, route)
    }

    /** Apply the current Core-Telecom endpoint to Linphone's live media devices. */
    fun syncTelecomAudioEndpoint(endpointType: Int) {
        requestedTelecomAudioRoute = null
        requestedTelecomEndpointType = endpointType
        Log.i(TAG, "Core-Telecom endpoint received: type=$endpointType; androidRoute={${describeAndroidAudioRouting()}}")
        val sipCore = core ?: return
        applyTelecomOutputRoute(sipCore, activeCall ?: sipCore.currentCall, endpointType)
    }

    private fun applyTelecomAudioRoute(sipCore: Core, call: Call?, route: Int) {
        when (route) {
            1 -> applyLinphoneAudioRoute(
                sipCore, call, "Telecom EARPIECE",
                listOf(AudioDevice.Type.Earpiece),
                listOf(AudioDevice.Type.Microphone)
            )
            2 -> applyLinphoneAudioRoute(
                sipCore, call, "Telecom BLUETOOTH",
                listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.HearingAid, AudioDevice.Type.BluetoothA2DP),
                listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.HearingAid, AudioDevice.Type.Microphone)
            )
            4 -> applyLinphoneAudioRoute(
                sipCore, call, "Telecom WIRED_HEADSET",
                listOf(AudioDevice.Type.Headset, AudioDevice.Type.Headphones),
                listOf(AudioDevice.Type.Headset, AudioDevice.Type.Microphone)
            )
            8 -> applyLinphoneAudioRoute(
                sipCore, call, "Telecom SPEAKER",
                listOf(AudioDevice.Type.Speaker),
                listOf(AudioDevice.Type.Microphone)
            )
            else -> Log.w(TAG, "Unsupported Telecom audio route=$route; devices=${describeAudioDevices(sipCore)}")
        }
    }

    private fun applyTelecomOutputRoute(sipCore: Core, call: Call?, endpointType: Int) {
        val outputTypes = when (endpointType) {
            CallEndpointCompat.TYPE_EARPIECE -> listOf(AudioDevice.Type.Earpiece)
            CallEndpointCompat.TYPE_SPEAKER -> listOf(AudioDevice.Type.Speaker)
            CallEndpointCompat.TYPE_BLUETOOTH -> listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.HearingAid, AudioDevice.Type.BluetoothA2DP)
            CallEndpointCompat.TYPE_WIRED_HEADSET -> listOf(AudioDevice.Type.Headset, AudioDevice.Type.Headphones)
            CallEndpointCompat.TYPE_STREAMING -> listOf(AudioDevice.Type.Hdmi, AudioDevice.Type.AuxLine, AudioDevice.Type.GenericUsb)
            else -> emptyList()
        }
        val inputTypes = when (endpointType) {
            CallEndpointCompat.TYPE_BLUETOOTH -> listOf(AudioDevice.Type.Bluetooth, AudioDevice.Type.HearingAid, AudioDevice.Type.Microphone)
            CallEndpointCompat.TYPE_WIRED_HEADSET -> listOf(AudioDevice.Type.Headset, AudioDevice.Type.Microphone)
            else -> listOf(AudioDevice.Type.Microphone)
        }
        applyLinphoneAudioRoute(sipCore, call, "Core-Telecom endpoint=$endpointType", outputTypes, inputTypes)
    }

    /**
     * Linphone owns the SIP media streams while Android Telecom owns endpoint
     * arbitration. Mirror Telecom's confirmed endpoint into the active Linphone
     * Call as well as the Core. Select a matching record-capable input too, so a
     * wired/Bluetooth headset uses its microphone rather than the phone mic.
     */
    private fun applyLinphoneAudioRoute(
        sipCore: Core,
        call: Call?,
        source: String,
        outputTypes: List<AudioDevice.Type>,
        inputTypes: List<AudioDevice.Type>
    ) {
        if (call == null || (call.state != Call.State.StreamsRunning && call.state != Call.State.Paused)) {
            Log.i(TAG, "Audio route queued: source=$source; callState=${call?.state}")
            return
        }
        val devices = sipCore.extendedAudioDevices
        val output = devices.firstOrNull { device ->
            device.type in outputTypes && device.hasCapability(AudioDevice.Capabilities.CapabilityPlay)
        }
        if (output == null) {
            Log.w(TAG, "No Linphone playback device for $source; wanted=$outputTypes; available=${describeAudioDevices(sipCore)}")
            return
        }
        val input = devices.firstOrNull { device ->
            device.type in inputTypes && device.hasCapability(AudioDevice.Capabilities.CapabilityRecord)
        } ?: sipCore.defaultInputAudioDevice

        runCatching {
            // setOutputAudioDevice changes an already-running call; defaultOutput
            // alone only affects calls created later.
            sipCore.setOutputAudioDevice(output)
            call.setOutputAudioDevice(output)
            sipCore.setDefaultOutputAudioDevice(output)
            if (input != null) {
                call.setInputAudioDevice(input)
                sipCore.setDefaultInputAudioDevice(input)
            }
            Log.i(
                TAG,
                "Applied $source: output=${output.deviceName}/${output.type}; " +
                    "input=${input?.deviceName}/${input?.type}; " +
                    "actualCallOutput=${call.outputAudioDevice?.deviceName}; " +
                    "actualCallInput=${call.inputAudioDevice?.deviceName}; " +
                    "androidRoute={${describeAndroidAudioRouting()}}"
            )
        }.onFailure { Log.e(TAG, "Could not apply $source; available=${describeAudioDevices(sipCore)}", it) }
    }

    /**
     * Capture-path diagnostics for one-way audio on Telecom-managed SIP calls.
     * This observes Android's active AudioRecord configuration without changing
     * Telecom routing, audio mode, microphone mute, or input source.
     */
    private fun logCaptureDiagnostics(sipCore: Core, call: Call, reason: String) {
        val configs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { audioManager.activeRecordingConfigurations }.getOrNull()
        } else null
        val active = configs?.joinToString(separator = " || ") { config ->
            "source=${config.clientAudioSource},session=${config.clientAudioSessionId}," +
                "silenced=${config.isClientSilenced},device=${config.audioDevice?.productName}"
        } ?: "unavailable"
        Log.i(
            TAG,
            "CAPTURE_DIAG reason=$reason; sdk=${Build.VERSION.SDK_INT}; " +
                "audioMode=${audioManager.mode}; systemMicMuted=${audioManager.isMicrophoneMute}; " +
                "coreMic=${sipCore.isMicEnabled()}; callMuted=${call.getMicrophoneMuted()}; " +
                "callInput=${call.inputAudioDevice?.deviceName}; " +
                "defaultInput=${sipCore.defaultInputAudioDevice?.deviceName}; " +
                "devices=${describeAudioDevices(sipCore)}; activeRecordings=[$active]"
        )
    }

    private fun describeAndroidAudioRouting(): String {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString {
                "${it.productName}:type=${it.type}:id=${it.id}"
            }
        }.getOrDefault("unavailable")
        val communication = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val active = audioManager.communicationDevice
                val available = audioManager.availableCommunicationDevices.joinToString {
                    "${it.productName}:type=${it.type}:id=${it.id}"
                }
                "active=${active?.productName}/type=${active?.type}/id=${active?.id}; available=[$available]"
            }.getOrDefault("communicationDevices=unavailable")
        } else {
            "communicationDeviceApi=unsupported"
        }
        return "mode=${audioManager.mode}; outputs=[$outputs]; $communication"
    }

    private fun describeAudioDevices(sipCore: Core): String =
        sipCore.extendedAudioDevices.joinToString {
            "${it.deviceName}:${it.type}:${it.capabilities}"
        }

    companion object {
        private const val TAG = "AimCall-Audio"
    }

    fun unregister() {
        val oldCore = core ?: return
        try {
            if (recordingActive) runCatching { (activeCall ?: oldCore.currentCall)?.stopRecording() }
            recordingActive = false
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
