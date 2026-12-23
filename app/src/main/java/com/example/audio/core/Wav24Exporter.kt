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
        val fadeInFrames = maxOf(64, (sampleRate * 0.006f).toInt())
        val fadeOutFrames = maxOf(128, (sampleRate * 0.012f).toInt())
        var writtenForFadeIn = 0L
        var dcX1L = 0f
        var dcY1L = 0f
        var dcX1R = 0f
        var dcY1R = 0f

        isRecording.set(true)
        writerJob = scope.launch(Dispatchers.IO) {
            val tmpL = FloatArray(2048)
            val tmpR = FloatArray(2048)
            val byteBuf = ByteArray(2048 * 6)
            fun processAndWrite(bos: BufferedOutputStream, count: Int) {
                for (i in 0 until count) {
                    var l = tmpL[i]
                    var r = tmpR[i]
                    if (!l.isFinite()) l = 0f
                    if (!r.isFinite()) r = 0f
                    // 1-pole DC blocker (~5 Hz) prevents asymmetric saturation pops
                    val yl = l - dcX1L + 0.9992f * dcY1L
                    dcX1L = l; dcY1L = yl
                    val yr = r - dcX1R + 0.9992f * dcY1R
                    dcX1R = r; dcY1R = yr
                    // Smooth 6ms raised-cosine fade-in prevents start-of-recording clicks
                    val g = if (writtenForFadeIn < fadeInFrames) {
                        val t = writtenForFadeIn.toFloat() / fadeInFrames.toFloat()
                        0.5f - 0.5f * kotlin.math.cos(t * Math.PI.toFloat())
                    } else 1f
                    tmpL[i] = yl * g
                    tmpR[i] = yr * g
                    writtenForFadeIn++
                }
                encode24BitFrames(tmpL, tmpR, count, byteBuf)
                bos.write(byteBuf, 0, count * 6)
                totalFramesWritten += count
            }
            BufferedOutputStream(FileOutputStream(destFile), 65536).use { bos ->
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
                            processAndWrite(bos, remain)
                        } else {
                            processAndWrite(bos, read)
                        }
                    } else {
                        delay(4)
                    }
                }
                // Drain remaining frames after stop
                while (true) {
                    val read = ringBuffer.readBlock(tmpL, tmpR, 2048)
                    if (read <= 0) break
                    processAndWrite(bos, read)
                }
                bos.flush()
            }
            applyTailFadeOut24Bit(destFile, totalFramesWritten, fadeOutFrames)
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
            val li = kotlin.math.round(lv * max24).toInt().coerceIn(-8388607, 8388607)
            val ri = kotlin.math.round(rv * max24).toInt().coerceIn(-8388607, 8388607)
            out[pos++] = (li and 0xFF).toByte()
            out[pos++] = ((li shr 8) and 0xFF).toByte()
            out[pos++] = ((li shr 16) and 0xFF).toByte()
            out[pos++] = (ri and 0xFF).toByte()
            out[pos++] = ((ri shr 8) and 0xFF).toByte()
            out[pos++] = ((ri shr 16) and 0xFF).toByte()
        }
    }

    private fun applyTailFadeOut24Bit(file: File, totalFrames: Long, fadeFrames: Int) {
        if (!file.exists() || totalFrames <= 0L || fadeFrames <= 0) return
        val framesToFade = minOf(totalFrames, fadeFrames.toLong()).toInt()
        if (framesToFade <= 1) return
        val byteLen = framesToFade * 6
        val startOffset = 44L + (totalFrames - framesToFade) * 6L
        val buf = ByteArray(byteLen)
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(startOffset)
            raf.readFully(buf)
            for (i in 0 until framesToFade) {
                val t = i.toFloat() / (framesToFade - 1).toFloat()
                val gain = 0.5f + 0.5f * kotlin.math.cos(t * Math.PI.toFloat())
                val base = i * 6
                for (ch in 0..1) {
                    val off = base + ch * 3
                    val b0 = buf[off].toInt() and 0xFF
                    val b1 = buf[off + 1].toInt() and 0xFF
                    val b2 = buf[off + 2].toInt()
                    val sample = (b2 shl 16) or (b1 shl 8) or b0
                    val faded = kotlin.math.round(sample * gain).toInt().coerceIn(-8388607, 8388607)
                    buf[off] = (faded and 0xFF).toByte()
                    buf[off + 1] = ((faded shr 8) and 0xFF).toByte()
                    buf[off + 2] = ((faded shr 16) and 0xFF).toByte()
                }
            }
            raf.seek(startOffset)
            raf.write(buf)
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
