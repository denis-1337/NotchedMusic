package de.notchedmusic.watch.model

import kotlinx.serialization.Serializable
import kotlin.math.pow

/**
 * Alle Filterarten, die die Phone-App anbietet – die Uhr rechnet sie exakt mit denselben Grenzen.
 *
 * [OFF] ist ein vollwertiger Zustand: Das Band bleibt sichtbar und editierbar, wird aber nicht
 * gerechnet. [LOW_CUT] (Hochpass) und [HIGH_CUT] (Tiefpass) ignorieren `gainDb`, der Wert wird
 * trotzdem gespeichert, damit ein Typwechsel nichts verliert.
 *
 * [TMNMT] ist der Kombinationssfilter für TMNMT: ein minimalphasiger Butterworth-Bandstopp
 * 4. Ordnung aus zwei kaskadierten Biquads. Er rechnet auf der Uhr **identisch** zur Phone-App
 * (siehe `dsp/Bandstop4`) und benutzt ausschließlich `bandwidthOctaves` – kein Q, kein Gain.
 */
@Serializable
enum class FilterType {
  OFF,
  NOTCH,
  PEAKING,
  LOW_SHELF,
  HIGH_SHELF,
  LOW_CUT,
  HIGH_CUT,
  TMNMT,
}

/**
 * Ein einzelnes Filterband eines Presets.
 *
 * `q` ist die Güte, nicht die Bandbreite: `bandbreite = frequencyHz / q`. Kleines Q heißt breit
 * und flach, großes Q schmal und steil. `gainDb` wirkt nur bei [FilterType.PEAKING],
 * [FilterType.LOW_SHELF] und [FilterType.HIGH_SHELF].
 *
 * `bandwidthOctaves` ist die einzige Breite für [FilterType.TMNMT]: die −3-dB-Grenzen liegen bei
 * `frequencyHz · 2^(-bw/2)` und `frequencyHz · 2^(+bw/2)`.
 *
 * `enabled = false` entspricht klanglich [FilterType.OFF]; das Band bleibt aber erhalten.
 */
@Serializable
data class FilterBand(
  val type: FilterType = FilterType.OFF,
  val frequencyHz: Double = 1_000.0,
  val q: Double = 1.0,
  val gainDb: Double = 0.0,
  val enabled: Boolean = true,
  val bandwidthOctaves: Double = DEFAULT_BANDWIDTH_OCTAVES,
) {

  val usesGain: Boolean
    get() = type == FilterType.PEAKING || type == FilterType.LOW_SHELF || type == FilterType.HIGH_SHELF

  /** Nur [FilterType.TMNMT] rechnet mit `bandwidthOctaves` statt mit `q`. */
  val usesBandwidth: Boolean
    get() = type == FilterType.TMNMT

  /** Untere −3-dB-Grenze des TMNMT-Bandstopps. */
  val lowerEdgeHz: Double
    get() = frequencyHz * 2.0.pow(-bandwidthOctaves / 2.0)

  /** Obere −3-dB-Grenze des TMNMT-Bandstopps. */
  val upperEdgeHz: Double
    get() = frequencyHz * 2.0.pow(bandwidthOctaves / 2.0)

  val effectiveType: FilterType
    get() = if (enabled) type else FilterType.OFF

  companion object {
    /** Standardbreite des TMNMT-Bandstopps in Oktaven – wie auf dem Phone. */
    const val DEFAULT_BANDWIDTH_OCTAVES = 0.5
  }
}
