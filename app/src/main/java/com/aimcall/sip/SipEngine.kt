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
import org.linphone.core.MediaEncryption
import org.linphone.core.TransportType
import java.io.File

/**
 * Owns one Liblinphone Core instance and a single SIP account.
 * Credentials are supplied at runtime and are never written to source control.
 */
class SipEngine(
    context: Context,
    private val onRegistrationChanged: (RegistrationState, String) -> Unit,
    private val onCallChanged: (Call?, Call.State?, String) -> Unit,
    private val onSpeakerStateChanged: (Boolean) -> Unit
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
    private var srtpEnabled = false

    private val listener = object : CoreListenerStub() {
        override fun onAudioDevicesListUpdated(core: Core) {
            Log.i(
                TAG,
                "Linphone devices updated: ${describeAudioDevices(core)}; " +
                    "defaultInput=${core.defaultInputAudioDevice?.deviceName}; " +
                    "defaultOutput=${core.defaultOutputAudioDevice?.deviceName}"
            )
            val call = activeCall ?: core.currentCall
            if (call != null) autoSelectConnectedAudioDevice(core, call)
            notifySpeakerState(core)
        }

        override fun onAudioDeviceChanged(core: Core, audioDevice: AudioDevice) {
            Log.i(
                TAG,
                "Linphone active device=${audioDevice.deviceName}; type=${audioDevice.type}; " +
                    "input=${core.inputAudioDevice?.deviceName}; output=${core.outputAudioDevice?.deviceName}; " +
                    "androidRoute={${describeAndroidAudioRouting()}}"
            )
            notifySpeakerState(core)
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
            if (state == Call.State.IncomingReceived) {
                val policies = appContext.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE)
                val dnd = policies.getBoolean("dnd", false)
                val blocked = policies.getStringSet("blocked_numbers", emptySet()).orEmpty()
                val remote = runCatching { call.remoteAddress?.username.orEmpty().filter(Char::isDigit) }.getOrDefault("")
                val blockedMatch = blocked.any { saved -> saved.filter(Char::isDigit).takeLast(10) == remote.takeLast(10) && remote.isNotBlank() }
                if (dnd || blockedMatch) {
                    Log.i(TAG, "Rejecting incoming call by local policy: dnd=$dnd blocked=$blockedMatch")
                    call.terminate()
                }
            }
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
                autoSelectConnectedAudioDevice(core, call)
                notifySpeakerState(core)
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

    fun register(username: String, password: String, domain: String, port: Int = 5060, tlsEnabled: Boolean = false, srtpEnabled: Boolean = false, stunEnabled: Boolean = false, iceEnabled: Boolean = false, stunServer: String = "") {
        require(username.isNotBlank()) { "SIP username is required" }
        require(password.isNotBlank()) { "SIP password is required" }
        require(domain.isNotBlank()) { "SIP server is required" }
        require(port in 1..65535) { "Invalid SIP port" }

        unregister()
        registeredDomain = domain
        this.srtpEnabled = srtpEnabled
        val sipCore = factory.createCore(null, null, appContext)
        core = sipCore
        val customRing = appContext.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getString("ringtone_path", "").orEmpty()
        if (customRing.isNotBlank() && File(customRing).isFile) {
            runCatching { sipCore.setRing(customRing) }
                .onFailure { Log.w(TAG, "Could not apply custom WAV ringtone", it) }
        }
        sipCore.addListener(listener)
        try {
            // Linphone is the sole audio-device routing owner. Telecom coordinates
            // call lifecycle and activation only; it does not request endpoints.
            sipCore.config.setBool("sound", "android_disable_audio_route_changes", false)
            Log.i(
                TAG,
                "Liblinphone Android audio-device routing enabled: " +
                    !sipCore.config.getBool("sound", "android_disable_audio_route_changes", true)
            )
            check(sipCore.start() == 0) { "Liblinphone Core failed to start" }

        val identity = factory.createAddress("sip:$username@$domain")
            ?: error("Could not create SIP identity")
        val transport = if (tlsEnabled) TransportType.Tls else TransportType.Udp
        val transportName = if (tlsEnabled) "tls" else "udp"
        val server = factory.createAddress("sip:$domain:$port;transport=$transportName")
            ?: error("Could not create SIP server address")

        val params = sipCore.createAccountParams()
        check(params.setIdentityAddress(identity) == 0) { "Invalid SIP identity" }
        check(params.setServerAddress(server) == 0) { "Invalid SIP server address" }
        params.setTransport(transport)
        // Verify TLS certificates and hostnames; never silently accept invalid certificates.
        if (tlsEnabled) {
            sipCore.verifyServerCertificates(true)
            sipCore.verifyServerCn(true)
        }
        // SRTP is opt-in and must also be supported by the SIP provider.
        sipCore.setMediaEncryption(if (srtpEnabled) MediaEncryption.SRTP else MediaEncryption.None)
        sipCore.setMediaEncryptionMandatory(srtpEnabled)
        // Voice quality defaults: enable software echo cancellation and adaptive jitter compensation.
        sipCore.setEchoCancellationEnabled(true)
        sipCore.setAudioAdaptiveJittcompEnabled(true)
        // Prefer Opus, then G.722 when present. Keep all other codecs enabled as fallbacks.
        val audioPayloads = sipCore.audioPayloadTypes
        val preferred = audioPayloads.filter {
            (it.mimeType.equals("opus", true) && it.clockRate == 48000) ||
                (it.mimeType.equals("G722", true) && it.clockRate == 8000)
        }.sortedBy { if (it.mimeType.equals("opus", true)) 0 else 1 }
        val preferredSet = preferred.toSet()
        val orderedPayloads = preferred + audioPayloads.filter { it !in preferredSet }
        sipCore.setAudioPayloadTypes(orderedPayloads.toTypedArray())
        Log.i(TAG, "Audio codec preference: " + orderedPayloads.filter { it.enabled() }.joinToString { "${it.mimeType}/${it.clockRate}" })
        val natPolicy = sipCore.createNatPolicy()
        natPolicy.setStunServer(stunServer.trim().ifBlank { null })
        natPolicy.setStunEnabled(stunEnabled && stunServer.isNotBlank())
        natPolicy.setIceEnabled(iceEnabled)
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

    /**
     * Notify Linphone when Android changes the default network. Keep the Core and
     * active Call alive so Linphone can recover SIP/RTP transport on network handover.
     * This method deliberately does not touch physical audio routing.
     */
    fun setCustomRingtone(path: String?) {
        val sipCore = core ?: return
        runCatching { sipCore.setRing(path?.takeIf { it.isNotBlank() }) }
            .onFailure { Log.w(TAG, "Could not update custom ringtone", it) }
    }

    fun setNetworkReachable(reachable: Boolean) {
        val sipCore = core ?: return
        runCatching {
            sipCore.setNetworkReachable(reachable)
            Log.i(TAG, "Network reachability updated: reachable=$reachable, inCall=${sipCore.inCall()}")
        }.onFailure { Log.w(TAG, "Could not update Linphone network reachability", it) }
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
        callParams.setMediaEncryption(if (srtpEnabled) MediaEncryption.SRTP else MediaEncryption.None)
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
        callParams.setMediaEncryption(if (srtpEnabled) MediaEncryption.SRTP else MediaEncryption.None)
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
        val output = if (enabled) {
            findOutputDevice(sipCore, listOf(AudioDevice.Type.Speaker))
        } else {
            findOutputDevice(
                sipCore,
                listOf(
                    AudioDevice.Type.Bluetooth,
                    AudioDevice.Type.HearingAid,
                    AudioDevice.Type.BluetoothA2DP,
                    AudioDevice.Type.Headset,
                    AudioDevice.Type.Headphones,
                    AudioDevice.Type.Earpiece
                )
            )
        } ?: error(if (enabled) "Speaker output is not available" else "No non-speaker output device is available")
        applyOutputDevice(sipCore, call, output, "user speaker request")
    }

    fun isSpeakerEnabled(): Boolean {
        val sipCore = core ?: return false
        val call = activeCall ?: sipCore.currentCall
        val output = call?.outputAudioDevice ?: sipCore.outputAudioDevice ?: sipCore.defaultOutputAudioDevice
        return output?.type == AudioDevice.Type.Speaker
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

    private fun findOutputDevice(core: Core, preferredTypes: List<AudioDevice.Type>): AudioDevice? {
        val devices = core.extendedAudioDevices
        return preferredTypes.firstNotNullOfOrNull { type ->
            devices.firstOrNull { device ->
                device.type == type && device.hasCapability(AudioDevice.Capabilities.CapabilityPlay)
            }
        }
    }

    private fun applyOutputDevice(core: Core, call: Call, output: AudioDevice, reason: String) {
        runCatching {
            call.setOutputAudioDevice(output)
            core.setOutputAudioDevice(output)
            core.setDefaultOutputAudioDevice(output)
            val actual = call.outputAudioDevice ?: core.outputAudioDevice ?: core.defaultOutputAudioDevice
            check(actual?.type == output.type) {
                "Linphone did not confirm output device ${output.deviceName}; actual=${actual?.deviceName}"
            }
            onSpeakerStateChanged(actual?.type == AudioDevice.Type.Speaker)
            Log.i(
                TAG,
                "Linphone output confirmed: reason=$reason; requested=${output.deviceName}/${output.type}; " +
                    "actual=${actual?.deviceName}/${actual?.type}; androidRoute={${describeAndroidAudioRouting()}}"
            )
        }.onFailure {
            Log.e(TAG, "Linphone output route failed: reason=$reason; requested=${output.deviceName}", it)
            throw IllegalStateException(it.message ?: "Could not change audio output", it)
        }
    }

    /** Automatically prefer Bluetooth or wired playback when connected. */
    private fun autoSelectConnectedAudioDevice(core: Core, call: Call) {
        if (call.state != Call.State.StreamsRunning && call.state != Call.State.Paused) return
        val current = call.outputAudioDevice ?: core.outputAudioDevice ?: core.defaultOutputAudioDevice
        val external = findOutputDevice(
            core,
            listOf(
                AudioDevice.Type.Bluetooth,
                AudioDevice.Type.HearingAid,
                AudioDevice.Type.BluetoothA2DP,
                AudioDevice.Type.Headset,
                AudioDevice.Type.Headphones
            )
        )
        val target = when {
            external != null -> external
            current?.type?.let { type ->
                type in listOf(
                    AudioDevice.Type.Bluetooth,
                    AudioDevice.Type.HearingAid,
                    AudioDevice.Type.BluetoothA2DP,
                    AudioDevice.Type.Headset,
                    AudioDevice.Type.Headphones
                )
            } == true -> findOutputDevice(core, listOf(AudioDevice.Type.Earpiece, AudioDevice.Type.Speaker))
            else -> null
        } ?: return
        if (current?.deviceName != target.deviceName || current?.type != target.type) {
            applyOutputDevice(core, call, target, "automatic headset connection change")
        }
    }

    private fun notifySpeakerState(core: Core) {
        val call = activeCall ?: core.currentCall
        val output = call?.outputAudioDevice ?: core.outputAudioDevice ?: core.defaultOutputAudioDevice
        onSpeakerStateChanged(output?.type == AudioDevice.Type.Speaker)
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
