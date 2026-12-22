package com.example.audio.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streams stereo float audio from StereoFloatRingBuffer on Dispatchers.IO into a standard 24-bit PCM WAV file.
 */
class Wav24Exporter(
    private val ringBuffer: StereoFloatRingBuffer,
    private val scope: CoroutineScope
) {
    val isRecording = AtomicBoolean(false)
    private var writerJob: Job? = null
    private var outputFile: File? = null
    private var totalFramesWritten = 0L
    private var currentSampleRate = 48000

    fun start(destFile: File, sampleRate: Int, trimLeadMs: Float = 0f): Boolean {
        if (isRecording.get()) return false
        currentSampleRate = sampleRate
        outputFile = destFile
        totalFramesWritten = 0L
        ringBuffer.reset()
        destFile.parentFile?.mkdirs()

        var framesToSkip = ((trimLeadMs.coerceIn(0f, 200f) / 1000f) * sampleRate).toInt()
        isRecording.set(true)
        writerJob = scope.launch(Dispatchers.IO) {
            val tmpL = FloatArray(2048)
            val tmpR = FloatArray(2048)
            val byteBuf = ByteArray(2048 * 6)
            BufferedOutputStream(FileOutputStream(destFile), 32768).use { bos ->
                // Write placeholder 44-byte WAV header
                bos.write(buildWavHeader(sampleRate, 0L))
                while (isActive && isRecording.get()) {
                    val read = ringBuffer.readBlock(tmpL, tmpR, 2048)
                    if (read > 0) {
                        if (framesToSkip >= read) {
                            framesToSkip -= read
                        } else if (framesToSkip > 0) {
                            val remain = read - framesToSkip
                            for (i in 0 until remain) {
                                tmpL[i] = tmpL[i + framesToSkip]
                                tmpR[i] = tmpR[i + framesToSkip]
                            }
                            framesToSkip = 0
                            encode24BitFrames(tmpL, tmpR, remain, byteBuf)
                            bos.write(byteBuf, 0, remain * 6)
                            totalFramesWritten += remain
                        } else {
                            encode24BitFrames(tmpL, tmpR, read, byteBuf)
                            bos.write(byteBuf, 0, read * 6)
                            totalFramesWritten += read
                        }
                    } else {
                        delay(8)
                    }
                }
                // Drain remaining frames after stop
                while (true) {
                    val read = ringBuffer.readBlock(tmpL, tmpR, 2048)
                    if (read <= 0) break
                    encode24BitFrames(tmpL, tmpR, read, byteBuf)
                    bos.write(byteBuf, 0, read * 6)
                    totalFramesWritten += read
                }
                bos.flush()
            }
            patchWavHeaderSizes(destFile, sampleRate, totalFramesWritten)
        }
        return true
    }

    suspend fun stop(): File? {
        if (!isRecording.compareAndSet(true, false)) return null
        writerJob?.join()
        writerJob = null
        val file = outputFile
        return if (file != null && totalFramesWritten > 0L) file else null
    }

    private fun encode24BitFrames(l: FloatArray, r: FloatArray, count: Int, out: ByteArray) {
        var pos = 0
        val max24 = 8388607f
        for (i in 0 until count) {
            val lv = DspMath.clamp(l[i], -1f, 1f)
            val rv = DspMath.clamp(r[i], -1f, 1f)
            val li = (lv * max24).toInt()
            val ri = (rv * max24).toInt()
            out[pos++] = (li and 0xFF).toByte()
            out[pos++] = ((li shr 8) and 0xFF).toByte()
            out[pos++] = ((li shr 16) and 0xFF).toByte()
            out[pos++] = (ri and 0xFF).toByte()
            out[pos++] = ((ri shr 8) and 0xFF).toByte()
            out[pos++] = ((ri shr 16) and 0xFF).toByte()
        }
    }

    private fun buildWavHeader(sampleRate: Int, totalFrames: Long): ByteArray {
        val dataSize = totalFrames * 6L
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt((36L + dataSize).toInt())
        bb.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16) // PCM chunk size
        bb.putShort(1) // PCM format
        bb.putShort(2) // stereo
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * 6) // byte rate
        bb.putShort(6) // block align
        bb.putShort(24) // bits per sample
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSize.toInt())
        return bb.array()
    }

    private fun patchWavHeaderSizes(file: File, sampleRate: Int, totalFrames: Long) {
        if (!file.exists()) return
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(buildWavHeader(sampleRate, totalFrames))
        }
    }

    companion object {
        data class DecodedWav(val samples: FloatArray, val sampleRate: Int)

        fun decodeWavMono(bytes: ByteArray): DecodedWav {
            if (bytes.size < 44) throw IllegalArgumentException("ملف WAV قصير جداً")
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") throw IllegalArgumentException("تنسيق WAV غير صالح")

            var pos = 12
            var audioFormat = 1
            var channels = 1
            var sampleRate = 44100
            var bitsPerSample = 16
            var dataOffset = -1
            var dataSize = 0

            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val sz = bb.getInt(pos + 4)
                val payload = pos + 8
                if (id == "fmt " && payload + 16 <= bytes.size) {
                    audioFormat = bb.getShort(payload).toInt() and 0xFFFF
                    channels = bb.getShort(payload + 2).toInt() and 0xFFFF
                    sampleRate = bb.getInt(payload + 4)
                    bitsPerSample = bb.getShort(payload + 14).toInt() and 0xFFFF
                } else if (id == "data") {
                    dataOffset = payload
                    dataSize = minOf(sz, bytes.size - payload)
                    break
                }
                pos = payload + sz + (sz and 1)
            }

            if (dataOffset < 0 || dataSize <= 0) throw IllegalArgumentException("بيانات WAV مفقودة")
            val bytesPerSample = bitsPerSample / 8
            if (bytesPerSample !in listOf(2, 3, 4)) throw IllegalArgumentException("عمق بت غير مدعوم: $bitsPerSample")
            val frameAlign = bytesPerSample * channels
            val frames = dataSize / frameAlign
            val mono = FloatArray(frames)

            for (f in 0 until frames) {
                var sum = 0f
                val frameBase = dataOffset + f * frameAlign
                for (ch in 0 until channels) {
                    val off = frameBase + ch * bytesPerSample
                    val sample = when {
                        audioFormat == 3 && bitsPerSample == 32 -> bb.getFloat(off)
                        bitsPerSample == 16 -> bb.getShort(off).toFloat() / 32768f
                        bitsPerSample == 24 -> {
                            val b0 = bytes[off].toInt() and 0xFF
                            val b1 = bytes[off + 1].toInt() and 0xFF
                            val b2 = bytes[off + 2].toInt()
                            val v = (b2 shl 16) or (b1 shl 8) or b0
                            v.toFloat() / 8388608f
                        }
                        bitsPerSample == 32 -> bb.getInt(off).toFloat() / 2147483648f
                        else -> 0f
                    }
                    sum += sample
                }
                mono[f] = sum / channels
            }
            return DecodedWav(mono, sampleRate)
        }

        fun copyFileToStream(source: File, out: OutputStream) {
            source.inputStream().use { input -> input.copyTo(out) }
        }
    }
}
