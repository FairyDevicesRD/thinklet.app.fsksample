package ai.fd.droid.app.fsksample.fsk

/**
 * FSK 信号の物理層パラメータ。
 *
 * ここにある値は送信側の都合で決めた定数ではなく、**受信側(復調器)と一致していなければ復調できない
 * プロトコル仕様**として扱う。README の「受信側リファレンス > 設定値」の表と対応する。
 *
 * 受信側と一致させる必要があるのは [baudRate]・[highFrequencyHz]・[lowFrequencyHz]・[frameRepeatCount]。
 * [sampleRate]・[preCarrierMillis]・[postCarrierMillis] は送信側だけで決められるが、キャリア長は
 * 受信側の復調器が安定し、最後のビットを読み終えるのに足りる長さが必要。
 *
 * 条件を満たさない値を渡すと [IllegalArgumentException] を投げる。
 * 既定値は参考実装の Arduino 受信機(SoftModem)と一致する。
 *
 * @property sampleRate PCM のサンプリング周波数 (Hz)。正の値で、[baudRate] で割り切れる必要がある。
 *   1 ビットを整数個のサンプルで表すためで、割り切れないと実効ボーレートが黙ってずれる。
 * @property baudRate ボーレート (bps)。正の値。
 * @property highFrequencyHz ビット 1 のトーンの周波数 (Hz)。ストップビットと前後のキャリアもこの周波数。
 *   [lowFrequencyHz] と異なり、[sampleRate] の半分 (ナイキスト周波数) 未満である必要がある。
 * @property lowFrequencyHz ビット 0 のトーンの周波数 (Hz)。スタートビットもこの周波数。
 *   [sampleRate] の半分 (ナイキスト周波数) 未満である必要がある。
 * @property frameRepeatCount 1 つの code につき UART フレームを連続で送る回数。1 以上。
 *   受信側はこの個数を 1 組として多数決を取る (既定の 5 回なら 3 回以上一致した値を採用) ため、
 *   受信側の投票ウィンドウ長と必ず一致させる。
 * @property preCarrierMillis データ前のキャリアの長さ (ms)。0 以上。受信側の復調器がデータ開始前に
 *   安定するための区間。
 * @property postCarrierMillis データ後のキャリアの長さ (ms)。0 以上。復調器のフィルタ遅延があっても、
 *   受信側が最後のストップビットをサンプリングし終えるまで HIGH トーンを維持するための余白。
 */
data class FskConfig(
    val sampleRate: Int = 44_100,
    val baudRate: Int = 1_225,
    val highFrequencyHz: Double = 7_350.0,
    val lowFrequencyHz: Double = 4_900.0,
    val frameRepeatCount: Int = 5,
    val preCarrierMillis: Int = 40,
    val postCarrierMillis: Int = 5,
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
        require(postCarrierMillis >= 0) { "postCarrierMillis must not be negative" }
    }

    /** 1 ビットあたりのサンプル数。既定値では 44100 / 1225 = 36。 */
    val samplesPerBit: Int
        get() = sampleRate / baudRate
}
