package com.example.audio.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.example.audio.core.AudioTelemetry
import com.example.audio.core.DspMath
import com.example.audio.core.LockFreeCommandQueue
import com.example.audio.core.LockFreeCommandQueue.Op
import com.example.audio.core.StereoFloatRingBuffer
import com.example.audio.sf2.Sf2BankManager
import com.example.audio.sf2.Sf2Preset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Low-Latency Native Kotlin Float32 Audio Engine built on AudioTrack (PERFORMANCE_MODE_LOW_LATENCY).
 * Runs a zero-allocation, lock-free DSP loop pinned to THREAD_PRIORITY_URGENT_AUDIO.
 */
class AuraAudioEngine(context: Context) {

    val commandQueue = LockFreeCommandQueue(1024)
    val recordRingBuffer = StereoFloatRingBuffer(131072)
    val sf2BankManager = Sf2BankManager(maxBudgetBytes = 64L * 1024L * 1024L)
    val wavetableBank = WavetableBank()

    private val voicePool = VoicePool(maxVoices = 24, wavetableBank = wavetableBank)
    private val drumBrain = DrumAndBrainEngine()
    private val params = EngineParamsState()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val nativeSampleRate: Int
    val nativeBufferFrames: Int
    private val fxRack: FxRackDsp

    private var audioTrack: AudioTrack? = null
    private var renderThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val appPaused = AtomicBoolean(false)
    private val wakeSignal = Object()

    @Volatile
    var latencyProfile: LatencyProfile = LatencyProfile.ULTRA_LOW
        private set

    @Volatile
    var keepAudioHot: Boolean = true
        private set

    @Volatile
    private var syncCompMs: Float = 0f

    @Volatile
    private var activeTrackBufferFrames: Int = 256

    @Volatile
    private var isPcm16Fallback: Boolean = false

    @Volatile
    private var outputRouteLabel: String = "سماعة الجهاز"

    @Volatile
    private var isBluetoothOutput: Boolean = false

    @Volatile
    private var sf2Presets: List<Sf2Preset> = sf2BankManager.getAllPresets()

    @Volatile
    private var sf2IndexA: Int = 0

    @Volatile
    private var sf2IndexB: Int = -1

    @Volatile
    private var midiDeviceName: String? = null

    @Volatile
    private var isRecordingFlag: Boolean = false

    @Volatile
    private var recordingSecondsValue: Float = 0f

    private val _telemetry = MutableStateFlow(AudioTelemetry())
    val telemetry: StateFlow<AudioTelemetry> = _telemetry.asStateFlow()

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshOutputRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshOutputRoute()
        }
    }

    // Param ordinals for lock-free parameter routing
    object ParamId {
        const val MPE_WAVEFORM = 0
        const val MPE_MOD_RATIO = 1
        const val MPE_MOD_INDEX = 2
        const val MPE_CUTOFF = 3
        const val MPE_RESONANCE = 4
        const val MPE_ATTACK = 5
        const val MPE_RELEASE = 6
        const val MPE_LEVEL = 7
        const val SF2_CUTOFF = 8
        const val SF2_RESONANCE = 9
        const val SF2_ATK_SCALE = 10
        const val SF2_REL_SCALE = 11
        const val SF2_LEVEL = 12
        const val SF2_LAYER_ON = 13
        const val SF2_LAYER_MIX = 14
        const val AURA_RATIO = 15
        const val AURA_INDEX = 16
        const val AURA_LEVEL = 17
        const val FM6_INDEX = 18
        const val FM6_LEVEL = 19
        const val DRONE_CUTOFF = 20
        const val DRONE_RES = 21
        const val DRONE_DETUNE = 22
        const val DRONE_LEVEL = 23
        const val AMBIENT_SPACE = 24
        const val AMBIENT_LEVEL = 25
        const val WT_POSITION = 26
        const val WT_ATTACK = 27
        const val WT_RELEASE = 28
        const val WT_LEVEL = 29
        const val DRUM_BPM = 30
        const val DRUM_KIT = 31
        const val DRUM_STEPS = 32
        const val DRUM_LEVEL = 33
        const val DUB_EVOLVE = 34
        const val DUB_FREEZE = 35
        const val SYNC_COMP_MS = 36
        const val LATENCY_PROFILE = 37
        const val KEEP_AUDIO_HOT = 38
        const val MOD7_RATIO = 39
        const val MOD7_INDEX = 40
        const val MOD7_FEEDBACK = 41
        const val MOD7_SHAPE = 42
        const val AL1_CUTOFF = 43
        const val AL1_RES = 44
        const val AL1_DRIFT = 45
        const val AL1_SUB = 46
        const val STR1_DAMPING = 47
        const val STR1_PICK = 48
        const val STR1_BODY = 49
        const val CX3_SUB16 = 50
        const val CX3_FUND8 = 51
        const val CX3_HARM = 52
        const val CX3_ROTARY = 53
        const val CX3_DRIVE = 54
        const val EP1_TINE = 55
        const val EP1_BARK = 56
        const val EP1_NOISE = 57
        const val EP1_TREM = 58
        const val COMBI_LAYER_ENGINE = 59
        const val COMBI_LAYER_MIX = 60
    }

    object FxParamId {
        const val GATE_ON = 0
        const val GATE_THRESH = 1
        const val COMP_ON = 2
        const val COMP_THRESH = 3
        const val COMP_RATIO = 4
        const val TAPE_ON = 5
        const val TAPE_DIV = 6
        const val TAPE_FB = 7
        const val TAPE_TONE = 8
        const val TAPE_WOW = 9
        const val TAPE_FLUTTER = 10
        const val TAPE_MIX = 11
        const val REVERB_ON = 12
        const val REVERB_MIX = 13
        const val REVERB_DAMP = 14
        const val CHORUS_ON = 15
        const val CHORUS_MIX = 16
        const val CHORUS_RATE = 17
        const val DRIVE_ON = 18
        const val DRIVE_AMOUNT = 19
        const val CRUSH_ON = 20
        const val CRUSH_AMOUNT = 21
    }

    init {
        val srProp = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        val bufProp = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
        nativeSampleRate = (srProp ?: 48000).coerceIn(44100, 96000)
        nativeBufferFrames = (bufProp ?: 192).coerceIn(64, 512)
        activeTrackBufferFrames = nativeBufferFrames
        fxRack = FxRackDsp(nativeSampleRate)
        refreshOutputRoute()
        _telemetry.value = AudioTelemetry(
            sampleRate = nativeSampleRate,
            bufferFrames = min(nativeBufferFrames, latencyProfile.maxSliceFrames),
            trackBufferFrames = activeTrackBufferFrames,
            estimatedLatencyMs = (activeTrackBufferFrames.toFloat() / nativeSampleRate.toFloat()) * 1000f,
            isLowLatencyMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            keepAudioHot = keepAudioHot,
            outputRouteLabel = outputRouteLabel,
            isBluetoothOutput = isBluetoothOutput
        )
    }

    fun start() {
        if (running.compareAndSet(false, true)) {
            appPaused.set(false)
            try {
                audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
            } catch (_: Throwable) {
            }
            refreshOutputRoute()
            renderThread = Thread({ runAudioLoop() }, "AuraAudioThread").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
        }
    }

    fun onAppBackground() {
        appPaused.set(true)
        commandQueue.push(Op.PANIC, -1)
    }

    fun onAppForeground() {
        appPaused.set(false)
        refreshOutputRoute()
        wakeAudioThread()
    }

    fun stop() {
        if (running.compareAndSet(true, false)) {
            try {
                audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
            } catch (_: Throwable) {
            }
            wakeAudioThread()
            try {
                renderThread?.join(500)
            } catch (_: InterruptedException) {
            }
            renderThread = null
            releaseAudioTrack()
        }
    }

    private fun refreshOutputRoute() {
        try {
            val outs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            var route = "سماعة الجهاز"
            var bt = false
            for (d in outs) {
                when (d.type) {
                    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> {
                        route = "USB Audio"
                        bt = false
                        break
                    }
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                        route = "سماعة سلكية"
                        bt = false
                        break
                    }
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                        route = "بلوتوث"
                        bt = true
                    }
                    else -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                        ) {
                            route = "بلوتوث LE"
                            bt = true
                        }
                    }
                }
            }
            outputRouteLabel = route
            isBluetoothOutput = bt
        } catch (_: Throwable) {
        }
    }

    fun refreshSf2Presets(): List<Sf2Preset> {
        val list = sf2BankManager.getAllPresets()
        sf2Presets = list
        return list
    }

    fun setMidiDeviceName(name: String?) {
        midiDeviceName = name
    }

    fun setRecordingTelemetry(recording: Boolean, seconds: Float) {
        isRecordingFlag = recording
        recordingSecondsValue = seconds
    }

    // Convenience UI -> Lock-Free Queue dispatchers
    fun noteOn(engine: EngineId, midi: Float, velocity: Float, channel: Int) {
        wakeAudioThread()
        commandQueue.push(Op.NOTE_ON, engine.ordinal, channel, midi, velocity)
    }

    fun noteOff(engine: EngineId?, midi: Float, channel: Int) {
        commandQueue.push(Op.NOTE_OFF, engine?.ordinal ?: -1, channel, midi)
    }

    fun updateMpe(channel: Int, bendSemis: Float, timbre: Float, pressure: Float) {
        commandQueue.push(Op.MPE_UPDATE, 0, channel, bendSemis, timbre, pressure)
    }

    fun setEngineParam(paramId: Int, value: Float) {
        commandQueue.push(Op.ENGINE_PARAM, 0, paramId, value)
    }

    fun setFxParam(fxParamId: Int, value: Float) {
        commandQueue.push(Op.FX_PARAM, 0, fxParamId, value)
    }

    fun setMasterLevel(level: Float) {
        commandQueue.push(Op.MASTER_LEVEL, 0, 0, level)
    }

    fun triggerDrum(voiceIndex: Int, velocity: Float = 0.95f) {
        wakeAudioThread()
        commandQueue.push(Op.DRUM_HIT, voiceIndex, 0, velocity)
    }

    fun setDrumStep(voiceIndex: Int, step: Int, enabled: Boolean) {
        commandQueue.push(Op.DRUM_STEP, voiceIndex, step, if (enabled) 1f else 0f)
    }

    fun clearDrumPattern() {
        commandQueue.push(Op.DRUM_CLEAR)
    }

    fun generateDrumPattern(style: DrumPatternStyle) {
        wakeAudioThread()
        commandQueue.push(Op.DRUM_GENERATE, style.ordinal)
    }

    fun setDrumPlaying(play: Boolean) {
        wakeAudioThread()
        commandQueue.push(Op.SEQ_TRANSPORT, 0, if (play) 1 else 0)
    }

    fun setBrainPlaying(play: Boolean) {
        wakeAudioThread()
        commandQueue.push(Op.SEQ_TRANSPORT, 1, if (play) 1 else 0)
    }

    fun setDubStep(voiceIndex: Int, step: Int, enabled: Boolean) {
        commandQueue.push(Op.DUB_STEP, voiceIndex, step, if (enabled) 1f else 0f)
    }

    fun mutateDubBrain() {
        wakeAudioThread()
        commandQueue.push(Op.DUB_MUTATE)
    }

    fun clearDubBrain() {
        commandQueue.push(Op.DUB_CLEAR)
    }

    fun setRiddimMode(mode: RiddimMode, enabled: Boolean) {
        wakeAudioThread()
        commandQueue.push(Op.RIDDIM_MODE, mode.ordinal, if (enabled) 1 else 0)
    }

    fun toggleMatrixCell(src: Int, tgt: Int, shapeOrdinal: Int = -1) {
        wakeAudioThread()
        commandQueue.push(Op.MATRIX_TOGGLE, src, tgt, shapeOrdinal.toFloat())
    }

    fun randomizeMatrix() {
        wakeAudioThread()
        commandQueue.push(Op.MATRIX_RANDOM)
    }

    fun clearMatrix() {
        commandQueue.push(Op.MATRIX_CLEAR)
    }

    fun setSf2Preset(slot: Int, index: Int) {
        commandQueue.push(Op.SF2_PRESET, slot, index)
    }

    fun panic(engine: EngineId? = null) {
        commandQueue.push(Op.PANIC, engine?.ordinal ?: -1)
    }

    // Snapshot readers for UI sync (read-only)
    fun getDrumPatternSnapshot(): Array<BooleanArray> =
        Array(DrumAndBrainEngine.NUM_DRUM_VOICES) { v -> drumBrain.drumPattern[v].copyOf() }

    fun getDubPatternSnapshot(): Array<BooleanArray> =
        Array(4) { v -> drumBrain.dubPattern[v].copyOf() }

    fun getMatrixSnapshot(): Array<IntArray> =
        Array(8) { r -> drumBrain.matrixLinks[r].copyOf() }

    private fun wakeAudioThread() {
        synchronized(wakeSignal) {
            wakeSignal.notifyAll()
        }
    }

    private fun createAudioTrack(): AudioTrack {
        val profile = latencyProfile
        val targetFrames = max(128, nativeBufferFrames * profile.burstMultiplier)

        // Tier 1: Float32 + PERFORMANCE_MODE_LOW_LATENCY
        try {
            return buildTrack(AudioFormat.ENCODING_PCM_FLOAT, targetFrames, useLowLatency = true).also {
                isPcm16Fallback = false
            }
        } catch (_: Throwable) {
        }

        // Tier 2: Float32 standard stream
        try {
            return buildTrack(AudioFormat.ENCODING_PCM_FLOAT, targetFrames, useLowLatency = false).also {
                isPcm16Fallback = false
            }
        } catch (_: Throwable) {
        }

        // Tier 3: PCM 16-bit fallback for restricted emulators / legacy HALs
        return buildTrack(AudioFormat.ENCODING_PCM_16BIT, max(256, targetFrames), useLowLatency = false).also {
            isPcm16Fallback = true
        }
    }

    private fun buildTrack(encoding: Int, targetFrames: Int, useLowLatency: Boolean): AudioTrack {
        val bytesPerFrame = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 8 else 4
        val minBytes = AudioTrack.getMinBufferSize(
            nativeSampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            encoding
        )
        val safeMinBytes = if (minBytes > 0) minBytes else targetFrames * bytesPerFrame
        val desiredBytes = max(safeMinBytes, targetFrames * bytesPerFrame)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val fmt = AudioFormat.Builder()
            .setSampleRate(nativeSampleRate)
            .setEncoding(encoding)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()

        val builder = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(desiredBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)

        if (useLowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val track = builder.build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            try {
                track.release()
            } catch (_: Throwable) {
            }
            throw IllegalStateException("AudioTrack failed to initialize (enc=$encoding, lowLat=$useLowLatency)")
        }
        applyTargetTrackBuffer(track, latencyProfile)
        return track
    }

    private fun applyTargetTrackBuffer(track: AudioTrack, profile: LatencyProfile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val cap = track.bufferCapacityInFrames.coerceAtLeast(128)
                val preferred = when (profile) {
                    LatencyProfile.ULTRA_LOW -> max(nativeBufferFrames, 128)
                    LatencyProfile.BALANCED -> max(nativeBufferFrames * 2, 256)
                    LatencyProfile.SAFE -> max(nativeBufferFrames * 4, 512)
                }
                val floor = min(preferred, max(nativeBufferFrames, 128)).coerceAtMost(cap)
                val target = preferred.coerceIn(floor, cap)
                val actual = track.setBufferSizeInFrames(target)
                val current = try { track.bufferSizeInFrames } catch (_: Throwable) { target }
                activeTrackBufferFrames = if (actual > 0) actual else current.coerceAtLeast(floor)
            } catch (_: Throwable) {
                activeTrackBufferFrames = nativeBufferFrames * profile.burstMultiplier
            }
        } else {
            activeTrackBufferFrames = nativeBufferFrames * profile.burstMultiplier
        }
    }

    private fun releaseAudioTrack() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Throwable) {
        }
        audioTrack = null
    }

    private fun runAudioLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (_: Throwable) {
        }
        val maxSlice = 256
        // Pre-allocated render scratch buffers — ZERO allocation inside loop
        val bufL = FloatArray(maxSlice)
        val bufR = FloatArray(maxSlice)
        val interleaved = FloatArray(maxSlice * 2)
        val interleaved16 = ShortArray(maxSlice * 2)
        val timestamp = AudioTimestamp()

        var track = try {
            createAudioTrack()
        } catch (_: Throwable) {
            return
        }
        audioTrack = track
        try {
            track.play()
            applyTargetTrackBuffer(track, latencyProfile)
        } catch (_: Throwable) {
        }

        var appliedProfile = latencyProfile
        var lastUnderrunCheck = readUnderrunCountSafe(track)
        var totalFramesWritten = 0L
        var telemetryCounter = 0
        var lastTelemetryNs = 0L
        var silentBlocks = 0
        var warmupBlocks = (nativeSampleRate / 4) / 128 // 250ms priming grace before underrun widening
        var sleeping = false
        var smoothedCpu = 0f

        while (running.get()) {
            try {
                val hot = keepAudioHot
                if (hot && !appPaused.get() && sleeping) {
                    sleeping = false
                    silentBlocks = 0
                    try { track.play() } catch (_: Throwable) {}
                }

                // Sleep when app is backgrounded and not recording, or after idle timeout (only when Keep Hot is off)
                if ((appPaused.get() && !isRecordingFlag) || (sleeping && !hot)) {
                    if (!sleeping) {
                        sleeping = true
                        try { track.pause() } catch (_: Throwable) {}
                        publishTelemetry(smoothedCpu, 0f, 0f, true, 0f, lastUnderrunCheck)
                    }
                    synchronized(wakeSignal) {
                        try {
                            wakeSignal.wait(250)
                        } catch (_: InterruptedException) {
                        }
                    }
                    drainCommands()
                    if (!appPaused.get() && (keepAudioHot || voicePool.activeCount() > 0 || drumBrain.hasActiveDrumVoices() || isRecordingFlag)) {
                        sleeping = false
                        silentBlocks = 0
                        try { track.play() } catch (_: Throwable) {}
                    }
                    continue
                }

                val profileNow = latencyProfile
                if (profileNow != appliedProfile) {
                    appliedProfile = profileNow
                    applyTargetTrackBuffer(track, appliedProfile)
                }
                val blockFrames = min(nativeBufferFrames, appliedProfile.maxSliceFrames).coerceIn(64, maxSlice)
                val blockBudgetNs = (blockFrames.toDouble() / nativeSampleRate.toDouble()) * 1_000_000_000.0
                val idleThresholdBlocks = (nativeSampleRate * 4) / blockFrames

                val tStart = System.nanoTime()

                // 1. Drain lock-free command queue
                drainCommands()

                val hasMelodic = voicePool.activeCount() > 0
                val hasDrum = drumBrain.hasActiveDrumVoices()
                val fxTailActive = (fxRack.tapeEnabled || fxRack.reverbEnabled || fxRack.chorusEnabled) &&
                    silentBlocks < ((nativeSampleRate * 3) / blockFrames)

                var peakL = 0f
                var peakR = 0f

                if (!hasMelodic && !hasDrum && !isRecordingFlag && !fxTailActive) {
                    // Fast zero-CPU silence path when Keep Audio Hot is active and tails decayed
                    for (i in 0 until blockFrames * 2) interleaved[i] = 0f
                } else {
                    // 2. Zero scratch buffers
                    for (i in 0 until blockFrames) {
                        bufL[i] = 0f
                        bufR[i] = 0f
                    }

                    // 3. Render active melodic/SF2/Wavetable voices
                    val list = sf2Presets
                    val presetA = list.getOrNull(sf2IndexA)
                    val presetB = list.getOrNull(sf2IndexB)
                    if (hasMelodic) {
                        voicePool.renderVoices(bufL, bufR, blockFrames, nativeSampleRate, params)
                    }

                    // 4. Render sample-accurate Drum/DubBrain/Accompaniment + LFO Matrix
                    drumBrain.processSequencersAndBlock(bufL, bufR, blockFrames, nativeSampleRate, voicePool, params, presetA, presetB)

                    // 5. Stereo DSP FX Rack (auto-bypasses disabled modules)
                    fxRack.processBlock(bufL, bufR, blockFrames, nativeSampleRate, drumBrain.bpm)

                    // 6. Interleave & measure peak
                    var outIdx = 0
                    for (i in 0 until blockFrames) {
                        val l = bufL[i]
                        val r = bufR[i]
                        interleaved[outIdx++] = l
                        interleaved[outIdx++] = r
                        val al = abs(l)
                        val ar = abs(r)
                        if (al > peakL) peakL = al
                        if (ar > peakR) peakR = ar
                    }

                    // 7. Feed 24-bit WAV ring buffer if recording
                    if (isRecordingFlag) {
                        recordRingBuffer.writeBlock(bufL, bufR, blockFrames)
                    }
                }

                // 8. Blocking write to low-latency AudioTrack (Float32 or PCM16 fallback)
                val writtenSamples = try {
                    if (!isPcm16Fallback) {
                        track.write(interleaved, 0, blockFrames * 2, AudioTrack.WRITE_BLOCKING)
                    } else {
                        val n = blockFrames * 2
                        for (i in 0 until n) {
                            val v = DspMath.clamp(interleaved[i], -1f, 1f)
                            interleaved16[i] = (v * 32767f).toInt().toShort()
                        }
                        track.write(interleaved16, 0, n, AudioTrack.WRITE_BLOCKING)
                    }
                } catch (_: Throwable) {
                    -1
                }
                if (writtenSamples < 0) {
                    releaseAudioTrack()
                    track = try {
                        createAudioTrack()
                    } catch (_: Throwable) {
                        Thread.sleep(100)
                        continue
                    }
                    audioTrack = track
                    try {
                        track.play()
                        applyTargetTrackBuffer(track, appliedProfile)
                    } catch (_: Throwable) {
                    }
                    totalFramesWritten = 0L
                    lastUnderrunCheck = readUnderrunCountSafe(track)
                    continue
                } else {
                    totalFramesWritten += writtenSamples / 2
                }

                // 9. CPU telemetry, real AudioTimestamp pipeline measurement, and bounded underrun guard
                val afterWriteNs = System.nanoTime()
                val dspElapsedNs = (afterWriteNs - tStart).coerceAtLeast(0L)
                // If AudioTrack.write returned immediately (e.g. non-blocking test/virtual HAL), pace to ~block budget
                if (afterWriteNs - tStart < 400_000L && writtenSamples >= 0) {
                    try { Thread.sleep(2) } catch (_: InterruptedException) {}
                }
                val instCpu = ((dspElapsedNs.toDouble() / blockBudgetNs) * 100.0).toFloat()
                smoothedCpu = smoothedCpu * 0.85f + instCpu * 0.15f

                if (!hot && peakL < 1e-4f && peakR < 1e-4f && !hasMelodic && !hasDrum && !isRecordingFlag) {
                    silentBlocks++
                    if (silentBlocks >= idleThresholdBlocks) {
                        sleeping = true
                    }
                } else {
                    silentBlocks = 0
                }

                if (warmupBlocks > 0) warmupBlocks--

                telemetryCounter++
                val nowNs = System.nanoTime()
                if (telemetryCounter >= 12 && (nowNs - lastTelemetryNs) >= 80_000_000L) {
                    telemetryCounter = 0
                    lastTelemetryNs = nowNs
                    var measuredMs = 0f
                    try {
                        if (track.getTimestamp(timestamp)) {
                            val queuedFrames = (totalFramesWritten - timestamp.framePosition).coerceIn(0L, nativeSampleRate.toLong())
                            measuredMs = (queuedFrames.toFloat() / nativeSampleRate.toFloat()) * 1000f
                        }
                    } catch (_: Throwable) {
                    }
                    var underruns = lastUnderrunCheck
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        underruns = readUnderrunCountSafe(track)
                        val maxAutoCeiling = if (appliedProfile == LatencyProfile.ULTRA_LOW) {
                            max(nativeBufferFrames * 2, 384)
                        } else {
                            try { track.bufferCapacityInFrames } catch (_: Throwable) { 1024 }
                        }
                        if (warmupBlocks <= 0 && underruns - lastUnderrunCheck > 3 && activeTrackBufferFrames < maxAutoCeiling) {
                            try {
                                val bumped = min(maxAutoCeiling, activeTrackBufferFrames + 64)
                                val actual = track.setBufferSizeInFrames(bumped)
                                if (actual > 0) activeTrackBufferFrames = actual
                            } catch (_: Throwable) {
                            }
                        }
                        lastUnderrunCheck = underruns
                    }
                    publishTelemetry(smoothedCpu, peakL, peakR, false, measuredMs, underruns)
                }
            } catch (_: Throwable) {
                try { Thread.sleep(50) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun readUnderrunCountSafe(track: AudioTrack): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return try {
            track.underrunCount
        } catch (_: Throwable) {
            0
        }
    }

    private fun drainCommands() {
        val list = sf2Presets
        val presetA = list.getOrNull(sf2IndexA)
        val presetB = list.getOrNull(sf2IndexB)

        commandQueue.drain(128) { op, i1, i2, f1, f2, f3 ->
            when (op) {
                Op.NOTE_ON -> {
                    val eng = EngineId.entries.getOrNull(i1) ?: EngineId.MPE_POLY
                    if (eng == EngineId.DRUM) {
                        val vIdx = ((f1.toInt() - 36) % 16 + 16) % 16
                        drumBrain.triggerDrum(vIdx, f2, nativeSampleRate)
                    } else {
                        if (eng == EngineId.SF2) {
                            presetA?.let { sf2BankManager.touchBank(it) }
                        }
                        voicePool.noteOn(eng, f1, f2, i2, params, nativeSampleRate, presetA, presetB)
                        // Kronos Combi multi-engine layering (e.g. SF2 + EP-1 / CX-3 / AL-1 / MOD-7 / STR-1)
                        val layerOrd = params.combiLayerEngineOrdinal
                        val layerEng = if (layerOrd >= 0) EngineId.entries.getOrNull(layerOrd) else null
                        if (layerEng != null && layerEng != eng && layerEng != EngineId.DRUM) {
                            if (layerEng == EngineId.SF2) {
                                presetA?.let { sf2BankManager.touchBank(it) }
                            }
                            val layerVel = DspMath.clamp(f2 * params.combiLayerMix * 1.1f, 0.08f, 1.0f)
                            voicePool.noteOn(layerEng, f1, layerVel, i2 + 64, params, nativeSampleRate, presetA, presetB)
                        }
                    }
                }
                Op.NOTE_OFF -> {
                    val eng = if (i1 >= 0) EngineId.entries.getOrNull(i1) else null
                    voicePool.noteOff(eng, f1, i2, nativeSampleRate)
                    val layerOrd = params.combiLayerEngineOrdinal
                    val layerEng = if (layerOrd >= 0) EngineId.entries.getOrNull(layerOrd) else null
                    if (layerEng != null && layerEng != eng && layerEng != EngineId.DRUM) {
                        voicePool.noteOff(layerEng, f1, i2 + 64, nativeSampleRate)
                    }
                }
                Op.MPE_UPDATE -> {
                    voicePool.updateMpe(i2, f1, f2, f3)
                    if (params.combiLayerEngineOrdinal >= 0) {
                        voicePool.updateMpe(i2 + 64, f1, f2, f3)
                    }
                }
                Op.ENGINE_PARAM -> applyEngineParam(i2, f1)
                Op.FX_PARAM -> applyFxParam(i2, f1)
                Op.MASTER_LEVEL -> fxRack.masterLevel = DspMath.clamp(f1, 0f, 1.2f)
                Op.PANIC -> {
                    val eng = if (i1 >= 0) EngineId.entries.getOrNull(i1) else null
                    voicePool.panic(eng)
                }
                Op.DRUM_HIT -> drumBrain.triggerDrum(i1, f1, nativeSampleRate)
                Op.DRUM_STEP -> {
                    if (i1 in 0 until DrumAndBrainEngine.NUM_DRUM_VOICES && i2 in 0 until DrumAndBrainEngine.MAX_STEPS) {
                        drumBrain.drumPattern[i1][i2] = f1 > 0.5f
                    }
                }
                Op.DRUM_CLEAR -> {
                    for (r in 0 until DrumAndBrainEngine.NUM_DRUM_VOICES) drumBrain.drumPattern[r].fill(false)
                }
                Op.DRUM_GENERATE -> {
                    val style = DrumPatternStyle.entries.getOrElse(i1) { DrumPatternStyle.DUB }
                    drumBrain.generateDrumPattern(style)
                }
                Op.SEQ_TRANSPORT -> {
                    if (i1 == 0) drumBrain.drumPlaying = i2 == 1
                    else if (i1 == 1) drumBrain.brainPlaying = i2 == 1
                }
                Op.DUB_STEP -> {
                    if (i1 in 0 until 4 && i2 in 0 until DrumAndBrainEngine.MAX_STEPS) {
                        drumBrain.dubPattern[i1][i2] = f1 > 0.5f
                    }
                }
                Op.DUB_MUTATE -> drumBrain.generateEuclideanPatterns()
                Op.DUB_CLEAR -> {
                    for (r in 0 until 4) drumBrain.dubPattern[r].fill(false)
                }
                Op.RIDDIM_MODE -> {
                    if (i1 in 0 until 4) drumBrain.riddimModes[i1] = i2 == 1
                }
                Op.MATRIX_TOGGLE -> {
                    if (i1 in 0 until 8 && i2 in 0 until 8) {
                        val shape = f1.toInt()
                        if (shape >= 0) {
                            drumBrain.matrixLinks[i1][i2] = shape
                        } else {
                            drumBrain.matrixLinks[i1][i2] = if (drumBrain.matrixLinks[i1][i2] >= 0) -1 else 0
                        }
                    }
                }
                Op.MATRIX_RANDOM -> drumBrain.randomizeMatrix()
                Op.MATRIX_CLEAR -> drumBrain.clearMatrix()
                Op.SF2_PRESET -> {
                    if (i1 == 0) sf2IndexA = i2
                    else sf2IndexB = i2
                }
            }
        }
    }

    private fun applyEngineParam(id: Int, v: Float) {
        when (id) {
            ParamId.MPE_WAVEFORM -> params.mpeWaveform = v.toInt().coerceIn(0, 6)
            ParamId.MPE_MOD_RATIO -> params.mpeModRatio = DspMath.clamp(v, 0.25f, 8f)
            ParamId.MPE_MOD_INDEX -> params.mpeModIndex = DspMath.clamp(v, 0f, 200f)
            ParamId.MPE_CUTOFF -> params.mpeCutoff = DspMath.clamp(v, 60f, 16000f)
            ParamId.MPE_RESONANCE -> params.mpeResonance = DspMath.clamp(v, 0.5f, 10f)
            ParamId.MPE_ATTACK -> params.mpeAttack = DspMath.clamp(v, 0.002f, 2f)
            ParamId.MPE_RELEASE -> params.mpeRelease = DspMath.clamp(v, 0.02f, 3f)
            ParamId.MPE_LEVEL -> params.mpeLevel = DspMath.clamp(v, 0f, 1f)
            ParamId.SF2_CUTOFF -> params.sf2Cutoff = DspMath.clamp(v, 100f, 18000f)
            ParamId.SF2_RESONANCE -> params.sf2Resonance = DspMath.clamp(v, 0.5f, 10f)
            ParamId.SF2_ATK_SCALE -> params.sf2AttackScale = DspMath.clamp(v, 0.1f, 4f)
            ParamId.SF2_REL_SCALE -> params.sf2ReleaseScale = DspMath.clamp(v, 0.1f, 4f)
            ParamId.SF2_LEVEL -> params.sf2Level = DspMath.clamp(v, 0f, 1f)
            ParamId.SF2_LAYER_ON -> params.sf2LayerEnabled = v > 0.5f
            ParamId.SF2_LAYER_MIX -> params.sf2LayerMix = DspMath.clamp(v, 0f, 1f)
            ParamId.AURA_RATIO -> params.auraFmRatio = DspMath.clamp(v, 0.25f, 8f)
            ParamId.AURA_INDEX -> params.auraFmIndex = DspMath.clamp(v, 0f, 200f)
            ParamId.AURA_LEVEL -> params.auraFmLevel = DspMath.clamp(v, 0f, 1f)
            ParamId.FM6_INDEX -> params.fm6ModIndex = DspMath.clamp(v, 0f, 12f)
            ParamId.FM6_LEVEL -> params.fm6Level = DspMath.clamp(v, 0f, 1f)
            ParamId.DRONE_CUTOFF -> params.droneCutoff = DspMath.clamp(v, 80f, 12000f)
            ParamId.DRONE_RES -> params.droneResonance = DspMath.clamp(v, 0.5f, 10f)
            ParamId.DRONE_DETUNE -> params.droneDetune = DspMath.clamp(v, 0f, 1f)
            ParamId.DRONE_LEVEL -> params.droneLevel = DspMath.clamp(v, 0f, 1f)
            ParamId.AMBIENT_SPACE -> params.ambientSpace = DspMath.clamp(v, 0f, 1f)
            ParamId.AMBIENT_LEVEL -> params.ambientLevel = DspMath.clamp(v, 0f, 1f)
            ParamId.WT_POSITION -> params.wtPosition = DspMath.clamp(v, 0f, 1f)
            ParamId.WT_ATTACK -> params.wtAttack = DspMath.clamp(v, 0.001f, 2f)
            ParamId.WT_RELEASE -> params.wtRelease = DspMath.clamp(v, 0.02f, 3f)
            ParamId.WT_LEVEL -> params.wtLevel = DspMath.clamp(v, 0f, 1f)
            ParamId.DRUM_BPM -> drumBrain.bpm = DspMath.clamp(v, 60f, 200f)
            ParamId.DRUM_KIT -> drumBrain.kit = DrumKitType.entries.getOrElse(v.toInt()) { DrumKitType.STUDIO }
            ParamId.DRUM_STEPS -> {
                val s = v.toInt().coerceIn(8, 16)
                if (s != drumBrain.steps) {
                    drumBrain.steps = s
                    drumBrain.generateEuclideanPatterns()
                }
            }
            ParamId.DRUM_LEVEL -> drumBrain.drumLevel = DspMath.clamp(v, 0f, 1.2f)
            ParamId.DUB_EVOLVE -> drumBrain.evolveAmount = DspMath.clamp(v, 0f, 1f)
            ParamId.DUB_FREEZE -> drumBrain.brainFrozen = v > 0.5f
            ParamId.SYNC_COMP_MS -> {
                val c = DspMath.clamp(v, 0f, 200f)
                syncCompMs = c
                drumBrain.syncCompensationMs = c
            }
            ParamId.LATENCY_PROFILE -> {
                latencyProfile = LatencyProfile.entries.getOrElse(v.toInt()) { LatencyProfile.ULTRA_LOW }
            }
            ParamId.KEEP_AUDIO_HOT -> {
                keepAudioHot = v > 0.5f
            }
            ParamId.MOD7_RATIO -> params.mod7Ratio = DspMath.clamp(v, 0.25f, 8f)
            ParamId.MOD7_INDEX -> params.mod7Index = DspMath.clamp(v, 0f, 6f)
            ParamId.MOD7_FEEDBACK -> params.mod7Feedback = DspMath.clamp(v, 0f, 0.95f)
            ParamId.MOD7_SHAPE -> params.mod7Shape = DspMath.clamp(v, 0f, 1f)
            ParamId.AL1_CUTOFF -> params.al1Cutoff = DspMath.clamp(v, 80f, 14000f)
            ParamId.AL1_RES -> params.al1Resonance = DspMath.clamp(v, 0.5f, 9f)
            ParamId.AL1_DRIFT -> params.al1Drift = DspMath.clamp(v, 0f, 1f)
            ParamId.AL1_SUB -> params.al1SubMix = DspMath.clamp(v, 0f, 1f)
            ParamId.STR1_DAMPING -> params.str1Damping = DspMath.clamp(v, 0f, 1f)
            ParamId.STR1_PICK -> params.str1PickPos = DspMath.clamp(v, 0.08f, 0.48f)
            ParamId.STR1_BODY -> params.str1Body = DspMath.clamp(v, 0f, 1f)
            ParamId.CX3_SUB16 -> params.cx3Sub16 = DspMath.clamp(v, 0f, 1f)
            ParamId.CX3_FUND8 -> params.cx3Fund8 = DspMath.clamp(v, 0f, 1f)
            ParamId.CX3_HARM -> params.cx3Harm = DspMath.clamp(v, 0f, 1f)
            ParamId.CX3_ROTARY -> params.cx3RotaryRate = DspMath.clamp(v, 0.2f, 8f)
            ParamId.CX3_DRIVE -> params.cx3Drive = DspMath.clamp(v, 0f, 1f)
            ParamId.EP1_TINE -> params.ep1Tine = DspMath.clamp(v, 0f, 1f)
            ParamId.EP1_BARK -> params.ep1Bark = DspMath.clamp(v, 0f, 1f)
            ParamId.EP1_NOISE -> params.ep1Noise = DspMath.clamp(v, 0f, 1f)
            ParamId.EP1_TREM -> params.ep1Tremolo = DspMath.clamp(v, 0f, 1f)
            ParamId.COMBI_LAYER_ENGINE -> params.combiLayerEngineOrdinal = v.toInt()
            ParamId.COMBI_LAYER_MIX -> params.combiLayerMix = DspMath.clamp(v, 0f, 1f)
        }
    }

    private fun applyFxParam(id: Int, v: Float) {
        when (id) {
            FxParamId.GATE_ON -> fxRack.gateEnabled = v > 0.5f
            FxParamId.GATE_THRESH -> fxRack.gateThresholdDb = DspMath.clamp(v, -60f, 0f)
            FxParamId.COMP_ON -> fxRack.compEnabled = v > 0.5f
            FxParamId.COMP_THRESH -> fxRack.compThresholdDb = DspMath.clamp(v, -60f, 0f)
            FxParamId.COMP_RATIO -> fxRack.compRatio = DspMath.clamp(v, 1f, 20f)
            FxParamId.TAPE_ON -> fxRack.tapeEnabled = v > 0.5f
            FxParamId.TAPE_DIV -> fxRack.tapeDivision = DspMath.clamp(v, 0.25f, 2f)
            FxParamId.TAPE_FB -> fxRack.tapeFeedback = DspMath.clamp(v, 0f, 0.96f)
            FxParamId.TAPE_TONE -> fxRack.tapeToneHz = DspMath.clamp(v, 200f, 9000f)
            FxParamId.TAPE_WOW -> fxRack.tapeWowDepth = DspMath.clamp(v, 0f, 0.02f)
            FxParamId.TAPE_FLUTTER -> fxRack.tapeFlutterDepth = DspMath.clamp(v, 0f, 0.005f)
            FxParamId.TAPE_MIX -> fxRack.tapeMix = DspMath.clamp(v, 0f, 1f)
            FxParamId.REVERB_ON -> fxRack.reverbEnabled = v > 0.5f
            FxParamId.REVERB_MIX -> fxRack.reverbMix = DspMath.clamp(v, 0f, 1f)
            FxParamId.REVERB_DAMP -> fxRack.reverbDamping = DspMath.clamp(v, 0.05f, 0.95f)
            FxParamId.CHORUS_ON -> fxRack.chorusEnabled = v > 0.5f
            FxParamId.CHORUS_MIX -> fxRack.chorusMix = DspMath.clamp(v, 0f, 1f)
            FxParamId.CHORUS_RATE -> fxRack.chorusRateHz = DspMath.clamp(v, 0.1f, 5f)
            FxParamId.DRIVE_ON -> fxRack.driveEnabled = v > 0.5f
            FxParamId.DRIVE_AMOUNT -> fxRack.driveAmount = DspMath.clamp(v, 1f, 6f)
            FxParamId.CRUSH_ON -> fxRack.crushEnabled = v > 0.5f
            FxParamId.CRUSH_AMOUNT -> fxRack.crushAmount = DspMath.clamp(v, 0f, 1f)
        }
    }

    private fun publishTelemetry(
        cpu: Float,
        peakL: Float,
        peakR: Float,
        sleeping: Boolean,
        measuredPipelineMs: Float,
        underruns: Int
    ) {
        val sliceFrames = min(nativeBufferFrames, latencyProfile.maxSliceFrames).coerceIn(64, 256)
        val latencyMs = (activeTrackBufferFrames.toFloat() / nativeSampleRate.toFloat()) * 1000f
        val ramMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024f * 1024f)
        _telemetry.value = AudioTelemetry(
            isRunning = running.get(),
            isIdleSleeping = sleeping,
            isLowLatencyMode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            keepAudioHot = keepAudioHot,
            sampleRate = nativeSampleRate,
            bufferFrames = sliceFrames,
            trackBufferFrames = activeTrackBufferFrames,
            estimatedLatencyMs = latencyMs,
            measuredPipelineLatencyMs = measuredMsOrEstimate(measuredPipelineMs, latencyMs),
            syncCompensationMs = syncCompMs,
            outputRouteLabel = outputRouteLabel,
            isBluetoothOutput = isBluetoothOutput,
            underrunCount = underruns,
            cpuLoadPercent = cpu.coerceIn(0f, 100f),
            activeVoices = voicePool.activeCount(),
            maxVoices = voicePool.maxVoices,
            voiceStealsCount = voicePool.stealCount,
            peakLeft = peakL.coerceIn(0f, 1f),
            peakRight = peakR.coerceIn(0f, 1f),
            ramUsedMb = ramMb,
            sf2CacheLimitMb = 64,
            currentDrumStep = drumBrain.uiDrumStep,
            currentDubStep = drumBrain.uiDubStep,
            totalSteps = drumBrain.steps,
            midiDeviceName = midiDeviceName,
            isRecording = isRecordingFlag,
            recordingSeconds = recordingSecondsValue
        )
    }

    private fun measuredMsOrEstimate(measured: Float, fallback: Float): Float =
        if (measured > 0.2f) measured else fallback
}
