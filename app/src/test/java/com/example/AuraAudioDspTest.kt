package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.audio.core.LockFreeCommandQueue
import com.example.audio.core.StereoFloatRingBuffer
import com.example.audio.core.Wav24Exporter
import com.example.audio.engine.EngineId
import com.example.audio.engine.EngineParamsState
import com.example.audio.engine.FxRackDsp
import com.example.audio.engine.MusicalScales
import com.example.audio.engine.VoicePool
import com.example.audio.engine.WavetableExtractor
import com.example.audio.sf2.Sf2BankManager
import com.example.audio.sf2.Sf2Parser
import com.example.audio.sf2.Sf2Preset
import com.example.audio.sf2.Sf2Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuraAudioDspTest {

    @Test
    fun `lock free command queue preserves FIFO order and never blocks when full`() {
        val queue = LockFreeCommandQueue(8)
        for (i in 0 until 8) {
            assertTrue("Push $i should succeed", queue.push(LockFreeCommandQueue.Op.NOTE_ON, arg1 = i, val1 = 60f + i))
        }
        assertFalse("9th push on capacity-8 queue must drop gracefully", queue.push(LockFreeCommandQueue.Op.NOTE_ON, arg1 = 99))

        val drained = mutableListOf<Int>()
        queue.drain(16) { _, i1, _, _, _, _ -> drained.add(i1) }
        assertEquals((0..7).toList(), drained)
    }

    @Test
    fun `stereo float ring buffer roundtrips stereo blocks accurately`() {
        val rb = StereoFloatRingBuffer(16)
        val inL = floatArrayOf(0.1f, -0.2f, 0.5f, -0.8f)
        val inR = floatArrayOf(-0.1f, 0.2f, -0.5f, 0.8f)
        rb.writeBlock(inL, inR, 4)

        val outL = FloatArray(4)
        val outR = FloatArray(4)
        val read = rb.readBlock(outL, outR, 4)
        assertEquals(4, read)
        for (i in 0 until 4) {
            assertEquals(inL[i], outL[i], 1e-6f)
            assertEquals(inR[i], outR[i], 1e-6f)
        }
    }

    @Test
    fun `sf2 bank manager enforces strict memory budget via LRU eviction`() {
        val manager = Sf2BankManager(maxBudgetBytes = 1024L)
        fun fakeBank(name: String, bytes: Long): List<Sf2Preset> {
            val z = Sf2Zone(0, ShortArray(32), 48000, 0, 32, 0, 32, false)
            return listOf(Sf2Preset(0, 0, name, name, false, listOf(z), sampleByteSize = bytes))
        }

        assertTrue(manager.addBank("bankA", fakeBank("bankA", 600L)))
        assertTrue(manager.addBank("bankB", fakeBank("bankB", 400L)))
        assertEquals(1000L, manager.totalLoadedBytes())

        // Adding 500L exceeds 1024L -> bankA (LRU) should be evicted
        assertTrue(manager.addBank("bankC", fakeBank("bankC", 500L)))
        assertTrue("Loaded bytes must stay <= 1024L", manager.totalLoadedBytes() <= 1024L)
        val names = manager.getAllPresets().map { it.sourceName }
        assertFalse("bankA should have been evicted", names.contains("bankA"))
        assertTrue("bankC should be present", names.contains("bankC"))
    }

    @Test
    fun `voice pool handles 24-voice stealing and renders finite audio across engines`() {
        val sr = 48000
        val pool = VoicePool(maxVoices = 24)
        val params = EngineParamsState()
        val builtinPresets = Sf2Parser.createBuiltinPresets(sr)
        assertTrue(builtinPresets.size >= 4)

        val engines = listOf(
            EngineId.MPE_POLY,
            EngineId.SF2,
            EngineId.AURA_FM,
            EngineId.FM6,
            EngineId.DRONE,
            EngineId.AMBIENT,
            EngineId.WAVETABLE
        )

        // Trigger 30 notes to force smart voice stealing above 24-voice cap
        for (i in 0 until 30) {
            val eng = engines[i % engines.size]
            pool.noteOn(eng, 48f + (i % 24), 0.85f, i % 16, params, sr, builtinPresets.first(), null)
        }
        assertTrue("Active voices capped at 24", pool.activeCount() <= 24)
        assertTrue("Voice stealing should be recorded", pool.stealCount > 0L)

        val bufL = FloatArray(256)
        val bufR = FloatArray(256)
        pool.renderVoices(bufL, bufR, 256, sr, params)

        var peak = 0f
        for (i in 0 until 256) {
            assertFalse("Left sample $i must not be NaN", bufL[i].isNaN())
            assertFalse("Right sample $i must not be NaN", bufR[i].isNaN())
            peak = maxOf(peak, abs(bufL[i]), abs(bufR[i]))
        }
        assertTrue("Rendered audio should be non-silent", peak > 0.001f)

        pool.panic()
        assertEquals(0, pool.activeCount())
    }

    @Test
    fun `fx rack processes stereo buffer with limiter protection`() {
        val sr = 48000
        val fx = FxRackDsp(sr).apply {
            gateEnabled = true
            compEnabled = true
            tapeEnabled = true
            reverbEnabled = true
            masterLevel = 0.9f
        }
        val n = 512
        val bufL = FloatArray(n) { i -> sin(2.0 * PI * 220.0 * i / sr).toFloat() * 0.9f }
        val bufR = FloatArray(n) { i -> sin(2.0 * PI * 220.0 * i / sr).toFloat() * 0.9f }

        fx.processBlock(bufL, bufR, n, sr, bpm = 120f)

        for (i in 0 until n) {
            assertFalse(bufL[i].isNaN())
            assertFalse(bufR[i].isNaN())
            assertTrue("Limiter keeps left <= 1.0", abs(bufL[i]) <= 1.0f)
            assertTrue("Limiter keeps right <= 1.0", abs(bufR[i]) <= 1.0f)
        }
    }

    @Test
    fun `wavetable extractor detects synthetic pitch and generates valid frames`() {
        val sr = 44100
        val freq = 220.0
        val len = sr / 2
        val samples = FloatArray(len) { i ->
            (0.7 * sin(2.0 * PI * freq * i / sr) + 0.3 * sin(2.0 * PI * 2.0 * freq * i / sr)).toFloat()
        }

        val result = WavetableExtractor.extract(samples, sr, frameSize = 128)
        assertTrue("Pitch detection should be close to 220 Hz (got ${result.detectedPitchHz})", abs(result.detectedPitchHz - 220f) < 15f)
        assertTrue(result.frames.isNotEmpty())
        assertEquals(128, result.frames.first().size)
        assertTrue(result.waveformPreview.isNotEmpty())
    }

    @Test
    fun `wav decoder decodes valid 16-bit PCM WAV bytes`() {
        val sr = 44100
        val frames = 100
        val dataBytes = frames * 2
        val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataBytes)
        bb.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1)
        bb.putShort(1)
        bb.putInt(sr)
        bb.putInt(sr * 2)
        bb.putShort(2)
        bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataBytes)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sr) * 16384.0).toInt().toShort()
            bb.putShort(s)
        }

        val decoded = Wav24Exporter.decodeWavMono(bb.array())
        assertEquals(sr, decoded.sampleRate)
        assertEquals(frames, decoded.samples.size)
        assertTrue(decoded.samples.maxOf { abs(it) } > 0.4f)
    }

    @Test
    fun `maqam formatting renders quarter tones and HTML AudioWorklet asset is bundled`() {
        val rastThird = MusicalScales.formatMidi(63.5f)
        assertTrue(rastThird.isQuarterTone)
        assertTrue(rastThird.western.contains("½♭"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("AURA Studio", context.getString(R.string.app_name))

        val html = context.assets.open("web/aura_multi_worklet.html").bufferedReader().use { it.readText() }
        assertTrue("Bundled HTML must use AudioWorkletProcessor", html.contains("AudioWorkletProcessor"))
        assertTrue("Bundled HTML must use Int16Array for SF2", html.contains("Int16Array"))
        assertTrue("Bundled HTML must support 200ms sync compensation", html.contains("in_sync_comp"))
        assertTrue("Bundled HTML must wire SF2 piano pads, SF2 B, Wavetable loader, and Android bridge",
            html.contains("renderSf2Pads") && html.contains("in_sf2_b") && html.contains("in_wt_file") && html.contains("AndroidAuraBridge")
        )
        assertTrue("Bundled HTML must request interactive low latency without forcing 48k software resampling",
            html.contains("latencyHint: 'interactive'") && !html.contains("sampleRate: 48000")
        )

        val workletJs = context.assets.open("web/aura-worklet.js").bufferedReader().use { it.readText() }
        assertTrue("Bundled worklet JS must register aura-bus-processor", workletJs.contains("aura-bus-processor"))
    }

    @Test
    fun `sf2 parser skips near-end short zones without IllegalArgumentException`() {
        fun chunk(id: String, body: ByteArray): ByteArray {
            val out = ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            out.put(id.toByteArray(Charsets.US_ASCII))
            out.putInt(body.size)
            out.put(body)
            return out.array()
        }
        fun listChunk(type: String, inner: ByteArray): ByteArray {
            val bb = ByteBuffer.allocate(4 + inner.size).order(ByteOrder.LITTLE_ENDIAN)
            bb.put(type.toByteArray(Charsets.US_ASCII))
            bb.put(inner)
            return chunk("LIST", bb.array())
        }
        val infoList = listChunk("INFO", chunk("INAM", "BoundaryTest\u0000\u0000".toByteArray(Charsets.US_ASCII)))
        // smpl with 256 int16 samples (512 bytes)
        val sdtaList = listChunk("sdta", chunk("smpl", ByteArray(512)))

        val phdrBb = ByteBuffer.allocate(38 * 2).order(ByteOrder.LITTLE_ENDIAN)
        phdrBb.put("Boundary\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))
        phdrBb.putShort(0); phdrBb.putShort(0); phdrBb.putShort(0) // preset, bank, bagIdx
        phdrBb.position(38)
        phdrBb.put("EOP\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))
        phdrBb.position(38 + 24); phdrBb.putShort(1)

        val pbagBb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        pbagBb.putShort(0); pbagBb.putShort(0)
        pbagBb.putShort(1); pbagBb.putShort(0)

        val pgenBb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        pgenBb.putShort(41); pgenBb.putShort(0) // instrument = 0

        val instBb = ByteBuffer.allocate(22 * 2).order(ByteOrder.LITTLE_ENDIAN)
        instBb.put("Inst\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))
        instBb.putShort(0)
        instBb.position(22); instBb.put("EOI\u0000".toByteArray(Charsets.US_ASCII).copyOf(20)); instBb.putShort(2)

        val ibagBb = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        ibagBb.putShort(0); ibagBb.putShort(0) // zone 0 -> igen 0
        ibagBb.putShort(1); ibagBb.putShort(0) // zone 1 -> igen 1
        ibagBb.putShort(2); ibagBb.putShort(0) // terminator

        val igenBb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        igenBb.putShort(53); igenBb.putShort(0) // sampleID = 0 (valid 0..256)
        igenBb.putShort(53); igenBb.putShort(1) // sampleID = 1 (short near-end 240..256)

        val shdrBb = ByteBuffer.allocate(46 * 3).order(ByteOrder.LITTLE_ENDIAN)
        shdrBb.put("Valid\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))
        shdrBb.putInt(0); shdrBb.putInt(256); shdrBb.putInt(0); shdrBb.putInt(256)
        shdrBb.putInt(44100); shdrBb.put(60); shdrBb.put(0); shdrBb.putShort(0); shdrBb.putShort(1)
        shdrBb.position(46)
        shdrBb.put("Short\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))
        shdrBb.putInt(240); shdrBb.putInt(256); shdrBb.putInt(240); shdrBb.putInt(256)
        shdrBb.putInt(44100); shdrBb.put(60); shdrBb.put(0); shdrBb.putShort(0); shdrBb.putShort(1)
        shdrBb.position(92)
        shdrBb.put("EOS\u0000".toByteArray(Charsets.US_ASCII).copyOf(20))

        val pdtaInner = chunk("phdr", phdrBb.array()) +
            chunk("pbag", pbagBb.array()) +
            chunk("pgen", pgenBb.array()) +
            chunk("inst", instBb.array()) +
            chunk("ibag", ibagBb.array()) +
            chunk("igen", igenBb.array()) +
            chunk("shdr", shdrBb.array())
        val pdtaList = listChunk("pdta", pdtaInner)

        val riffInner = "sfbk".toByteArray(Charsets.US_ASCII) + infoList + sdtaList + pdtaList
        val sf2Bytes = chunk("RIFF", riffInner)

        val parsed = Sf2Parser.parse(sf2Bytes, "boundary.sf2")
        assertEquals(1, parsed.size)
        assertEquals("Only the valid 256-sample zone should load", 1, parsed.first().zones.size)
    }

    @Test
    fun `latency profile targets sub-8ms slices and 200ms sync compensation delays visual step`() {
        val sr = 48000
        assertEquals(128, com.example.audio.engine.LatencyProfile.ULTRA_LOW.maxSliceFrames)
        assertTrue((128f / sr) * 1000f < 4f)

        val drumBrain = com.example.audio.engine.DrumAndBrainEngine().apply {
            bpm = 120f
            steps = 16
            drumPlaying = true
            syncCompensationMs = 200f
        }
        val pool = VoicePool(24)
        val params = EngineParamsState()
        val outL = FloatArray(128)
        val outR = FloatArray(128)

        // Advance 120 blocks (~320ms at 48kHz, 120 BPM = 125ms/step) -> audio triggers steps 0 & 1,
        // while 200ms compensation aligns UI playhead at 320 - 200 = 120ms (step 0)
        for (b in 0 until 120) {
            drumBrain.processSequencersAndBlock(outL, outR, 128, sr, pool, params, null, null)
        }
        assertTrue("Audio clock should advance to step >= 1", drumBrain.currentDrumStep >= 1)
        assertTrue("200ms compensation keeps UI step behind audio clock", drumBrain.uiDrumStep < drumBrain.currentDrumStep)
    }

    @Test
    fun `device file explorer filters by query and extension and scans nested dirs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = java.io.File(context.cacheDir, "search_test_root").apply {
            deleteRecursively()
            mkdirs()
        }
        val nested = java.io.File(tempRoot, "sub/deep").apply { mkdirs() }
        val htmlFile = java.io.File(nested, "aura_multi_worklet_v4.html").apply { writeText("<html></html>") }
        val sf2File = java.io.File(tempRoot, "Arabic_Oud.sf2").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        assertTrue(
            com.example.data.DeviceFileExplorer.matchesSearchFilter(
                htmlFile.name,
                "sub/deep",
                "worklet",
                com.example.data.FileSearchFilter.HTML
            )
        )
        assertFalse(
            com.example.data.DeviceFileExplorer.matchesSearchFilter(
                sf2File.name,
                "search_test_root",
                "worklet",
                com.example.data.FileSearchFilter.SF2
            )
        )

        val result = com.example.data.DeviceFileExplorer.searchAllSources(
            context = context,
            sessionTreeUris = emptySet(),
            query = "aura_multi_worklet",
            filter = com.example.data.FileSearchFilter.HTML
        )
        assertTrue("Should find nested HTML in app cache", result.entries.any { it.name == "aura_multi_worklet_v4.html" })
        tempRoot.deleteRecursively()
    }

    @Test
    fun `new mpe waveforms pluck fold and supersaw render finite non-silent stereo audio`() {
        val sr = 48000
        val pool = VoicePool(maxVoices = 8)
        val params = EngineParamsState()
        val outL = FloatArray(256)
        val outR = FloatArray(256)

        for (wave in listOf(4, 5, 6)) {
            pool.panic()
            params.mpeWaveform = wave
            outL.fill(0f)
            outR.fill(0f)
            pool.noteOn(EngineId.MPE_POLY, 60f, 0.9f, 2, params, sr, null, null)
            pool.renderVoices(outL, outR, 256, sr, params)
            pool.renderVoices(outL, outR, 256, sr, params)

            var peak = 0f
            for (i in 0 until 256) {
                assertFalse("Wave $wave L NaN", outL[i].isNaN() || outL[i].isInfinite())
                assertFalse("Wave $wave R NaN", outR[i].isNaN() || outR[i].isInfinite())
                peak = maxOf(peak, abs(outL[i]), abs(outR[i]))
            }
            assertTrue("Wave $wave should produce audible output (peak=$peak)", peak > 0.005f)
        }
    }

    @Test
    fun `all 5 wavetable bank presets generate valid normalized frames and previews`() {
        val bank = com.example.audio.engine.WavetableBank()
        for (preset in com.example.audio.engine.WavetableBankPreset.entries) {
            bank.loadPreset(preset)
            assertEquals(preset, bank.currentPreset)
            assertEquals(16, bank.frames.size)
            assertEquals(128, bank.frames.first().size)
            val preview = bank.previewWaveform(0.5f)
            assertEquals(128, preview.size)
            var peak = 0f
            for (s in preview) {
                assertFalse("Preset $preset preview NaN", s.isNaN() || s.isInfinite())
                peak = maxOf(peak, abs(s))
            }
            assertTrue("Preset $preset preview should be audible", peak > 0.2f)
        }
    }

    @Test
    fun `fx rack chorus drive and crush process finite bounded audio`() {
        val sr = 48000
        val fx = FxRackDsp(sr).apply {
            chorusEnabled = true
            chorusMix = 0.6f
            chorusRateHz = 1.2f
            driveEnabled = true
            driveAmount = 3.5f
            crushEnabled = true
            crushAmount = 0.55f
            tapeEnabled = false
            reverbEnabled = false
            masterLevel = 0.95f
        }
        val n = 512
        val bufL = FloatArray(n) { i -> sin(2.0 * PI * 330.0 * i / sr).toFloat() * 0.85f }
        val bufR = FloatArray(n) { i -> sin(2.0 * PI * 330.0 * i / sr).toFloat() * 0.85f }
        fx.processBlock(bufL, bufR, n, sr, bpm = 120f)

        var peak = 0f
        for (i in 0 until n) {
            assertFalse("L NaN at $i", bufL[i].isNaN() || bufL[i].isInfinite())
            assertFalse("R NaN at $i", bufR[i].isNaN() || bufR[i].isInfinite())
            assertTrue("L bounded", abs(bufL[i]) <= 1.0f)
            assertTrue("R bounded", abs(bufR[i]) <= 1.0f)
            peak = maxOf(peak, abs(bufL[i]), abs(bufR[i]))
        }
        assertTrue("Processed signal should be non-silent", peak > 0.05f)
    }

    @Test
    fun `drum pattern generator creates non-empty grooves for every style`() {
        val engine = com.example.audio.engine.DrumAndBrainEngine().apply { steps = 16 }
        for (style in com.example.audio.engine.DrumPatternStyle.entries) {
            engine.generateDrumPattern(style)
            var activeHits = 0
            for (v in 0 until com.example.audio.engine.DrumAndBrainEngine.NUM_DRUM_VOICES) {
                for (s in 0 until engine.steps) {
                    if (engine.drumPattern[v][s]) activeHits++
                }
            }
            assertTrue("Style $style should place at least 8 hits (got $activeHits)", activeHits >= 8)
        }
    }

    @Test
    fun `all 5 kronos engines render finite non-silent stereo audio`() {
        val sr = 48000
        val pool = VoicePool(maxVoices = 12)
        val params = EngineParamsState()
        val outL = FloatArray(256)
        val outR = FloatArray(256)

        val kronosEngines = listOf(
            EngineId.MOD7,
            EngineId.AL1,
            EngineId.STR1,
            EngineId.CX3,
            EngineId.EP1
        )
        for (eng in kronosEngines) {
            pool.panic()
            outL.fill(0f)
            outR.fill(0f)
            pool.noteOn(eng, 60f, 0.9f, 2, params, sr, null, null)
            pool.renderVoices(outL, outR, 256, sr, params)
            pool.renderVoices(outL, outR, 256, sr, params)

            var peak = 0f
            for (i in 0 until 256) {
                assertFalse("$eng L NaN/Inf", outL[i].isNaN() || outL[i].isInfinite())
                assertFalse("$eng R NaN/Inf", outR[i].isNaN() || outR[i].isInfinite())
                peak = maxOf(peak, abs(outL[i]), abs(outR[i]))
            }
            assertTrue("$eng should produce audible audio (peak=$peak)", peak > 0.005f)
        }
    }

    @Test
    fun `modulation matrix drives kronos engines alongside sf2 and wavetable`() {
        val sr = 48000
        val drumBrain = com.example.audio.engine.DrumAndBrainEngine()
        val pool = VoicePool(maxVoices = 8)
        val params = EngineParamsState().apply {
            al1Cutoff = 2000f
            mod7Index = 1.8f
            ep1Tine = 0.55f
        }
        val initialAl1 = params.al1Cutoff
        val initialMod7 = params.mod7Index
        val initialEp1 = params.ep1Tine

        // Connect LFO1 (src=0) to targets 1 (CUT/AL-1), 2 (RES/MOD-7), and 3 (AMP/EP-1) using Pulse/Sine
        drumBrain.matrixLinks[0][1] = 3 // Pulse -> starts at 1.0
        drumBrain.matrixLinks[0][2] = 3
        drumBrain.matrixLinks[0][3] = 3

        val outL = FloatArray(128)
        val outR = FloatArray(128)
        drumBrain.processSequencersAndBlock(outL, outR, 128, sr, pool, params, null, null)

        assertTrue("Matrix target 1 should modulate AL-1 cutoff", params.al1Cutoff != initialAl1)
        assertTrue("Matrix target 2 should modulate MOD-7 index", params.mod7Index != initialMod7)
        assertTrue("Matrix target 3 should modulate EP-1 tine", params.ep1Tine != initialEp1)
    }

    @Test
    fun `wav24 exporter fades start and end frames smoothly to prevent clicks`() = kotlinx.coroutines.runBlocking {
        val sr = 48000
        val ring = com.example.audio.core.StereoFloatRingBuffer(16384)
        val tmpFile = java.io.File.createTempFile("aura_declick_", ".wav")
        try {
            val exporter = Wav24Exporter(ring, this)
            assertTrue(exporter.start(tmpFile, sr, trimLeadMs = 0f))

            val frames = 4096
            val sigL = FloatArray(frames) { i -> kotlin.math.sin(2.0 * PI * 440.0 * i / sr).toFloat() * 0.7f + 0.1f }
            val sigR = FloatArray(frames) { i -> kotlin.math.cos(2.0 * PI * 440.0 * i / sr).toFloat() * 0.7f }
            ring.writeBlock(sigL, sigR, frames)
            kotlinx.coroutines.delay(50)

            val saved = exporter.stop()
            assertTrue("Exporter should return saved WAV file", saved != null)
            val decoded = Wav24Exporter.decodeWavMono(saved!!.readBytes())
            assertTrue("Decoded frames must be >= 2048", decoded.samples.size >= 2048)
            assertTrue("First sample must be faded near zero to prevent start click (${decoded.samples.first()})",
                abs(decoded.samples.first()) < 0.01f)
            assertTrue("Last sample must be faded near zero to prevent end click (${decoded.samples.last()})",
                abs(decoded.samples.last()) < 0.01f)
            val midPeak = decoded.samples.slice(1000 until 2000).maxOf { abs(it) }
            assertTrue("Middle audio must remain full level (midPeak=$midPeak)", midPeak > 0.35f)
        } finally {
            tmpFile.delete()
        }
    }
}
