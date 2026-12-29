package melox.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import melox.platform.getPreferences
import melox.player.MeloXPcmMix

/**
 * 场景化声学音效模式：
 * - [Off]：原声直通（无额外声学渲染）
 * - [Headphones]：耳机沉浸空间（自然交叉馈送 + 深沉低频弹性 + 通透高解析）
 * - [LaptopSpeaker]：笔记本外放增强（针对 ASUS VivoBook 15 OLED · Harman Kardon 下置双扬声器定制调校）
 */
enum class MeloXSoundProfile(val storageKey: String) {
    Off("off"),
    Headphones("headphones"),
    LaptopSpeaker("laptop_speaker");

    companion object {
        fun fromStorageKey(key: String?): MeloXSoundProfile =
            entries.firstOrNull { it.storageKey == key } ?: Off
    }
}

/**
 * 全局音效模式状态与持久化管理（与播放模式偏好同库存储，重启自动恢复）。
 */
object MeloXSoundProfileState {
    private const val PREFS_NAME = "melox_playback_modes"
    private const val KEY_SOUND_PROFILE = "sound_profile"

    @Volatile
    var activeProfile: MeloXSoundProfile = MeloXSoundProfile.Off
        private set

    private val _current = MutableStateFlow(MeloXSoundProfile.Off)
    val current: StateFlow<MeloXSoundProfile> = _current.asStateFlow()

    fun initialize() {
        val saved = runCatching {
            MeloXSoundProfile.fromStorageKey(getPreferences(PREFS_NAME).getString(KEY_SOUND_PROFILE, null))
        }.getOrDefault(MeloXSoundProfile.Off)
        activeProfile = saved
        _current.value = saved
    }

    fun select(profile: MeloXSoundProfile, persist: Boolean = true) {
        activeProfile = profile
        _current.value = profile
        if (persist) {
            runCatching { getPreferences(PREFS_NAME).putString(KEY_SOUND_PROFILE, profile.storageKey) }
        }
    }
}

/**
 * 实时立体声 S16LE 场景音效 DSP 处理器。
 * 串联在人声消除之后、主音量/EQ 之前，支持 20ms 无缝交叉淡化切换，零爆音、防削波。
 */
class MeloXSoundProfileProcessor(
    private val sampleRate: Int = 44_100,
    private val profileProvider: () -> MeloXSoundProfile = { MeloXSoundProfileState.activeProfile },
) {
    private var currentProfile: MeloXSoundProfile = profileProvider()
    private var currentChain: Chain = createChain(currentProfile)
    private var previousChain: Chain? = null
    private var morphFrames = 0
    private val morphLength = (sampleRate / 50).coerceAtLeast(1) // 20ms 平滑过渡

    init {
        require(sampleRate > 16_000)
    }

    fun process(bytes: ByteArray, count: Int) {
        require(count >= 0 && count <= bytes.size && count % 4 == 0)
        val requested = profileProvider()
        if (requested != currentProfile) {
            previousChain = currentChain
            currentChain = createChain(requested)
            morphFrames = morphLength
            currentProfile = requested
        }
        if (currentProfile == MeloXSoundProfile.Off && morphFrames == 0) return

        val frames = count / 4
        val active = currentChain
        val outgoing = previousChain
        for (frame in 0 until frames) {
            val offset = frame * 4
            val inL = MeloXPcmMix.sample(bytes, offset) / 32768.0
            val inR = MeloXPcmMix.sample(bytes, offset + 2) / 32768.0

            active.processSample(inL, inR)
            var outL = active.outL
            var outR = active.outR

            if (morphFrames > 0 && outgoing != null) {
                outgoing.processSample(inL, inR)
                val fraction = 1.0 - morphFrames.toDouble() / morphLength
                outL = outgoing.outL * (1.0 - fraction) + outL * fraction
                outR = outgoing.outR * (1.0 - fraction) + outR * fraction
                if (--morphFrames == 0) previousChain = null
            }

            val intL = (softLimit(outL) * 32767.0).roundToInt().coerceIn(-32768, 32767)
            val intR = (softLimit(outR) * 32767.0).roundToInt().coerceIn(-32768, 32767)
            bytes[offset] = intL.toByte()
            bytes[offset + 1] = (intL shr 8).toByte()
            bytes[offset + 2] = intR.toByte()
            bytes[offset + 3] = (intR shr 8).toByte()
        }
    }

    fun release() {
        currentProfile = MeloXSoundProfile.Off
        currentChain = BypassChain()
        previousChain = null
        morphFrames = 0
    }

    private fun createChain(profile: MeloXSoundProfile): Chain = when (profile) {
        MeloXSoundProfile.Off -> BypassChain()
        MeloXSoundProfile.Headphones -> HeadphonesChain(sampleRate)
        MeloXSoundProfile.LaptopSpeaker -> VivoBookHarmanSpeakerChain(sampleRate)
    }

    private interface Chain {
        val outL: Double
        val outR: Double
        fun processSample(l: Double, r: Double)
    }

    private class BypassChain : Chain {
        override var outL: Double = 0.0
        override var outR: Double = 0.0
        override fun processSample(l: Double, r: Double) {
            outL = l
            outR = r
        }
    }

    /**
     * 耳机沉浸空间调校（Linkwitz-Bauer 互补交叉馈送 + 频响精调）：
     * - 温和交叉馈送（0.25ms 延迟 + 700Hz 低通对侧微馈送），缓解入耳/头戴“头中效应”；
     * - 针对交叉馈送在 700Hz 以下居中叠加的自然低频抬升做了互补均衡：
     *   45Hz 次低频弹性 +1.8 dB、220Hz 去浑浊防闷 -1.8 dB、2.8kHz 人声质感 +1.6 dB、6.8kHz 空气感高搁架 +2.6 dB。
     */
    private class HeadphonesChain(sampleRate: Int) : Chain {
        override var outL: Double = 0.0
        override var outR: Double = 0.0

        private val delaySamples = (sampleRate * 0.00025).roundToInt().coerceIn(4, 32)
        private val delayBufL = DoubleArray(delaySamples)
        private val delayBufR = DoubleArray(delaySamples)
        private var delayIdx = 0
        private val lpAlpha = 1.0 - exp(-2.0 * PI * 700.0 / sampleRate)
        private var crossLpL = 0.0
        private var crossLpR = 0.0

        private val subBass = StereoBiquad.peak(45.0, +1.8, 0.80, sampleRate)
        private val lowMidClean = StereoBiquad.peak(220.0, -1.8, 1.05, sampleRate)
        private val vocalWarmth = StereoBiquad.peak(2_800.0, +1.6, 0.90, sampleRate)
        private val airShelf = StereoBiquad.highShelf(6_800.0, +2.6, 0.65, sampleRate)

        override fun processSample(l: Double, r: Double) {
            // 1) 自然耳机交叉馈送（保持声像定位同时消除生硬的完全隔离感）
            val delayedL = delayBufL[delayIdx]
            val delayedR = delayBufR[delayIdx]
            delayBufL[delayIdx] = l
            delayBufR[delayIdx] = r
            delayIdx = (delayIdx + 1) % delaySamples

            crossLpL += (delayedL - crossLpL) * lpAlpha
            crossLpR += (delayedR - crossLpR) * lpAlpha

            var xL = l * 0.88 + crossLpR * 0.22
            var xR = r * 0.88 + crossLpL * 0.22

            // 2) 耳机频响精调 + 前置余量防削波
            xL *= 0.82
            xR *= 0.82

            xL = subBass.filter(xL, 0); xR = subBass.filter(xR, 1)
            xL = lowMidClean.filter(xL, 0); xR = lowMidClean.filter(xR, 1)
            xL = vocalWarmth.filter(xL, 0); xR = vocalWarmth.filter(xR, 1)
            xL = airShelf.filter(xL, 0); xR = airShelf.filter(xR, 1)

            outL = xL
            outR = xR
        }
    }

    /**
     * ASUS VivoBook 15 OLED（Harman Kardon 底部双扬声器）专属外放调校：
     * - 85Hz 二阶高通切除轻薄本振膜无法有效发声的亚低频，避免破音与震键盘；
     * - 心理声学虚拟谐波低音：提取 42~115Hz 低音并合成温暖二次谐波（100~240Hz），让微型喇叭听出厚实鼓点；
     * - 145Hz 低频补偿 +2.8 dB、420Hz 去除桌面反射嗡嗡箱音 -2.4 dB、2.6kHz 人声穿透 +2.6 dB、8.5kHz 桌面高频漫反射补偿 +3.2 dB；
     * - 250Hz 以上中高频立体声展宽（+24% Side），拓宽 15 寸笔记本喇叭间距较窄导致的声场局限。
     */
    private class VivoBookHarmanSpeakerChain(sampleRate: Int) : Chain {
        override var outL: Double = 0.0
        override var outR: Double = 0.0

        private val subProtectHp = StereoBiquad.highPass(85.0, 0.7071, sampleRate)
        private val bassExtractLp = MonoBiquad.lowPass(115.0, 0.7071, sampleRate)
        private val bassExtractHp = MonoBiquad.highPass(42.0, 0.7071, sampleRate)
        private val harmonicBpHp = MonoBiquad.highPass(105.0, 0.7071, sampleRate)
        private val harmonicBpLp = MonoBiquad.lowPass(260.0, 0.7071, sampleRate)

        private val upperBassPunch = StereoBiquad.peak(145.0, +2.8, 1.10, sampleRate)
        private val deskResonanceCut = StereoBiquad.peak(420.0, -2.4, 1.40, sampleRate)
        private val vocalClarity = StereoBiquad.peak(2_600.0, +2.6, 1.00, sampleRate)
        private val trebleProjection = StereoBiquad.highShelf(8_500.0, +3.2, 0.70, sampleRate)
        private val sideWideHp = MonoBiquad.highPass(250.0, 0.7071, sampleRate)

        override fun processSample(l: Double, r: Double) {
            // 1) 从原始信号提取 42~115Hz 真低音，通过平滑偶次谐波整形生成 105~260Hz 虚拟低音
            val mono = 0.5 * (l + r)
            val sub = bassExtractHp.filter(bassExtractLp.filter(mono))
            // 温和偶次谐波发生器（产生温暖二次谐波，去除直流分量后经带通提纯）
            val harmonicRaw = (sub * sub) / (abs(sub) + 0.14)
            val virtualBass = harmonicBpLp.filter(harmonicBpHp.filter(harmonicRaw)) * 0.34

            // 2) 高通保护小口径振膜，再叠加心理声学虚拟低音
            var xL = subProtectHp.filter(l, 0) + virtualBass
            var xR = subProtectHp.filter(r, 1) + virtualBass

            // 3) 针对 VivoBook 15 OLED 底部双扬声器 + 桌面反射曲线进行精细均衡
            xL = upperBassPunch.filter(xL, 0); xR = upperBassPunch.filter(xR, 1)
            xL = deskResonanceCut.filter(xL, 0); xR = deskResonanceCut.filter(xR, 1)
            xL = vocalClarity.filter(xL, 0); xR = vocalClarity.filter(xR, 1)
            xL = trebleProjection.filter(xL, 0); xR = trebleProjection.filter(xR, 1)

            // 4) 仅对 250Hz 以上中高频做自然声场展宽，拉开窄机身双喇叭立体声宽度
            val mid = 0.5 * (xL + xR)
            val side = 0.5 * (xL - xR)
            val sideHi = sideWideHp.filter(side)
            val widenedSide = side + sideHi * 0.24

            // 5) 适度外放响度补偿（配合后级软限幅防止大动态破音）
            outL = (mid + widenedSide) * 0.94
            outR = (mid - widenedSide) * 0.94
        }
    }

    private class StereoBiquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private val z1 = DoubleArray(2)
        private val z2 = DoubleArray(2)

        fun filter(input: Double, channel: Int): Double {
            val out = input * b0 + z1[channel]
            z1[channel] = input * b1 - out * a1 + z2[channel]
            z2[channel] = input * b2 - out * a2
            return out
        }

        companion object {
            private fun safeHz(hz: Double, rate: Int): Double = hz.coerceIn(20.0, rate * 0.45)

            fun peak(hz: Double, db: Double, q: Double, rate: Int): StereoBiquad {
                val a = 10.0.pow(db / 40.0)
                val w = 2.0 * PI * safeHz(hz, rate) / rate
                val alpha = sin(w) / (2.0 * q)
                val c = cos(w)
                val a0 = 1.0 + alpha / a
                return StereoBiquad(
                    b0 = (1.0 + alpha * a) / a0,
                    b1 = (-2.0 * c) / a0,
                    b2 = (1.0 - alpha * a) / a0,
                    a1 = (-2.0 * c) / a0,
                    a2 = (1.0 - alpha / a) / a0,
                )
            }

            fun highShelf(hz: Double, db: Double, slope: Double, rate: Int): StereoBiquad {
                val a = 10.0.pow(db / 40.0)
                val w = 2.0 * PI * safeHz(hz, rate) / rate
                val c = cos(w)
                val alpha = sin(w) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                val a0 = (a + 1.0) - (a - 1.0) * c + twoSqrtAAlpha
                return StereoBiquad(
                    b0 = a * ((a + 1.0) + (a - 1.0) * c + twoSqrtAAlpha) / a0,
                    b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * c) / a0,
                    b2 = a * ((a + 1.0) + (a - 1.0) * c - twoSqrtAAlpha) / a0,
                    a1 = 2.0 * ((a - 1.0) - (a + 1.0) * c) / a0,
                    a2 = ((a + 1.0) - (a - 1.0) * c - twoSqrtAAlpha) / a0,
                )
            }

            fun highPass(hz: Double, q: Double, rate: Int): StereoBiquad {
                val w = 2.0 * PI * safeHz(hz, rate) / rate
                val c = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                return StereoBiquad(
                    b0 = ((1.0 + c) * 0.5) / a0,
                    b1 = -(1.0 + c) / a0,
                    b2 = ((1.0 + c) * 0.5) / a0,
                    a1 = (-2.0 * c) / a0,
                    a2 = (1.0 - alpha) / a0,
                )
            }
        }
    }

    private class MonoBiquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun filter(input: Double): Double {
            val out = input * b0 + z1
            z1 = input * b1 - out * a1 + z2
            z2 = input * b2 - out * a2
            return out
        }

        companion object {
            private fun safeHz(hz: Double, rate: Int): Double = hz.coerceIn(20.0, rate * 0.45)

            fun lowPass(hz: Double, q: Double, rate: Int): MonoBiquad {
                val w = 2.0 * PI * safeHz(hz, rate) / rate
                val c = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                return MonoBiquad(
                    b0 = ((1.0 - c) * 0.5) / a0,
                    b1 = (1.0 - c) / a0,
                    b2 = ((1.0 - c) * 0.5) / a0,
                    a1 = (-2.0 * c) / a0,
                    a2 = (1.0 - alpha) / a0,
                )
            }

            fun highPass(hz: Double, q: Double, rate: Int): MonoBiquad {
                val w = 2.0 * PI * safeHz(hz, rate) / rate
                val c = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                return MonoBiquad(
                    b0 = ((1.0 + c) * 0.5) / a0,
                    b1 = -(1.0 + c) / a0,
                    b2 = ((1.0 + c) * 0.5) / a0,
                    a1 = (-2.0 * c) / a0,
                    a2 = (1.0 - alpha) / a0,
                )
            }
        }
    }

    companion object {
        /** 0.88 满幅度以内完全线性透明，高于 0.88 平滑软限幅至 0.99，彻底杜绝破音削波。 */
        private fun softLimit(x: Double): Double {
            val ax = abs(x)
            if (ax <= 0.88) return x
            val sign = if (x >= 0.0) 1.0 else -1.0
            return sign * (0.88 + 0.11 * tanh((ax - 0.88) / 0.11))
        }
    }
}
