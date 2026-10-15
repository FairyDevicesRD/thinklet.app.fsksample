package ai.fd.droid.app.fsksample.fsk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * code を FSK 変調した PCM を生成する。
 *
 * code は受信側に送る 1 バイトの値 (0〜255)。UART フレーム (スタートビット 1 + データ 8 ビット +
 * ストップビット 1、データは下位ビットから) にして、[FskConfig.frameRepeatCount] 回繰り返す。
 */
class FskSignalGenerator(private val config: FskConfig = FskConfig()) {

    /**
     * [code] を FSK 変調した PCM を生成する。
     *
     * 戻り値は 16bit 符号付きリトルエンディアン・モノラル・サンプリング周波数 [FskConfig.sampleRate]
     * の PCM。先頭に [FskConfig.preCarrierMillis] のキャリアがあり、その後に UART フレームが
     * [FskConfig.frameRepeatCount] 回続く。
     *
     * [code] は 0〜255 で、範囲外の場合は [IllegalArgumentException] を投げる。
     */
    fun generate(code: Int): ByteArray {
        require(code in 0..255) { "code must be 0..255 (was $code)" }
        val samplesPerBit = config.sampleRate / config.baudRate
        val preCarrierSamples = config.sampleRate * config.preCarrierMillis / 1000
        val dataSamples = UART_FRAME_BITS * config.frameRepeatCount * samplesPerBit
        val totalSamples = preCarrierSamples + dataSamples

        val buf = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        var phase = 0.0

        fun pushSamples(freq: Double, count: Int) {
            val inc = 2.0 * PI * freq / config.sampleRate
            repeat(count) {
                buf.putShort((sin(phase) * Short.MAX_VALUE).roundToInt().toShort())
                phase += inc
            }
            phase %= 2.0 * PI
        }

        pushSamples(config.highFrequencyHz, preCarrierSamples)
        repeat(config.frameRepeatCount) {
            // UART: start(0) + 8 data bits LSB first + stop(1)
            var bitPattern = code shl 1 or STOP_BIT
            repeat(UART_FRAME_BITS) {
                val freq = if ((bitPattern and 1) != 0) config.highFrequencyHz else config.lowFrequencyHz
                pushSamples(freq, samplesPerBit)
                bitPattern = bitPattern ushr 1
            }
        }
        check(!buf.hasRemaining()) { "generated ${buf.position()} of ${buf.capacity()} bytes" }

        return buf.array()
    }

    private companion object {
        /** UART フレームのデータビット数。 */
        const val DATA_BITS = 8

        /** UART フレームのビット数。スタートビット 1 + データ [DATA_BITS] + ストップビット 1。 */
        const val UART_FRAME_BITS = 1 + DATA_BITS + 1

        /** `bitPattern` のストップビット (最後のビット) を立てるための値。 */
        const val STOP_BIT = 1 shl (UART_FRAME_BITS - 1)
    }
}
