package melox.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeloXSoundProfileTest {
    private val sampleRate = 44_100
    private val frames = 8_820 // 200ms

    private fun generateStereoTone(freqHz: Double, leftAmp: Double, rightAmp: Double): ByteArray {
        val bytes = ByteArray(frames * 4)
        for (i in 0 until frames) {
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

    private fun channelRms(bytes: ByteArray, channel: Int, skipFrames: Int = 2_205): Double {
        var sumSq = 0.0
        var count = 0
        for (frame in skipFrames until bytes.size / 4) {
            val o = frame * 4 + channel * 2
            val s = ((bytes[o].toInt() and 0xFF) or (bytes[o + 1].toInt() shl 8)).toShort().toDouble()
            sumSq += s * s
            count++
        }
        return sqrt(sumSq / count.coerceAtLeast(1))
    }

    private fun maxAbsSample(bytes: ByteArray): Int {
        var peak = 0
        for (i in 0 until bytes.size step 2) {
            val s = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort().toInt()
            peak = maxOf(peak, abs(s))
        }
        return peak
    }

    @Test
    fun offProfileIsBitExactBypass() {
        val input = generateStereoTone(1_000.0, 14_000.0, 10_000.0)
        val output = input.copyOf()
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.Off }.process(output, output.size)
        assertContentEquals(input, output, "关闭音效时必须为位级精确原声直通")
    }

    @Test
    fun headphonesProfileAppliesSubtleCrossfeedAndAirClarityWithoutClipping() {
        // 1) 硬左声道 400Hz 信号进入耳机交叉馈送后，右声道应获得自然轻微的低频交叉馈送
        val leftOnly = generateStereoTone(400.0, 14_000.0, 0.0)
        val hpOut = leftOnly.copyOf()
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.Headphones }.process(hpOut, hpOut.size)
        val rLeak = channelRms(hpOut, channel = 1)
        val lMain = channelRms(hpOut, channel = 0)
        val ratio = rLeak / lMain.coerceAtLeast(1.0)
        assertTrue(ratio in 0.14..0.38, "耳机模式应对对侧声道提供温和自然交叉馈送 (14%~38%)，实际 ratio=$ratio")

        // 2) 高频空气感（12kHz）相比低中频（220Hz）应有清晰解析提升
        val lowMid = generateStereoTone(220.0, 10_000.0, 10_000.0)
        val air = generateStereoTone(12_000.0, 10_000.0, 10_000.0)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.Headphones }.process(lowMid, lowMid.size)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.Headphones }.process(air, air.size)
        val tiltDb = 20.0 * log10(channelRms(air, 0) / channelRms(lowMid, 0))
        assertTrue(tiltDb > 1.5, "耳机模式高频解析应高于低中频，实际 tiltDb=$tiltDb dB")
    }

    @Test
    fun vivoBookHarmanSpeakerProfileProtectsSubBassCutsDeskResonanceAndWidensStereo() {
        // 1) 40Hz 超次低频被高通保护（并经虚拟低音转换为振膜可发声谐波），420Hz 桌面嗡嗡箱音相对 2.6kHz 人声清晰度明显下压
        val sub40 = generateStereoTone(40.0, 12_000.0, 12_000.0)
        val desk420 = generateStereoTone(420.0, 10_000.0, 10_000.0)
        val vocal2600 = generateStereoTone(2_600.0, 10_000.0, 10_000.0)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.LaptopSpeaker }.process(sub40, sub40.size)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.LaptopSpeaker }.process(desk420, desk420.size)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.LaptopSpeaker }.process(vocal2600, vocal2600.size)
        val clarityOverDeskDb = 20.0 * log10(channelRms(vocal2600, 0) / channelRms(desk420, 0))
        assertTrue(clarityOverDeskDb > 4.0, "VivoBook外放模式应削减420Hz桌面箱音并突出2.6kHz人声清晰度 (>4 dB)，实际 $clarityOverDeskDb dB")

        // 2) 中高频立体声 Side 分量应展宽以补偿 15 寸笔记本扬声器间距
        val side1500Dry = generateStereoTone(1_500.0, 10_000.0, -10_000.0)
        val side1500Wet = side1500Dry.copyOf()
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.LaptopSpeaker }.process(side1500Wet, side1500Wet.size)
        assertTrue(
            channelRms(side1500Wet, 0) > channelRms(side1500Dry, 0) * 1.10,
            "VivoBook外放模式应适度展宽中高频立体声声场",
        )

        // 3) 大动态满幅输入下软限幅防破音（不会产生硬削波溢出）
        val hot = generateStereoTone(2_600.0, 31_000.0, 31_000.0)
        MeloXSoundProfileProcessor(sampleRate) { MeloXSoundProfile.LaptopSpeaker }.process(hot, hot.size)
        assertTrue(maxAbsSample(hot) <= 32_767, "软限幅必须防止扬声器破音溢出")
    }

    @Test
    fun soundProfileStatePersistsSelection() {
        val previous = MeloXSoundProfileState.activeProfile
        try {
            MeloXSoundProfileState.select(MeloXSoundProfile.LaptopSpeaker, persist = true)
            MeloXSoundProfileState.initialize()
            assertEquals(MeloXSoundProfile.LaptopSpeaker, MeloXSoundProfileState.activeProfile)
            MeloXSoundProfileState.select(MeloXSoundProfile.Headphones, persist = true)
            MeloXSoundProfileState.initialize()
            assertEquals(MeloXSoundProfile.Headphones, MeloXSoundProfileState.activeProfile)
        } finally {
            MeloXSoundProfileState.select(previous, persist = true)
        }
    }

    @Test
    fun lowSampleRateBoundaryAndLiveProfileMorphStayFiniteAndResetClearsInMemoryState() {
        // 16,001 Hz 曾因 8.5kHz highShelf 超过奈奎斯特频率导致 IIR 发散，现在必须安全钳位输出有限值
        val lowRateInput = generateStereoTone(440.0, 10_000.0, 10_000.0)
        val lowRateOut = lowRateInput.copyOf()
        MeloXSoundProfileProcessor(16_001) { MeloXSoundProfile.LaptopSpeaker }.process(lowRateOut, lowRateOut.size)
        assertTrue(maxAbsSample(lowRateOut) in 100..32_767, "低采样率边界必须保持滤波稳定不发散")

        // 运行中切换档位 20ms 交叉淡化（Off -> Headphones -> LaptopSpeaker -> Off）
        var mode = MeloXSoundProfile.Off
        val processor = MeloXSoundProfileProcessor(sampleRate) { mode }
        for (next in listOf(MeloXSoundProfile.Headphones, MeloXSoundProfile.LaptopSpeaker, MeloXSoundProfile.Off)) {
            mode = next
            val block = generateStereoTone(1_000.0, 12_000.0, 10_000.0)
            processor.process(block, block.size)
            assertTrue(maxAbsSample(block) in 1_000..32_767)
        }
        processor.release()

        // MeloXPlaybackModePreferences.reset() 必须同步重置内存中的音效档位
        val prev = MeloXSoundProfileState.activeProfile
        try {
            MeloXSoundProfileState.select(MeloXSoundProfile.LaptopSpeaker, persist = true)
            MeloXPlaybackModePreferences.reset()
            assertEquals(MeloXSoundProfile.Off, MeloXSoundProfileState.activeProfile)
        } finally {
            MeloXSoundProfileState.select(prev, persist = true)
        }
    }
}
