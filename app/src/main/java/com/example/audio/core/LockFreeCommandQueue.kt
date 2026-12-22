package com.example.audio.core

import java.util.concurrent.atomic.AtomicInteger

/**
 * Lock-free Single-Producer / Multi-Producer-Safe (via spin-free CAS write index reservation
 * or UI-serialized writes) wait-free SPSC Command Ring Buffer for the audio render thread.
 * Zero allocations on push() and poll().
 */
class LockFreeCommandQueue(capacityPowerOfTwo: Int = 1024) {
    init {
        require(capacityPowerOfTwo > 0 && (capacityPowerOfTwo and (capacityPowerOfTwo - 1)) == 0)
    }

    @PublishedApi internal val mask = capacityPowerOfTwo - 1
    @PublishedApi internal val head = AtomicInteger(0) // written by producer
    @PublishedApi internal val tail = AtomicInteger(0) // written by consumer (audio thread)
    private val writeLock = Any() // only serializes UI/MIDI producers; audio thread NEVER locks

    @PublishedApi internal val op = IntArray(capacityPowerOfTwo)
    @PublishedApi internal val i1 = IntArray(capacityPowerOfTwo)
    @PublishedApi internal val i2 = IntArray(capacityPowerOfTwo)
    @PublishedApi internal val f1 = FloatArray(capacityPowerOfTwo)
    @PublishedApi internal val f2 = FloatArray(capacityPowerOfTwo)
    @PublishedApi internal val f3 = FloatArray(capacityPowerOfTwo)

    fun push(
        opcode: Int,
        arg1: Int = 0,
        arg2: Int = 0,
        val1: Float = 0f,
        val2: Float = 0f,
        val3: Float = 0f
    ): Boolean {
        synchronized(writeLock) {
            val h = head.get()
            val t = tail.get()
            if (h - t >= op.size) return false // queue full, drop gracefully rather than block
            val idx = h and mask
            op[idx] = opcode
            i1[idx] = arg1
            i2[idx] = arg2
            f1[idx] = val1
            f2[idx] = val2
            f3[idx] = val3
            head.lazySet(h + 1)
            return true
        }
    }

    inline fun drain(maxCommands: Int = 128, crossinline consumer: (op: Int, i1: Int, i2: Int, f1: Float, f2: Float, f3: Float) -> Unit) {
        var processed = 0
        while (processed < maxCommands) {
            val t = tail.get()
            val h = head.get()
            if (t == h) break
            val idx = t and mask
            val opcode = op[idx]
            val a1 = i1[idx]
            val a2 = i2[idx]
            val v1 = f1[idx]
            val v2 = f2[idx]
            val v3 = f3[idx]
            tail.lazySet(t + 1)
            consumer(opcode, a1, a2, v1, v2, v3)
            processed++
        }
    }

    object Op {
        const val NOTE_ON = 1        // i1=engineOrdinal, i2=channel, f1=midiFloat, f2=velocity
        const val NOTE_OFF = 2       // i1=engineOrdinal, i2=channel, f1=midiFloat
        const val MPE_UPDATE = 3     // i1=engineOrdinal, i2=channel, f1=bendSemis, f2=timbre, f3=pressure
        const val ENGINE_PARAM = 4   // i1=engineOrdinal, i2=paramOrdinal, f1=value
        const val PANIC = 5          // i1=engineOrdinal (-1 for all)
        const val DRUM_HIT = 6       // i1=voiceIndex, f1=velocity
        const val DRUM_STEP = 7      // i1=voiceIndex, i2=stepIndex, f1=1f/0f
        const val DRUM_CLEAR = 8
        const val FX_PARAM = 9       // i1=fxOrdinal, i2=paramOrdinal, f1=value
        const val SEQ_TRANSPORT = 10 // i1=0(drum)/1(brain), i2=1(start)/0(stop)
        const val DUB_STEP = 11      // i1=voice(0..3), i2=stepIndex, f1=1f/0f
        const val DUB_MUTATE = 12
        const val DUB_CLEAR = 13
        const val RIDDIM_MODE = 14   // i1=modeOrdinal, i2=1/0
        const val MATRIX_TOGGLE = 15 // i1=srcOrdinal, i2=tgtOrdinal, f1=lfoShapeOrdinal(-1 toggle)
        const val MATRIX_RANDOM = 16
        const val MATRIX_CLEAR = 17
        const val SF2_PRESET = 18    // i1=slot(0=A,1=B), i2=presetIndex
        const val MASTER_LEVEL = 19  // f1=level
        const val DRUM_GENERATE = 20 // i1=DrumPatternStyle.ordinal
    }
}

/**
 * Lock-free stereo Float32 ring buffer used to stream audio from the real-time render thread
 * to the background 24-bit WAV file writer without blocking or allocating.
 */
class StereoFloatRingBuffer(capacityFramesPowerOfTwo: Int = 65536) {
    init {
        require(capacityFramesPowerOfTwo > 0 && (capacityFramesPowerOfTwo and (capacityFramesPowerOfTwo - 1)) == 0)
    }

    private val mask = capacityFramesPowerOfTwo - 1
    private val left = FloatArray(capacityFramesPowerOfTwo)
    private val right = FloatArray(capacityFramesPowerOfTwo)
    private val writePos = AtomicInteger(0)
    private val readPos = AtomicInteger(0)

    fun reset() {
        readPos.set(writePos.get())
    }

    fun writeBlock(srcL: FloatArray, srcR: FloatArray, count: Int) {
        val w = writePos.get()
        val r = readPos.get()
        val free = left.size - (w - r)
        val n = if (count < free) count else free
        for (i in 0 until n) {
            val idx = (w + i) and mask
            left[idx] = srcL[i]
            right[idx] = srcR[i]
        }
        writePos.lazySet(w + n)
    }

    fun readBlock(dstL: FloatArray, dstR: FloatArray, maxCount: Int): Int {
        val w = writePos.get()
        val r = readPos.get()
        val avail = w - r
        if (avail <= 0) return 0
        val n = if (avail < maxCount) avail else maxCount
        for (i in 0 until n) {
            val idx = (r + i) and mask
            dstL[i] = left[idx]
            dstR[i] = right[idx]
        }
        readPos.lazySet(r + n)
        return n
    }
}
