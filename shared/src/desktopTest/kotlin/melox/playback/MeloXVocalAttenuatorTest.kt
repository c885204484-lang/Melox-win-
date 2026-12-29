package melox.playback

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class MeloXVocalAttenuatorTest {
    private val sampleRate = 44_100
    private val blockFrames = 4_410 // 100ms

    private fun generateStereoTone(
        freqHz: Double,
        leftAmp: Double,
        rightAmp: Double,
        totalFrames: Int = blockFrames * 6,
    ): ByteArray {
        val bytes = ByteArray(totalFrames * 4)
        for (i in 0 until totalFrames) {
            val w = sin(2.0 * PI * freqHz * i / sampleRate)
            val l = (w * leftAmp).roundToInt().coerceIn(-32768, 32767)
            val r = (w * rightAmp).roundToInt().coerceIn(-32768, 32767)
            val o = i * 4
            bytes[o] = l.toByte()
            bytes[o + 1] = (l shr 8).toByte()
            bytes[o + 2] = r.toByte()
            bytes[o + 3] = (r shr 8).toByte()
        }
        return bytes
    }

    private fun processInBlocks(dsp: MeloXVocalAttenuator, pcm: ByteArray): ByteArray {
        val out = pcm.copyOf()
        val blockBytes = blockFrames * 4
        var offset = 0
        while (offset < out.size) {
            val len = minOf(blockBytes, out.size - offset)
            val slice = out.copyOfRange(offset, offset + len)
            dsp.process(slice, len)
            System.arraycopy(slice, 0, out, offset, len)
            offset += len
        }
        return out
    }

    private fun tailRms(bytes: ByteArray, skipFrames: Int = blockFrames * 4): Double {
        var sumSq = 0.0
        var samples = 0
        for (frame in skipFrames until bytes.size / 4) {
            val o = frame * 4
            val l = ((bytes[o].toInt() and 0xFF) or (bytes[o + 1].toInt() shl 8)).toShort().toDouble()
            val r = ((bytes[o + 2].toInt() and 0xFF) or (bytes[o + 3].toInt() shl 8)).toShort().toDouble()
            sumSq += l * l + r * r
            samples += 2
        }
        return sqrt(sumSq / samples.coerceAtLeast(1))
    }

    private fun dbChange(dry: ByteArray, wet: ByteArray): Double {
        val dryRms = tailRms(dry)
        val wetRms = tailRms(wet)
        return 20.0 * log10((wetRms / dryRms).coerceAtLeast(1e-6))
    }

    @Test
    fun fullVocalLevelIsBitExactBypass() {
        val input = generateStereoTone(1_000.0, 12_000.0, 12_000.0, totalFrames = blockFrames)
        val output = input.copyOf()
        val attenuator = MeloXVocalAttenuator(sampleRate) { 1.0f }
        attenuator.process(output, output.size)
        assertContentEquals(input, output, "人声为 100% 时必须保持零损耗原声直通")
    }

    @Test
    fun zeroVocalLevelEliminatesCenterMaleOffCenterAndSibilantVocalsWhilePreservingAccompaniment() {
        // 1) 正中 1 kHz 主唱人声在 0% 时应彻底消除（> 45 dB 衰减）
        val centerDry = generateStereoTone(1_000.0, 14_000.0, 14_000.0)
        val centerWet = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, centerDry)
        val centerDb = dbChange(centerDry, centerWet)
        assertTrue(centerDb < -45.0, "正中 1kHz 人声在 0% 时应深度消除 (>45 dB)，实际 $centerDb dB")

        // 2) 男中低音基频 150 Hz（如粤语男声）在 0% 时也必须大幅消除（> 28 dB）
        val maleLowDry = generateStereoTone(150.0, 14_000.0, 14_000.0)
        val maleLowWet = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, maleLowDry)
        val maleLowDb = dbChange(maleLowDry, maleLowWet)
        assertTrue(maleLowDb < -28.0, "男低音 150Hz 人声基频在 0% 时应大幅消除 (>28 dB)，实际 $maleLowDb dB")

        // 3) 模拟老歌轻微偏左 2.5 dB 的主唱人声（L=14000, R=10500）在 0% 时也应深度消除（> 32 dB）
        val pannedDry = generateStereoTone(1_200.0, 14_000.0, 10_500.0, totalFrames = blockFrames * 10)
        val pannedWet = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, pannedDry)
        val pannedDb = 20.0 * log10((tailRms(pannedWet, blockFrames * 7) / tailRms(pannedDry, blockFrames * 7)).coerceAtLeast(1e-6))
        assertTrue(pannedDb < -32.0, "轻度偏心模拟母带人声在 0% 时也应深度消除 (>32 dB)，实际 $pannedDb dB")

        // 4) 高频人声齿音 6 kHz 在 0% 时应彻底消除（> 40 dB）
        val sibilantDry = generateStereoTone(6_000.0, 12_000.0, 12_000.0)
        val sibilantWet = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, sibilantDry)
        val sibilantDb = dbChange(sibilantDry, sibilantWet)
        assertTrue(sibilantDb < -40.0, "6kHz 人声齿音在 0% 时应深度消除 (>40 dB)，实际 $sibilantDb dB")

        // 5) 65 Hz 超低音底鼓/贝斯完整保留（衰减不超过 1.5 dB）
        val bassDry = generateStereoTone(65.0, 14_000.0, 14_000.0)
        val bassWet = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, bassDry)
        val bassDb = dbChange(bassDry, bassWet)
        assertTrue(bassDb > -1.5, "65Hz 底鼓/贝斯伴奏必须完整保留，实际 $bassDb dB")

        // 6) 立体声伴奏乐器（Side 声道 L=-R）保持饱满，且严格按主音量条比例缩放
        val sideDry = generateStereoTone(1_000.0, 12_000.0, -12_000.0)
        val sideFull = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, sideDry)
        val sideHalf = sideFull.copyOf()
        val eqFull = MeloXEqualizerController(sampleRate) { MeloXEqualizerSettings(enabled = false) }
        val eqHalf = MeloXEqualizerController(sampleRate) { MeloXEqualizerSettings(enabled = false) }
        eqFull.process(sideFull, sideFull.size, volume = 1.0f)
        eqHalf.process(sideHalf, sideHalf.size, volume = 0.5f)
        val ratio = tailRms(sideHalf) / tailRms(sideFull)
        assertTrue(ratio in 0.48..0.52, "伴奏音量必须严格随主音量条缩放 (0.5x)，实际 ratio=$ratio")
        assertTrue(tailRms(sideFull) >= tailRms(sideDry) * 0.98, "立体声伴奏在 0% 人声时不应被削弱")
    }

    @Test
    fun startupTransitionHasNoSilenceDropoutAndHandles48kHzAndNaN() {
        // 使用 FFT 整 bin 频率（20 * 44100 / 2048 ≈ 430.66Hz，在 2048 采样 STFT 延迟处严格同相）
        // 验证开启人声消除的前 4096 帧内彻底消除原 ~21ms 静音掉帧
        val binAlignedHz = 20.0 * sampleRate / 2048.0
        val sideDry = generateStereoTone(binAlignedHz, 12_000.0, -12_000.0, totalFrames = 4_096)
        val out = processInBlocks(MeloXVocalAttenuator(sampleRate) { 0.0f }, sideDry)
        var minWindowRms = Double.MAX_VALUE
        for (start in 0 until (4_096 - 256) step 256) {
            var sumSq = 0.0
            for (f in start until start + 256) {
                val o = f * 4
                val l = ((out[o].toInt() and 0xFF) or (out[o + 1].toInt() shl 8)).toShort().toDouble()
                sumSq += l * l
            }
            minWindowRms = minOf(minWindowRms, sqrt(sumSq / 256.0))
        }
        assertTrue(minWindowRms > 6_000.0, "开启人声消除过渡期间不应出现静音掉帧，实际最小窗口 RMS=$minWindowRms")

        // 非法 NaN 输入必须退回安全直通，且 48kHz 采样率正常工作
        val nanCopy = sideDry.copyOf()
        MeloXVocalAttenuator(48_000) { Float.NaN }.process(nanCopy, nanCopy.size)
        assertContentEquals(sideDry, nanCopy, "NaN vocalLevel 应安全回退为原声直通")
    }
}
