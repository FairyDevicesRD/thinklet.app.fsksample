package ai.fd.droid.app.fsksample.fsk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1バイトのcodeをUARTフレーム(start+8bit+stop=10bit)で繰り返したフレームの
 * FSK変調済みPCM(16bit mono)を生成する。
 */
class FskSignalGenerator(private val config: FskConfig = FskConfig()) {

    /**
     * [code]をFSK変調したPCMを生成する。
     *
     * [code]は0〜255で、範囲外の場合は [IllegalArgumentException] を投げる。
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
        // UARTフレームの構成。start 1 + data 8 + stop 1。
        const val DATA_BITS = 8
        const val UART_FRAME_BITS = 1 + DATA_BITS + 1

        // bitPattern でストップビットを立てる位置(最後のビット)。
        const val STOP_BIT = 1 shl (UART_FRAME_BITS - 1)
    }
}
