package com.example.audio.midi

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import com.example.audio.engine.AuraAudioEngine
import com.example.audio.engine.EngineId
import kotlin.math.min

/**
 * USB / BLE MIDI Input & MPE Listener using android.media.midi.MidiManager.
 */
class AndroidMidiController(
    context: Context,
    private val engine: AuraAudioEngine
) {
    private val hasMidi = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)
    private val midiManager: MidiManager? = if (hasMidi) {
        context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    } else null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var openDevice: MidiDevice? = null
    private var openPort: MidiOutputPort? = null

    @Volatile
    var targetEngine: EngineId = EngineId.MPE_POLY

    @Volatile
    var bendRangeSemitones: Float = 12f

    // Simple per-channel MPE expression cache
    private val chanBend = FloatArray(16)
    private val chanTimbre = FloatArray(16) { 0.5f }
    private val chanPressure = FloatArray(16) { 0.8f }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            if (openDevice == null && device.outputPortCount > 0) {
                connectDevice(device)
            }
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            if (openDevice?.info?.id == device.id) {
                closeCurrentDevice()
                engine.setMidiDeviceName(null)
            }
        }
    }

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            if (count <= 0) return
            var i = offset
            val end = min(msg.size, offset + count)
            while (i < end) {
                val status = msg[i].toInt() and 0xFF
                if (status < 0x80) {
                    i++
                    continue
                }
                val type = status and 0xF0
                val ch = status and 0x0F
                when (type) {
                    0x90 -> { // Note On
                        if (i + 2 < end) {
                            val note = (msg[i + 1].toInt() and 0x7F).toFloat()
                            val vel = (msg[i + 2].toInt() and 0x7F) / 127f
                            if (vel > 0f) {
                                engine.noteOn(targetEngine, note, vel, ch)
                            } else {
                                engine.noteOff(targetEngine, note, ch)
                            }
                            i += 3
                        } else break
                    }
                    0x80 -> { // Note Off
                        if (i + 2 < end) {
                            val note = (msg[i + 1].toInt() and 0x7F).toFloat()
                            engine.noteOff(targetEngine, note, ch)
                            i += 3
                        } else break
                    }
                    0xE0 -> { // Pitch Bend (14-bit)
                        if (i + 2 < end) {
                            val lsb = msg[i + 1].toInt() and 0x7F
                            val msb = msg[i + 2].toInt() and 0x7F
                            val raw = ((msb shl 7) or lsb) - 8192
                            chanBend[ch] = (raw / 8192f) * bendRangeSemitones
                            engine.updateMpe(ch, chanBend[ch], chanTimbre[ch], chanPressure[ch])
                            i += 3
                        } else break
                    }
                    0xB0 -> { // Control Change (CC#74 MPE Timbre, CC#1 ModWheel -> Cutoff)
                        if (i + 2 < end) {
                            val cc = msg[i + 1].toInt() and 0x7F
                            val value = (msg[i + 2].toInt() and 0x7F) / 127f
                            when (cc) {
                                74 -> {
                                    chanTimbre[ch] = value
                                    engine.updateMpe(ch, chanBend[ch], chanTimbre[ch], chanPressure[ch])
                                }
                                1, 71 -> {
                                    engine.setEngineParam(AuraAudioEngine.ParamId.MPE_CUTOFF, 120f + value * 10000f)
                                }
                                123 -> engine.panic() // All Notes Off
                            }
                            i += 3
                        } else break
                    }
                    0xD0 -> { // Channel Pressure (MPE Pressure)
                        if (i + 1 < end) {
                            chanPressure[ch] = (msg[i + 1].toInt() and 0x7F) / 127f
                            engine.updateMpe(ch, chanBend[ch], chanTimbre[ch], chanPressure[ch])
                            i += 2
                        } else break
                    }
                    else -> i++
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun start() {
        val mm = midiManager ?: return
        try {
            mm.registerDeviceCallback(deviceCallback, mainHandler)
            mm.devices.firstOrNull { it.outputPortCount > 0 }?.let { connectDevice(it) }
        } catch (_: Throwable) {
        }
    }

    private fun connectDevice(info: MidiDeviceInfo) {
        try {
            midiManager?.openDevice(info, { device ->
                if (device == null) return@openDevice
                try {
                    val port = device.openOutputPort(0)
                    if (port != null) {
                        openDevice = device
                        openPort = port
                        port.connect(receiver)
                        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI Device"
                        engine.setMidiDeviceName(name)
                    } else {
                        device.close()
                    }
                } catch (_: Throwable) {
                    try { device.close() } catch (_: Throwable) {}
                }
            }, mainHandler)
        } catch (_: Throwable) {
        }
    }

    private fun closeCurrentDevice() {
        try {
            openPort?.disconnect(receiver)
            openPort?.close()
            openDevice?.close()
        } catch (_: Throwable) {
        }
        openPort = null
        openDevice = null
    }

    fun stop() {
        try {
            midiManager?.unregisterDeviceCallback(deviceCallback)
        } catch (_: Throwable) {
        }
        closeCurrentDevice()
    }
}
