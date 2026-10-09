package ai.fd.droid.app.fsksample.fsk

/**
 * FSK 信号のパラメータ。既定値は README の「送信フォーマット」の値。
 *
 * [baudRate]・[highFrequencyHz]・[lowFrequencyHz]・[frameRepeatCount] は、受信側と一致させる
 * 必要がある。[sampleRate] と [preCarrierMillis] は一致させる必要はないが、[preCarrierMillis] は
 * 受信側が安定するのに足りる長さが必要。
 *
 * @property sampleRate PCM のサンプリング周波数 (Hz)。[baudRate] で割り切れる必要がある。
 *   割り切れないと1ビットあたりのサンプル数が切り捨てられ、実際のボーレートがずれるため。
 * @property baudRate ボーレート (bps)。
 * @property highFrequencyHz ビット1のトーンの周波数 (Hz)。ストップビットとキャリアもこの周波数。
 * @property lowFrequencyHz ビット0のトーンの周波数 (Hz)。スタートビットもこの周波数。
 * @property frameRepeatCount 1つのcodeにつき、UARTフレームを連続で送る回数。受信側の多数決の
 *   単位と一致させる必要がある。
 * @property preCarrierMillis データ前のキャリアの長さ (ms)。受信側の復調器がデータ開始前に
 *   安定するための区間。
 */
data class FskConfig(
    val sampleRate: Int = 44_100,
    val baudRate: Int = 1_225,
    val highFrequencyHz: Double = 7_350.0,
    val lowFrequencyHz: Double = 4_900.0,
    val frameRepeatCount: Int = 5,
    val preCarrierMillis: Int = 40,
) {
    init {
        require(sampleRate > 0 && baudRate > 0) { "sampleRate and baudRate must be positive" }
        require(sampleRate % baudRate == 0) {
            "sampleRate ($sampleRate) must be a multiple of baudRate ($baudRate)"
        }
        require(highFrequencyHz != lowFrequencyHz) { "high and low tones must differ" }
        require(highFrequencyHz < sampleRate / 2.0 && lowFrequencyHz < sampleRate / 2.0) {
            "tones must be below the Nyquist frequency (${sampleRate / 2.0} Hz)"
        }
        require(frameRepeatCount >= 1) { "frameRepeatCount must be at least 1" }
        require(preCarrierMillis >= 0) { "preCarrierMillis must not be negative" }
    }
}
