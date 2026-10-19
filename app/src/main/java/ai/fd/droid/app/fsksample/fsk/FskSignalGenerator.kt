package ai.fd.droid.app.fsksample.fsk

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * code を FSK 変調した PCM を生成する。
 *
 * code は受信側に送る 1 バイトの値 ([CODE_RANGE])。
 *
 * ## 出力レイアウト (時間順)
 * 1. プリキャリア: HIGH トーンを [FskConfig.preCarrierMillis]
 * 2. UART フレーム × [FskConfig.frameRepeatCount]:
 *    各フレームはスタートビット (0) + データ 8 ビット (下位ビットから) + ストップビット (1) の 10 ビット
 * 3. ポストキャリア: HIGH トーンを [FskConfig.postCarrierMillis]
 *
 * 出力長は code によらず常に [sampleCount]。トーンの切り替わりで位相が連続するように生成する
 * (位相が飛ぶとクリックノイズになり、受信側のコンパレータが誤検出する)。
 *
 * このクラスは状態を持たず、どのスレッドからでも同時に呼べる。
 *
 * @param config 送受信で一致させる信号のパラメータ。
 */
class FskSignalGenerator(private val config: FskConfig = FskConfig()) {

    /** 1 回の送信に含まれる総サンプル数。AudioTrack に渡すフレーム数と等しい。 */
    val sampleCount: Int

    /** 1 回の送信の再生時間 (ms)。切り上げ。既定値では約 90 ms。 */
    val durationMillis: Long

    init {
        val dataSamples = UART_FRAME_BITS * config.frameRepeatCount * config.samplesPerBit
        sampleCount = millisToSamples(config.preCarrierMillis) +
            dataSamples +
            millisToSamples(config.postCarrierMillis)
        durationMillis = ceil(sampleCount * 1000.0 / config.sampleRate).toLong()
    }

    /**
     * [code] を FSK 変調した PCM を生成する。
     *
     * @param code 送信する値。[CODE_RANGE] の範囲内であること。
     * @return 16 bit 符号付き・モノラル・サンプリング周波数 [FskConfig.sampleRate] の PCM。長さは常に [sampleCount]。
     * @throws IllegalArgumentException [code] が [CODE_RANGE] の範囲外。
     */
    fun generate(code: Int): ShortArray {
        require(code in CODE_RANGE) { "code must be in $CODE_RANGE (was $code)" }

        val samples = ShortArray(sampleCount)
        var index = 0
        var phase = 0.0

        fun pushTone(frequencyHz: Double, count: Int) {
            val phaseStep = TWO_PI * frequencyHz / config.sampleRate
            repeat(count) {
                samples[index++] = (sin(phase) * AMPLITUDE).roundToInt().toShort()
                phase += phaseStep
            }
            // 次のトーンへ位相を引き継ぐ。巻き戻しは浮動小数の精度維持のためで、波形には影響しない
            phase %= TWO_PI
        }

        fun pushBit(bit: Boolean) {
            pushTone(if (bit) config.highFrequencyHz else config.lowFrequencyHz, config.samplesPerBit)
        }

        pushTone(config.highFrequencyHz, millisToSamples(config.preCarrierMillis))
        repeat(config.frameRepeatCount) {
            pushBit(UART_START_BIT)
            for (bitIndex in 0 until UART_DATA_BITS) {
                pushBit(((code shr bitIndex) and 1) == 1) // 下位ビットから
            }
            pushBit(UART_STOP_BIT)
        }
        pushTone(config.highFrequencyHz, millisToSamples(config.postCarrierMillis))

        check(index == sampleCount) { "generated $index samples, expected $sampleCount" }
        return samples
    }

    /** ミリ秒をサンプル数に変換する。端数は切り捨て (既定値では 5 ms = 220.5 → 220 サンプル)。 */
    private fun millisToSamples(millis: Int): Int = config.sampleRate * millis / 1000

    companion object {
        /** UART フレームのデータビット数。 */
        private const val UART_DATA_BITS = 8

        /** UART フレームのビット数。スタートビット 1 + データ [UART_DATA_BITS] + ストップビット 1。 */
        private const val UART_FRAME_BITS = 1 + UART_DATA_BITS + 1

        /** UART のスタートビットは 0 (LOW トーン)。 */
        private const val UART_START_BIT = false

        /** UART のストップビットは 1 (HIGH トーン)。 */
        private const val UART_STOP_BIT = true

        /** 出力振幅。イヤホンジャックの出力振幅が小さいため、クリッピングしない範囲で最大のフルスケールにする。 */
        private const val AMPLITUDE = Short.MAX_VALUE.toDouble()

        private const val TWO_PI = 2.0 * PI

        /** [generate] が受け付ける code の範囲。UART のデータ長が [UART_DATA_BITS] ビットなので 0〜255。 */
        val CODE_RANGE: IntRange = 0 until (1 shl UART_DATA_BITS)
    }
}
