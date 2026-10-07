package ai.fd.droid.app.fsksample.fsk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1バイトのcodeをUARTフレーム(start+8bit+stop=10bit)で5回繰り返したフレームの
 * FSK変調済みPCM(16bit mono)を生成する。
 */
object FskSignalGenerator {
    const val SAMPLE_RATE = 44100
    const val BAUD = 1225
    const val FREQ_HIGH = 7350.0
    const val FREQ_LOW = 4900.0

    /**
     * [code]をFSK変調したPCMを生成する。
     *
     * [code]は0〜255で、範囲外の場合は [IllegalArgumentException] を投げる。
     */
    fun generate(code: Int): ByteArray {
        require(code in 0..255) { "code must be 0..255 (was $code)" }
        val spb = SAMPLE_RATE / BAUD // 36 samples/bit
        val preCarrierSamples = SAMPLE_RATE * 40 / 1000 // 40ms
        val postCarrierSamples = SAMPLE_RATE * 5 / 1000 // 5ms
        val dataSamples = 10 * 5 * spb // 10bit(UART) x 5回
        val totalSamples = preCarrierSamples + dataSamples + postCarrierSamples

        val buf = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        var phase = 0.0

        fun pushSamples(freq: Double, count: Int) {
            val inc = 2.0 * PI * freq / SAMPLE_RATE
            repeat(count) {
                buf.putShort((sin(phase) * Short.MAX_VALUE).roundToInt().toShort())
                phase += inc
            }
            phase %= 2.0 * PI
        }

        pushSamples(FREQ_HIGH, preCarrierSamples)
        repeat(5) {
            // UART: start(0) + 8 data bits LSB first + stop(1)
            var bitPattern = code shl 1 or 0x200
            repeat(10) {
                pushSamples(if ((bitPattern and 1) != 0) FREQ_HIGH else FREQ_LOW, spb)
                bitPattern = bitPattern ushr 1
            }
        }
        pushSamples(FREQ_HIGH, postCarrierSamples)

        return buf.array()
    }
}
