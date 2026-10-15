package ai.fd.droid.app.fsksample.fsk

/**
 * FSK 信号のパラメータ。既定値は README の「送信フォーマット」の値。
 *
 * [baudRate]・[highFrequencyHz]・[lowFrequencyHz]・[frameRepeatCount] は、受信側と一致させる
 * 必要がある。[sampleRate] と [preCarrierMillis] は一致させる必要はないが、[preCarrierMillis] は
 * 受信側が安定するのに足りる長さが必要。各プロパティの条件を満たさない値を渡すと
 * [IllegalArgumentException] を投げる。
 *
 * @property sampleRate PCM のサンプリング周波数 (Hz)。正の値で、[baudRate] で割り切れる必要がある。
 *   割り切れないと 1 ビットあたりのサンプル数が切り捨てられ、実際のボーレートがずれる。
 * @property baudRate ボーレート (bps)。正の値。
 * @property highFrequencyHz ビット 1 のトーンの周波数 (Hz)。ストップビットとキャリアもこの周波数。
 *   [lowFrequencyHz] と異なる値で、[sampleRate] の半分 (ナイキスト周波数) 未満である必要がある。
 * @property lowFrequencyHz ビット 0 のトーンの周波数 (Hz)。スタートビットもこの周波数。
 *   [sampleRate] の半分 (ナイキスト周波数) 未満である必要がある。
 * @property frameRepeatCount 1 つの code につき、UART フレームを連続で送る回数。1 以上。
 *   受信側の多数決の単位と一致させる必要がある。
 * @property preCarrierMillis データ前のキャリアの長さ (ms)。0 以上。受信側の復調器がデータ開始前に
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
