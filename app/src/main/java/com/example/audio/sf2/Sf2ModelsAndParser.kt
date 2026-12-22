package com.example.audio.sf2

import com.example.audio.core.DspMath
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class Sf2Zone(
    val sampleId: Int,
    val samples: ShortArray,
    val sampleRate: Int,
    val start: Int,
    val end: Int,
    val loopStart: Int,
    val loopEnd: Int,
    val hasLoop: Boolean,
    val keyLo: Int = 0,
    val keyHi: Int = 127,
    val velLo: Int = 0,
    val velHi: Int = 127,
    val rootKey: Int = 60,
    val coarseTune: Int = 0,
    val fineTune: Int = 0,
    val scaleTuning: Int = 100,
    val attackSec: Float = 0.008f,
    val decaySec: Float = 0.3f,
    val sustainLevel: Float = 0.85f,
    val releaseSec: Float = 0.35f,
    val filterFc: Float = 16000f,
    val pan: Float = 0f // -1..+1
)

data class Sf2Preset(
    val bank: Int,
    val preset: Int,
    val name: String,
    val sourceName: String,
    val isBuiltin: Boolean,
    val zones: List<Sf2Zone>,
    val sampleByteSize: Long = 0L
)

private data class Sf2SampleHeader(
    val name: String,
    val start: Int,
    val end: Int,
    val startLoop: Int,
    val endLoop: Int,
    val sampleRate: Int,
    val originalPitch: Int,
    val correction: Int,
    val sampleType: Int
)

private data class Sf2InstZone(val sampleId: Int, val gens: Map<Int, Int>, val keyRange: IntRange, val velRange: IntRange)
private data class Sf2Inst(val name: String, val zones: List<Sf2InstZone>)

/**
 * Memory-efficient SF2 parser keeping PCM samples in compact ShortArray (Int16 = 50% RAM savings vs Float32),
 * with full velocity layer support (velRange) and 64MB memory-budget tracking.
 */
object Sf2Parser {

    fun createBuiltinPresets(sampleRate: Int = 48000): List<Sf2Preset> {
        val f0 = 261.6256 // C4
        fun synthWave(lenSec: Float, loopStartSec: Float? = null, loopEndSec: Float? = null, fn: (Double) -> Double): Sf2Zone {
            val len = max(256, (sampleRate * lenSec).toInt())
            val pcm = ShortArray(len)
            for (i in 0 until len) {
                val t = i.toDouble() / sampleRate.toDouble()
                val v = DspMath.clamp(fn(t).toFloat(), -0.98f, 0.98f)
                pcm[i] = (v * 32767f).toInt().toShort()
            }
            val ls = loopStartSec?.let { (it * sampleRate).toInt().coerceIn(0, len - 64) } ?: 0
            val le = loopEndSec?.let { (it * sampleRate).toInt().coerceIn(ls + 64, len) } ?: len
            return Sf2Zone(
                sampleId = 0,
                samples = pcm,
                sampleRate = sampleRate,
                start = 0,
                end = len,
                loopStart = ls,
                loopEnd = le,
                hasLoop = loopStartSec != null,
                rootKey = 60,
                attackSec = 0.006f,
                decaySec = 0.4f,
                sustainLevel = 0.85f,
                releaseSec = 0.55f,
                filterFc = 6500f
            )
        }

        val oudZone = synthWave(1.8f) { t ->
            exp(-t * 3.1) * (
                0.56 * sin(2.0 * PI * f0 * t) +
                    0.30 * sin(2.0 * PI * 2.0 * f0 * t) +
                    0.18 * sin(2.0 * PI * 3.0 * f0 * t) * exp(-t * 3.5) +
                    0.09 * sin(2.0 * PI * 4.0 * f0 * t) * exp(-t * 6.0)
                )
        }.copy(filterFc = 4400f, releaseSec = 0.65f)

        val epZone = synthWave(2.0f) { t ->
            exp(-t * 2.0) * (
                0.65 * sin(2.0 * PI * f0 * t) +
                    0.22 * sin(2.0 * PI * 2.0 * f0 * t) * exp(-t * 4.0) +
                    0.24 * sin(2.0 * PI * 14.0 * f0 * t) * exp(-t * 16.0)
                )
        }.copy(filterFc = 7000f, releaseSec = 0.72f)

        val stringsZone = synthWave(1.5f, loopStartSec = 0.2f, loopEndSec = 1.3f) { t ->
            var s = 0.0
            for (h in 1..6) {
                s += (1.0 / h) * sin(2.0 * PI * f0 * h * t + (h % 2) * 0.4)
            }
            s * 0.28
        }.copy(attackSec = 0.11f, sustainLevel = 0.92f, releaseSec = 0.78f, filterFc = 3600f)

        val nayZone = synthWave(1.5f, loopStartSec = 0.25f, loopEndSec = 1.3f) { t ->
            val vib = 1.0 + 0.0045 * sin(2.0 * PI * 5.2 * t)
            val breath = sin(2.0 * PI * 930.0 * t) * 0.018 + sin(2.0 * PI * 1470.0 * t) * 0.012
            0.55 * sin(2.0 * PI * f0 * vib * t) + 0.14 * sin(2.0 * PI * 2.0 * f0 * vib * t) + breath
        }.copy(attackSec = 0.06f, sustainLevel = 0.9f, releaseSec = 0.45f, filterFc = 4800f)

        return listOf(
            Sf2Preset(0, 0, "عود شرقي (مدمج)", "مدمج", true, listOf(oudZone)),
            Sf2Preset(0, 1, "بيانو كهربائي (مدمج)", "مدمج", true, listOf(epZone)),
            Sf2Preset(0, 2, "وتريات (مدمج)", "مدمج", true, listOf(stringsZone)),
            Sf2Preset(0, 3, "ناي (مدمج)", "مدمج", true, listOf(nayZone))
        )
    }

    fun parse(bytes: ByteArray, fileName: String): List<Sf2Preset> {
        if (bytes.size < 12) throw IllegalArgumentException("ملف SF2 صغير جداً")
        val magic = String(bytes, 0, 4, Charsets.US_ASCII)
        if (magic.startsWith("sfAr")) throw IllegalArgumentException("ملف sfArk مضغوط غير مدعوم")
        val form = String(bytes, 8, 4, Charsets.US_ASCII)
        if (magic != "RIFF" || form != "sfbk") throw IllegalArgumentException("الملف ليس SoundFont 2 صالحاً")

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun fcc(off: Int) = String(bytes, off, 4, Charsets.US_ASCII)
        fun cstr(off: Int, maxLen: Int): String {
            var end = off
            val limit = min(bytes.size, off + maxLen)
            while (end < limit && bytes[end].toInt() != 0) end++
            return String(bytes, off, end - off, Charsets.UTF_8).trim()
        }

        var smplOff = -1
        var smplSize = 0
        var infoName = fileName
        val pdta = mutableMapOf<String, Pair<Int, Int>>()

        fun walkChunks(start: Int, end: Int, onChunk: (String, Int, Int) -> Unit) {
            var p = start
            while (p + 8 <= end) {
                val id = fcc(p)
                val sz = bb.getInt(p + 4)
                if (sz < 0 || p + 8L + sz > bytes.size) break
                onChunk(id, p + 8, sz)
                p += 8 + sz + (sz and 1)
            }
        }

        walkChunks(12, bytes.size) { id, dataOff, sz ->
            if (id == "LIST" && sz >= 4) {
                val listType = fcc(dataOff)
                walkChunks(dataOff + 4, dataOff + sz) { subId, subOff, subSz ->
                    when {
                        listType == "INFO" && subId == "INAM" -> {
                            val n = cstr(subOff, subSz)
                            if (n.isNotEmpty()) infoName = n
                        }
                        listType == "sdta" && subId == "smpl" -> {
                            smplOff = subOff
                            smplSize = subSz
                        }
                        listType == "pdta" -> pdta[subId] = subOff to subSz
                    }
                }
            }
        }

        val required = listOf("phdr", "pbag", "pgen", "inst", "ibag", "igen", "shdr")
        val missing = required.filter { !pdta.containsKey(it) }
        if (missing.isNotEmpty()) throw IllegalArgumentException("أجزاء ناقصة: ${missing.joinToString()}")
        if (smplOff < 0 || smplSize < 2) throw IllegalArgumentException("كتلة العينات sdta/smpl مفقودة")

        val totalSamples = smplSize / 2
        val pcm = ShortArray(totalSamples)
        bb.position(smplOff)
        bb.asShortBuffer().get(pcm)

        val (shdrOff, shdrSz) = pdta.getValue("shdr")
        val shdrCount = (shdrSz / 46) - 1
        if (shdrCount < 1) throw IllegalArgumentException("لا توجد رؤوس عينات shdr")
        val shdrs = ArrayList<Sf2SampleHeader>(shdrCount)
        for (i in 0 until shdrCount) {
            val o = shdrOff + i * 46
            shdrs.add(
                Sf2SampleHeader(
                    name = cstr(o, 20),
                    start = bb.getInt(o + 20),
                    end = bb.getInt(o + 24),
                    startLoop = bb.getInt(o + 28),
                    endLoop = bb.getInt(o + 32),
                    sampleRate = bb.getInt(o + 36).let { if (it in 8000..192000) it else 44100 },
                    originalPitch = bb.get(o + 40).toInt() and 0xFF,
                    correction = bb.get(o + 41).toInt(),
                    sampleType = bb.getShort(o + 44).toInt() and 0xFFFF
                )
            )
        }

        fun readBags(key: String): IntArray {
            val (off, sz) = pdta.getValue(key)
            val n = sz / 4
            return IntArray(n) { i -> bb.getShort(off + i * 4).toInt() and 0xFFFF }
        }

        val ibags = readBags("ibag")
        val pbags = readBags("pbag")
        val (igenOff, igenSz) = pdta.getValue("igen")
        val (pgenOff, pgenSz) = pdta.getValue("pgen")
        val igenTotal = igenSz / 4
        val pgenTotal = pgenSz / 4

        fun readGens(baseOff: Int, total: Int, start: Int, end: Int): List<Triple<Int, Int, Int>> {
            val s = start.coerceIn(0, total)
            val e = end.coerceIn(s, total)
            val out = ArrayList<Triple<Int, Int, Int>>(e - s)
            for (i in s until e) {
                val o = baseOff + i * 4
                val oper = bb.getShort(o).toInt() and 0xFFFF
                val u16 = bb.getShort(o + 2).toInt() and 0xFFFF
                val i16 = bb.getShort(o + 2).toInt()
                out.add(Triple(oper, u16, i16))
            }
            return out
        }

        val (instOff, instSz) = pdta.getValue("inst")
        val instCount = (instSz / 22) - 1
        val insts = ArrayList<Sf2Inst>(max(0, instCount))
        for (i in 0 until instCount) {
            val o = instOff + i * 22
            val oNext = instOff + (i + 1) * 22
            val bStart = bb.getShort(o + 20).toInt() and 0xFFFF
            val bEnd = if (i + 1 < instCount) bb.getShort(oNext + 20).toInt() and 0xFFFF else ibags.size
            val zones = ArrayList<Sf2InstZone>()
            var globalGens = emptyMap<Int, Int>()
            var globalKey = 0..127
            var globalVel = 0..127

            for (b in bStart until bEnd) {
                val gs = ibags.getOrNull(b) ?: 0
                val ge = ibags.getOrNull(b + 1) ?: igenTotal
                val map = globalGens.toMutableMap()
                var kRange = globalKey
                var vRange = globalVel
                var sampleId: Int? = null
                for ((oper, u16, i16) in readGens(igenOff, igenTotal, gs, ge)) {
                    when (oper) {
                        53 -> sampleId = u16
                        43 -> kRange = (u16 and 0xFF)..((u16 ushr 8) and 0xFF)
                        44 -> vRange = (u16 and 0xFF)..((u16 ushr 8) and 0xFF)
                        else -> map[oper] = i16
                    }
                }
                if (b == bStart && sampleId == null) {
                    globalGens = map
                    globalKey = kRange
                    globalVel = vRange
                } else if (sampleId != null && sampleId in shdrs.indices) {
                    zones.add(Sf2InstZone(sampleId, map, kRange, vRange))
                }
            }
            insts.add(Sf2Inst(cstr(o, 20), zones))
        }

        fun tcToSec(tc: Int?, defaultSec: Float): Float {
            if (tc == null) return defaultSec
            return DspMath.clamp(2.0.pow(tc.toDouble() / 1200.0).toFloat(), 0.002f, 10f)
        }

        val (phdrOff, phdrSz) = pdta.getValue("phdr")
        val phdrCount = (phdrSz / 38) - 1
        val presets = ArrayList<Sf2Preset>(max(0, phdrCount))
        val pcmBytes = pcm.size.toLong() * 2L

        for (p in 0 until phdrCount) {
            val o = phdrOff + p * 38
            val oNext = phdrOff + (p + 1) * 38
            val name = cstr(o, 20).ifEmpty { "Preset $p" }
            val presetNum = bb.getShort(o + 20).toInt() and 0xFFFF
            val bankNum = bb.getShort(o + 22).toInt() and 0xFFFF
            val bStart = bb.getShort(o + 24).toInt() and 0xFFFF
            val bEnd = if (p + 1 < phdrCount) bb.getShort(oNext + 24).toInt() and 0xFFFF else pbags.size

            val finalZones = ArrayList<Sf2Zone>()
            var pGlobal = emptyMap<Int, Int>()
            var pGlobalKey = 0..127
            var pGlobalVel = 0..127

            for (b in bStart until bEnd) {
                val gs = pbags.getOrNull(b) ?: 0
                val ge = pbags.getOrNull(b + 1) ?: pgenTotal
                val pMap = pGlobal.toMutableMap()
                var pk = pGlobalKey
                var pv = pGlobalVel
                var instId: Int? = null

                for ((oper, u16, i16) in readGens(pgenOff, pgenTotal, gs, ge)) {
                    when (oper) {
                        41 -> instId = u16
                        43 -> pk = (u16 and 0xFF)..((u16 ushr 8) and 0xFF)
                        44 -> pv = (u16 and 0xFF)..((u16 ushr 8) and 0xFF)
                        else -> pMap[oper] = i16
                    }
                }

                if (b == bStart && instId == null) {
                    pGlobal = pMap
                    pGlobalKey = pk
                    pGlobalVel = pv
                } else if (instId != null && instId in insts.indices) {
                    for (iz in insts[instId].zones) {
                        val keyLo = max(pk.first, iz.keyRange.first)
                        val keyHi = min(pk.last, iz.keyRange.last)
                        val velLo = max(pv.first, iz.velRange.first)
                        val velHi = min(pv.last, iz.velRange.last)
                        if (keyLo > keyHi || velLo > velHi) continue
                        val sh = shdrs[iz.sampleId]
                        if ((sh.sampleType and 0x8000) != 0) continue

                        val ig = iz.gens
                        fun sumGen(op: Int, def: Int = 0) = (ig[op] ?: def) + (pMap[op] ?: 0)
                        val startOff = (ig[0] ?: 0) + (ig[4] ?: 0) * 32768
                        val endOff = (ig[1] ?: 0) + (ig[12] ?: 0) * 32768
                        val lsOff = (ig[2] ?: 0) + (ig[45] ?: 0) * 32768
                        val leOff = (ig[3] ?: 0) + (ig[50] ?: 0) * 32768

                        val sStart = (sh.start + startOff).coerceIn(0, totalSamples)
                        val sEnd = (sh.end + endOff).coerceIn(sStart, totalSamples)
                        if (sEnd - sStart <= 64) continue

                        val lStart = (sh.startLoop + lsOff).coerceIn(sStart, sEnd)
                        val lEnd = (sh.endLoop + leOff).coerceIn(lStart, sEnd)
                        val sampleMode = ig[54] ?: 0
                        val hasLoop = (sampleMode == 1 || sampleMode == 3) && lEnd > lStart + 16
                        val rootOverride = ig[58]
                        val rootKey = if (rootOverride != null && rootOverride in 0..127) {
                            rootOverride
                        } else if (sh.originalPitch == 255) 60 else sh.originalPitch.coerceIn(0, 127)

                        val fcCents = sumGen(8, 13500)
                        val fcHz = DspMath.clamp((8.176 * 2.0.pow(fcCents / 1200.0)).toFloat(), 100f, 19000f)
                        val panVal = DspMath.clamp(sumGen(17, 0) / 500f, -1f, 1f)
                        val sustainCb = (ig[37] ?: 0) + (pMap[37] ?: 0)
                        val sustainLin = DspMath.clamp(1f - (sustainCb / 1000f), 0.1f, 1f)

                        finalZones.add(
                            Sf2Zone(
                                sampleId = iz.sampleId,
                                samples = pcm,
                                sampleRate = sh.sampleRate,
                                start = sStart,
                                end = sEnd,
                                loopStart = lStart,
                                loopEnd = lEnd,
                                hasLoop = hasLoop,
                                keyLo = keyLo,
                                keyHi = keyHi,
                                velLo = velLo,
                                velHi = velHi,
                                rootKey = rootKey,
                                coarseTune = sumGen(51, 0),
                                fineTune = sumGen(52, 0) + sh.correction,
                                scaleTuning = ig[56] ?: 100,
                                attackSec = tcToSec((ig[34] ?: -12000) + (pMap[34] ?: 0), 0.008f),
                                decaySec = tcToSec((ig[36] ?: -3600) + (pMap[36] ?: 0), 0.35f),
                                sustainLevel = sustainLin,
                                releaseSec = tcToSec((ig[38] ?: -2400) + (pMap[38] ?: 0), 0.35f),
                                filterFc = fcHz,
                                pan = panVal
                            )
                        )
                    }
                }
            }

            if (finalZones.isNotEmpty()) {
                presets.add(
                    Sf2Preset(
                        bank = bankNum,
                        preset = presetNum,
                        name = name,
                        sourceName = infoName,
                        isBuiltin = false,
                        zones = finalZones,
                        sampleByteSize = pcmBytes
                    )
                )
            }
        }

        if (presets.isEmpty()) throw IllegalArgumentException("لم يتم العثور على بريستات قابلة للتشغيل في الملف")
        presets.sortWith(compareBy({ it.bank }, { it.preset }))
        return presets
    }
}

/**
 * Enforces a strict 64 MB memory budget on loaded SoundFont PCM pools using LRU bank eviction.
 */
class Sf2BankManager(
    private val maxBudgetBytes: Long = 64L * 1024L * 1024L
) {
    private val builtinPresets = Sf2Parser.createBuiltinPresets()
    private val loadedBanks = LinkedHashMap<String, List<Sf2Preset>>(8, 0.75f, true)
    private val bankBytes = HashMap<String, Long>()

    @Synchronized
    fun getAllPresets(): List<Sf2Preset> {
        val out = ArrayList<Sf2Preset>(builtinPresets.size + 64)
        out.addAll(builtinPresets)
        loadedBanks.values.forEach { out.addAll(it) }
        return out
    }

    @Synchronized
    fun addBank(bankKey: String, presets: List<Sf2Preset>): Boolean {
        if (loadedBanks.containsKey(bankKey)) return false
        val sizeBytes = presets.firstOrNull()?.sampleByteSize ?: 0L
        // Evict least-recently-used banks if exceeding 64 MB budget
        var currentBytes = totalLoadedBytes()
        val iterator = loadedBanks.entries.iterator()
        while (currentBytes + sizeBytes > maxBudgetBytes && iterator.hasNext()) {
            val victim = iterator.next()
            currentBytes -= (bankBytes[victim.key] ?: 0L)
            bankBytes.remove(victim.key)
            iterator.remove()
        }
        loadedBanks[bankKey] = presets
        bankBytes[bankKey] = sizeBytes
        return true
    }

    @Synchronized
    fun touchBank(preset: Sf2Preset) {
        if (!preset.isBuiltin) {
            loadedBanks[preset.sourceName]
        }
    }

    @Synchronized
    fun totalLoadedBytes(): Long = bankBytes.values.sum()
}
