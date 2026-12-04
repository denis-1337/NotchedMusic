package de.notchedmusic.watch.dsp

import de.notchedmusic.watch.model.FilterBand
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Koeffizienten einer Biquad-Stufe, `a0` auf 1 normiert – durchgehend 64-bit.
 *
 * Die Klasse existiert für die Nachprüfung im Test (Frequenzgang rechnen) und für die
 * Koeffizienten-Überblendung von [Bandstop4].
 */
data class BiquadCoefficients(
  val b0: Double,
  val b1: Double,
  val b2: Double,
  val a1: Double,
  val a2: Double,
)

/**
 * Minimalphasiger IIR-Butterworth-Bandstopp **4. Ordnung** (24 dB/Oktave, Konvention 6 dB pro Pol)
 * als **zwei kaskadierte Biquad-Stufen**, gerechnet in 64-bit (`Double`).
 *
 * Die Uhr rechnet denselben Filter wie die Phone-App, Zeile für Zeile gespiegelt – ein sync von
 * Presets braucht keine Umrechnung, sondern nur dasselbe Ergebnis.
 *
 * Der Filter ist der Kombinationssfilter für TMNMT: volle Auslöschung der Mittenfrequenz, sonst
 * ein durchgehender Durchlass. Er hat genau zwei Stellschrauben – Mittenfrequenz und Bandbreite in
 * Oktaven – und bewusst keinen Q-Regler.
 *
 * **Rechnung.** Aus Mittenfrequenz `fc` und Bandbreite `bw` (Oktaven) folgen die −3-dB-Grenzen
 * `flow = fc · 2^(-bw/2)` und `fhigh = fc · 2^(+bw/2)`; `fc` ist ihr geometrisches Mittel. Der
 * Entwurf läuft in vier Schritten:
 *
 * 1. **Analoges Prototyp.** Ein Butterworth-Tiefpass 2. Ordnung
 *    `H(s) = 1/(s² + √2·s + 1)` wird mit der Bandstopp-Transformation `s → β·s/(s² + 1)`
 *    (normiert, Mittenfrequenz 1) belegt. Das ergibt
 *    `H(σ) = (σ² + 1)² / (σ⁴ + √2·β·σ³ + (2 + β²)·σ² + √2·β·σ + 1)`
 *    – zwei doppelte Nullstellen bei der Mittenfrequenz, also **volle Dämpfung** dort, und
 *    `|H|² = U⁴/(U⁴ + β⁴)` mit `U = (ω² − 1)/ω`.
 * 2. **Zerlegung in zwei Stufen.** Der reziproke Nenner lässt exakt in
 *    `(σ² + p·σ + q)(σ² + r·σ + 1/q)` zerlegen: `q > 1` ist die reelle Lösung von
 *    `q + 1/q + a²·q/(q + 1)² = 2 + β²` mit `a = √2·β`, dazu `p = a·q/(q + 1)` und
 *    `r = a/(q + 1)`. Beide Stufen behalten die Nullstellen bei der Mittenfrequenz.
 * 3. **Bilineartransformation** jeder Stufe mit Vorverzerrung auf `fc`, damit die Mittenfrequenz
 *    exakt auf die digitale Frequenz trifft.
 * 4. **Bandbreite nachjustieren.** Die Bilineartransformation verzerrt die Frequenzachse, deshalb
 *    wird `β` numerisch (Bisektion) so eingestellt, dass die **digital** gemessene Dämpfung an
 *    `flow` und `fhigh` im Mittel exakt −3,01 dB beträgt. Ohne diese Korrektur würden die Grenzen
 *    bei hohen Mittenfrequenzen um bis zu mehrere dB daneben liegen.
 *
 * **Minimalphasig:** alle Pole liegen innerhalb des Einheitskreises, alle Nullstellen auf dem
 * Einheitskreis bei `fc` – es gibt keine Nullstelle außerhalb, die Phase ist damit die kürzest
 * mögliche zu diesem Amplitudengang.
 *
 * **Flankensteilheit:** Der Amplitudengang ist die vierte Potenz von `U`; die Dämpfung wächst um
 * 12 dB je Verdopplung von `U` (12 dB/Oktave am Notch), die Ordnung des Tiefpass-Prototyps – und
 * damit die klassische Angabe „24 dB/Oktave“ – kommt von den vier Polen.
 *
 * Koeffizientenwechsel werden wie bei [Biquad] über [SMOOTHING_SAMPLES] Samples überblendet. Die
 * Oberfläche darf Centerfrequenz und Bandbreite also bei laufender Musik verstellen.
 */
class Bandstop4 : FilterStage {

  private val first = Section()
  private val second = Section()

  private var rampRemaining = 0
  private var configured = false

  /** Baut den Filter neu auf und löscht den Zustand. */
  fun configure(sampleRateHz: Double, centerHz: Double, bandwidthOctaves: Double) {
    val coefficients = coefficients(sampleRateHz, centerHz, bandwidthOctaves)
    first.snapTo(coefficients[0])
    second.snapTo(coefficients[1])
    rampRemaining = 0
    reset()
    configured = true
  }

  override fun configure(sampleRateHz: Double, band: FilterBand) {
    configure(sampleRateHz, band.frequencyHz, band.bandwidthOctaves)
  }

  /** Wechselt weich auf neue Parameter, ohne den laufenden Zustand zu löschen. */
  fun retarget(sampleRateHz: Double, centerHz: Double, bandwidthOctaves: Double) {
    val coefficients = coefficients(sampleRateHz, centerHz, bandwidthOctaves)
    first.startTransition(coefficients[0])
    second.startTransition(coefficients[1])
    rampRemaining = SMOOTHING_SAMPLES
    configured = true
  }

  override fun retarget(sampleRateHz: Double, band: FilterBand) {
    retarget(sampleRateHz, band.frequencyHz, band.bandwidthOctaves)
  }

  /** Ein Abtastwert durch beide Stufen; Innenrechnung in 64-bit. */
  override fun process(x: Float): Float {
    if (!configured) return x
    stepRamp()
    var value = first.process(x.toDouble())
    value = second.process(value)
    return value.toFloat()
  }

  override fun reset() {
    first.reset()
    second.reset()
  }

  /** Der fertige Amplitudengang in dB – für Diagnose und Tests. */
  fun responseDb(frequencyHz: Double, sampleRateHz: Double): Double =
    responseDb(listOf(first.current(), second.current()), frequencyHz, sampleRateHz)

  private fun stepRamp() {
    if (rampRemaining <= 0) return
    if (rampRemaining == 1) {
      first.finishRamp()
      second.finishRamp()
      rampRemaining = 0
      return
    }
    first.stepRamp()
    second.stepRamp()
    rampRemaining--
  }

  /** Eine Biquad-Stufe mit 64-bit-Zustand in transponierter Direktform II. */
  private class Section {

    var b0 = 1.0; private set
    var b1 = 0.0; private set
    var b2 = 0.0; private set
    var a1 = 0.0; private set
    var a2 = 0.0; private set

    private var t0 = 1.0
    private var t1 = 0.0
    private var t2 = 0.0
    private var tA1 = 0.0
    private var tA2 = 0.0

    private var s0 = 0.0
    private var s1 = 0.0
    private var s2 = 0.0

    private var step0 = 0.0
    private var step1 = 0.0
    private var step2 = 0.0
    private var stepA1 = 0.0
    private var stepA2 = 0.0

    fun snapTo(c: BiquadCoefficients) {
      b0 = c.b0; b1 = c.b1; b2 = c.b2; a1 = c.a1; a2 = c.a2
      t0 = c.b0; t1 = c.b1; t2 = c.b2; tA1 = c.a1; tA2 = c.a2
      step0 = 0.0; step1 = 0.0; step2 = 0.0; stepA1 = 0.0; stepA2 = 0.0
    }

    fun startTransition(c: BiquadCoefficients) {
      t0 = c.b0; t1 = c.b1; t2 = c.b2; tA1 = c.a1; tA2 = c.a2
      step0 = (t0 - b0) / SMOOTHING_SAMPLES
      step1 = (t1 - b1) / SMOOTHING_SAMPLES
      step2 = (t2 - b2) / SMOOTHING_SAMPLES
      stepA1 = (tA1 - a1) / SMOOTHING_SAMPLES
      stepA2 = (tA2 - a2) / SMOOTHING_SAMPLES
    }

    fun stepRamp() {
      b0 += step0; b1 += step1; b2 += step2; a1 += stepA1; a2 += stepA2
    }

    fun finishRamp() {
      b0 = t0; b1 = t1; b2 = t2; a1 = tA1; a2 = tA2
    }

    fun current(): BiquadCoefficients = BiquadCoefficients(b0, b1, b2, a1, a2)

    fun process(x: Double): Double {
      val y = b0 * x + s1
      s1 = b1 * x - a1 * y + s2
      s2 = b2 * x - a2 * y
      return y
    }

    fun reset() {
      s1 = 0.0
      s2 = 0.0
    }
  }

  companion object {

    /** Dauer der Koeffizienten-Überblendung in Samples (bei 48 kHz ≈ 2,7 ms). */
    const val SMOOTHING_SAMPLES = 128

    /** Nennt die zwei Stufen, aus denen der Filter besteht – immer genau zwei. */
    const val STAGE_COUNT = 2

    /** Gewünschte Dämpfung an den Bandgrenzen in dB (−3,01 dB = halbe Leistung). */
    const val EDGE_ATTENUATION_DB = 3.010299956639812

    /**
     * Berechnet die zwei Biquad-Stufen für Mittenfrequenz und Bandbreite in Oktaven.
     *
     * Reine Funktion ohne Android-Anteil: dieselben Zahlen, die im Sample-Pfad sitzen, lassen sich
     * damit nachprüfen (siehe `Bandstop4Test`).
     */
    fun coefficients(
      sampleRateHz: Double,
      centerHz: Double,
      bandwidthOctaves: Double,
    ): List<BiquadCoefficients> {
      require(sampleRateHz > 0.0) { "Sample-Rate muss größer als 0 Hz sein, war $sampleRateHz Hz" }
      require(centerHz > 0.0) { "Mittenfrequenz muss größer als 0 Hz sein, war $centerHz Hz" }
      require(centerHz < sampleRateHz / 2.0) {
        "Mittenfrequenz $centerHz Hz liegt über der Nyquist-Grenze (${sampleRateHz / 2.0} Hz)"
      }
      require(bandwidthOctaves > 0.0) {
        "Bandbreite muss größer als 0 Oktaven sein, war $bandwidthOctaves"
      }
      val upperEdge = centerHz * 2.0.pow(bandwidthOctaves / 2.0)
      require(upperEdge < sampleRateHz / 2.0) {
        "Obere Bandgrenze $upperEdge Hz liegt über der Nyquist-Grenze (${sampleRateHz / 2.0} Hz)"
      }

      val k = tan(PI * centerHz / sampleRateHz)
      val lowerEdge = centerHz * 2.0.pow(-bandwidthOctaves / 2.0)

      // Startwert aus der Oktav-Bandbreite: im Analogischen ist |U| = β an den −3-dB-Punkten,
      // und U = ω/fc − fc/ω liefert für die gewählten Grenzen genau diesen Wert.
      var low = 1e-4
      var high = 2.0 * sinh(ln(2.0) * bandwidthOctaves / 2.0)
      var guard = 0
      while (edgeAttenuationSum(high, k, lowerEdge, upperEdge, sampleRateHz) < 2.0 * EDGE_ATTENUATION_DB &&
        guard < 60
      ) {
        high *= 2.0
        guard++
      }
      // Zu kleine Bandbreite? Dann liegt schon der untere Rand über dem Ziel – Rand fall halten.
      if (edgeAttenuationSum(low, k, lowerEdge, upperEdge, sampleRateHz) > 2.0 * EDGE_ATTENUATION_DB) {
        return sections(low, k)
      }
      repeat(48) {
        val middle = (low + high) / 2.0
        if (edgeAttenuationSum(middle, k, lowerEdge, upperEdge, sampleRateHz) < 2.0 * EDGE_ATTENUATION_DB) {
          low = middle
        } else {
          high = middle
        }
      }
      return sections((low + high) / 2.0, k)
    }

    /** Amplitudengang in dB, erzeugt von [coefficients]. */
    fun responseDb(
      coefficients: List<BiquadCoefficients>,
      frequencyHz: Double,
      sampleRateHz: Double,
    ): Double {
      val omega = 2.0 * PI * frequencyHz / sampleRateHz
      val c1 = cos(omega)
      val s1 = sin(omega)
      val c2 = cos(2.0 * omega)
      val s2 = sin(2.0 * omega)
      var totalDb = 0.0
      for (c in coefficients) {
        val reN = c.b0 + c.b1 * c1 + c.b2 * c2
        val imN = -(c.b1 * s1 + c.b2 * s2)
        val reD = 1.0 + c.a1 * c1 + c.a2 * c2
        val imD = -(c.a1 * s1 + c.a2 * s2)
        val n2 = reN * reN + imN * imN
        val d2 = reD * reD + imD * imD
        totalDb += 10.0 * log10(maxOf(n2 / d2, 1e-30))
      }
      return totalDb
    }

    /** Größter Betrag eines Polpaares – Stabilitätsprüfung. */
    fun maxPoleRadius(coefficients: List<BiquadCoefficients>): Double {
      var worst = 0.0
      for (c in coefficients) {
        val discriminant = c.a1 * c.a1 - 4.0 * c.a2
        val radius =
          if (discriminant >= 0.0) {
            val root = sqrt(discriminant)
            maxOf(kotlin.math.abs(-c.a1 + root) / 2.0, kotlin.math.abs(-c.a1 - root) / 2.0)
          } else {
            sqrt(c.a2)
          }
        if (radius > worst) worst = radius
      }
      return worst
    }

    private fun edgeAttenuationSum(
      beta: Double,
      k: Double,
      lowerEdgeHz: Double,
      upperEdgeHz: Double,
      sampleRateHz: Double,
    ): Double {
      val stages = sections(beta, k)
      return -responseDb(stages, lowerEdgeHz, sampleRateHz) - responseDb(stages, upperEdgeHz, sampleRateHz)
    }

    /** Zerlegt den Prototyp-Nenner in zwei Stufen und transformiert sie in den Digitalen. */
    private fun sections(beta: Double, k: Double): List<BiquadCoefficients> {
      val linear = kotlin.math.sqrt(2.0) * beta
      val quadratic = 2.0 + beta * beta
      var low = 1.0
      var high = 2.0
      var guard = 0
      while (sectionRoot(high, linear, quadratic) < 0.0 && guard < 200) {
        high *= 2.0
        guard++
      }
      repeat(60) {
        val middle = (low + high) / 2.0
        if (sectionRoot(middle, linear, quadratic) < 0.0) low = middle else high = middle
      }
      val q = (low + high) / 2.0
      val p = linear * q / (q + 1.0)
      val r = linear / (q + 1.0)
      return listOf(section(p, q, k), section(r, 1.0 / q, k))
    }

    /** Nullstelle von `q + 1/q + a²·q/(q+1)² − (2 + β²)`; monoton wachsend für q > 1. */
    private fun sectionRoot(q: Double, linear: Double, quadratic: Double): Double =
      q + 1.0 / q + linear * linear * q / ((q + 1.0) * (q + 1.0)) - quadratic

    private fun section(c: Double, d: Double, k: Double): BiquadCoefficients {
      val a0 = 1.0 + c * k + k * k * d
      return BiquadCoefficients(
        b0 = (1.0 + k * k) / a0,
        b1 = 2.0 * (k * k - 1.0) / a0,
        b2 = (1.0 + k * k) / a0,
        a1 = (2.0 * k * k * d - 2.0) / a0,
        a2 = (1.0 - c * k + k * k * d) / a0,
      )
    }
  }
}
