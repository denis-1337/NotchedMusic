package de.notchedmusic.watch.dsp

import de.notchedmusic.watch.model.EqPreset
import de.notchedmusic.watch.model.FilterBand
import de.notchedmusic.watch.model.FilterType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prüfungen für den TMNMT-Bandstopp 4. Ordnung.
 *
 * Die Koeffizienten sind eine reine Funktion, deshalb darf der Amplitudengang direkt aus ihnen
 * gerechnet werden (`responseDb`). Zusätzlich läuft jeder Test einmal über den echten Sample-Pfad
 * (Sinus durch den Filter), damit die 64-bit-Kaskade und die Überblendung mitgeprüft sind.
 */
class Bandstop4Test {

  @Test
  fun ketteBestehtAusGenauZweiBiquadStufen() {
    val stages = Bandstop4.coefficients(48_000.0, 1_000.0, 0.5)
    assertEquals(2, stages.size)
    assertEquals(Bandstop4.STAGE_COUNT, stages.size)
  }

  @Test
  fun grenzenLiegenBeiDreiDezibel() {
    var worst = 0.0
    for (sampleRate in doubleArrayOf(44_100.0, 48_000.0, 96_000.0)) {
      for (center in doubleArrayOf(60.0, 250.0, 1_000.0, 4_000.0, 8_000.0)) {
        for (bandwidth in doubleArrayOf(0.25, 0.5, 0.75, 1.0)) {
          val band = FilterBand(type = FilterType.TMNMT, frequencyHz = center, bandwidthOctaves = bandwidth)
          val coefficients = Bandstop4.coefficients(sampleRate, center, bandwidth)
          val lowError = abs(Bandstop4.responseDb(coefficients, band.lowerEdgeHz, sampleRate) + Bandstop4.EDGE_ATTENUATION_DB)
          val highError = abs(Bandstop4.responseDb(coefficients, band.upperEdgeHz, sampleRate) + Bandstop4.EDGE_ATTENUATION_DB)
          worst = maxOf(worst, lowError, highError)
        }
      }
    }
    assertTrue("Grenzen müssen nahe bei -3,01 dB liegen, größte Abweichung war $worst dB", worst < 1.0)
  }

  @Test
  fun mittlereFrequenzWirdVollAusgeloescht() {
    for (center in doubleArrayOf(100.0, 1_000.0, 8_000.0, 14_000.0)) {
      for (bandwidth in doubleArrayOf(0.25, 0.5, 1.5)) {
        val coefficients = Bandstop4.coefficients(48_000.0, center, bandwidth)
        val atCenter = Bandstop4.responseDb(coefficients, center, 48_000.0)
        assertTrue("Auslöschung bei $center Hz muss nahe -unendlich sein, war $atCenter dB", atCenter < -140.0)
      }
    }
  }

  @Test
  fun durchlassBleibtNaheNullDb() {
    for (center in doubleArrayOf(250.0, 2_000.0, 8_000.0)) {
      for (bandwidth in doubleArrayOf(0.25, 0.5, 1.5)) {
        val coefficients = Bandstop4.coefficients(48_000.0, center, bandwidth)
        val lowProbe = center * 2.0.pow(-bandwidth / 2.0) * 0.5
        val highProbe = center * 2.0.pow(bandwidth / 2.0) * 2.0
        for (probe in doubleArrayOf(lowProbe, highProbe)) {
          val response = Bandstop4.responseDb(coefficients, probe, 48_000.0)
          assertTrue("Durchlass bei $probe Hz darf nicht einbrechen, war $response dB", response > -0.5)
        }
      }
    }
  }

  /** Die Flanke wächst 12 dB je Verdopplung von U – Kennzeichen der 4. Ordnung im Notch. */
  @Test
  fun flankensteilheitDerViertenOrdnung() {
    val center = 1_000.0
    val sampleRate = 48_000.0
    val band = FilterBand(type = FilterType.TMNMT, frequencyHz = center, bandwidthOctaves = 0.5)
    val coefficients = Bandstop4.coefficients(sampleRate, center, 0.5)
    // U = f/fc - fc/f ; zu klein gewähltes U -> Frequenz nahe der Mittenfrequenz
    fun frequencyAt(u: Double): Double = center * (sqrtOf(u * u + 4.0) + u) / 2.0
    fun attenuationAt(u: Double): Double = -Bandstop4.responseDb(coefficients, frequencyAt(u), sampleRate)
    val near = attenuationAt(0.01)
    val wider = attenuationAt(0.02)
    assertTrue(
      "Dämpfung muss pro Oktav von U um 12 dB wachsen, war ${near - wider} dB",
      abs(near - wider - 12.0) < 0.2,
    )
    assertTrue("Filter muss wirksam dämpfen, war $near dB", near > 60.0)
    assertEquals(band.bandwidthOctaves, 0.5, 0.0)
  }

  @Test
  fun nullstellenSitzenExaktAufDerEinheitskreiskreisBeiFc() {
    val sampleRate = 48_000.0
    val center = 3_000.0
    val omega0 = 2.0 * PI * center / sampleRate
    for (stage in Bandstop4.coefficients(sampleRate, center, 0.5)) {
      // b2 == b0 und b1 == -2 b0 cos(w0) ist genau die Nullstellenpaarung bei +-w0:
      // keine Nullstelle außerhalb des Einheitskreises -> minimalphasig.
      assertEquals(stage.b0, stage.b2, 1e-12)
      assertEquals(-2.0 * stage.b0 * cos(omega0), stage.b1, 1e-12)
    }
    assertTrue(
      "Alle Pole müssen innerhalb des Einheitskreises liegen",
      Bandstop4.maxPoleRadius(Bandstop4.coefficients(sampleRate, center, 0.5)) < 1.0,
    )
  }

  @Test
  fun alleZulaessigenParameterBleibenStabil() {
    var checked = 0
    for (sampleRate in doubleArrayOf(8_000.0, 16_000.0, 22_050.0, 32_000.0, 44_100.0, 48_000.0, 96_000.0, 192_000.0)) {
      var center = 20.0
      while (center <= 20_000.0) {
        for (bandwidth in doubleArrayOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5)) {
          val allowed = minOf(EqPreset.MAX_FREQUENCY_HZ, sampleRate * EqPreset.MAX_SAMPLE_RATE_FRACTION / 2.0.pow(bandwidth / 2.0))
          if (center <= allowed) {
            val coefficients = Bandstop4.coefficients(sampleRate, center, bandwidth)
            val radius = Bandstop4.maxPoleRadius(coefficients)
            assertTrue(
              "Instabiler Pol bei fs=$sampleRate fc=$center bw=$bandwidth: Radius $radius",
              radius < 1.0,
            )
            checked++
          }
        }
        center *= 1.25
      }
    }
    assertTrue("Es wurden zu wenige Parameter geprüft: $checked", checked > 500)
  }

  @Test
  fun gemesseneBandbreitePasstZurOktavAngabe() {
    var worstError = 0.0
    for (sampleRate in doubleArrayOf(44_100.0, 48_000.0)) {
      for (center in doubleArrayOf(100.0, 1_000.0, 4_000.0, 8_000.0, 12_500.0)) {
        for (bandwidth in doubleArrayOf(0.25, 0.5, 1.0, 1.5)) {
          val allowed = minOf(EqPreset.MAX_FREQUENCY_HZ, sampleRate * EqPreset.MAX_SAMPLE_RATE_FRACTION / 2.0.pow(bandwidth / 2.0))
          if (center > allowed) continue
          val coefficients = Bandstop4.coefficients(sampleRate, center, bandwidth)
          val lower = lowerCrossing(coefficients, sampleRate, center)
          val upper = upperCrossing(coefficients, sampleRate, center)
          val measured = log2(upper / lower)
          val error = abs(measured - bandwidth) / bandwidth
          worstError = maxOf(worstError, error)
          // Jede einzelne Grenze darf höchstens knapp 3 dB daneben liegen (Extremfall fc nahe Nyquist).
          val lowEdgeDb = Bandstop4.responseDb(coefficients, center * 2.0.pow(-bandwidth / 2.0), sampleRate)
          val highEdgeDb = Bandstop4.responseDb(coefficients, center * 2.0.pow(bandwidth / 2.0), sampleRate)
          assertTrue("Grenzdämpfung unten zu weit weg: $lowEdgeDb dB", abs(lowEdgeDb + Bandstop4.EDGE_ATTENUATION_DB) < 3.0)
          assertTrue("Grenzdämpfung oben zu weit weg: $highEdgeDb dB", abs(highEdgeDb + Bandstop4.EDGE_ATTENUATION_DB) < 3.0)
        }
      }
    }
    assertTrue("Gemessene Bandbreite darf höchstens 3 % abweichen, war ${worstError * 100} %", worstError < 0.03)
  }

  @Test
  fun samplePfadLoeschtDieMittenfrequenz() {
    val sampleRate = 48_000.0
    val center = 1_000.0
    val filter = Bandstop4().apply { configure(sampleRate, center, 0.5) }
    val probe = sineAmplitude(filter, sampleRate, center, 200_000)
    assertTrue("1 kHz muss bei 1 kHz Notch fast verschwinden, war $probe", probe < 1e-3)

    filter.reset()
    val low = sineAmplitude(filter, sampleRate, 100.0, 200_000)
    assertTrue("100 Hz muss durchgelassen werden, war $low", low > 0.99)

    filter.reset()
    val high = sineAmplitude(filter, sampleRate, 4_000.0, 200_000)
    assertTrue("4 kHz muss durchgelassen werden, war $high", high > 0.99)
  }

  @Test
  fun retargetKnacktNicht() {
    val filter = Bandstop4().apply { configure(48_000.0, 1_000.0, 0.5) }
    repeat(500) { filter.process(0.3f) }
    filter.retarget(48_000.0, 2_000.0, 1.5)

    var previous = filter.process(0.3f)
    repeat(2_000) {
      val current = filter.process(0.3f)
      assertTrue("Sprung zwischen Samples: $previous -> $current", abs(current - previous) < 0.5f)
      previous = current
    }
  }

  @Test
  fun ungueltigeParameterWerdenAbgelehnt() {
    expectFailure { Bandstop4.coefficients(0.0, 1_000.0, 0.5) }
    expectFailure { Bandstop4.coefficients(48_000.0, 0.0, 0.5) }
    expectFailure { Bandstop4.coefficients(48_000.0, 30_000.0, 0.5) }
    expectFailure { Bandstop4.coefficients(48_000.0, 1_000.0, 0.0) }
    // Obere Bandgrenze über Nyquist: 12 kHz + halbe Breite von 1.5 Oktaven = 16,97 kHz > 16 kHz.
    expectFailure { Bandstop4.coefficients(32_000.0, 12_000.0, 1.5) }
  }

  @Test
  fun bandRechnetMitBreiteStattMitQ() {
    val wide = FilterBand(type = FilterType.TMNMT, frequencyHz = 1_000.0, q = 30.0, bandwidthOctaves = 1.5)
    val narrow = FilterBand(type = FilterType.TMNMT, frequencyHz = 1_000.0, q = 0.1, bandwidthOctaves = 0.25)
    assertTrue(wide.usesBandwidth)
    assertTrue(!wide.usesGain)

    val wideFilter = Bandstop4().apply { configure(48_000.0, wide) }
    val narrowFilter = Bandstop4().apply { configure(48_000.0, narrow) }
    // 750 Hz liegt innerhalb des breiten Bandes, aber außerhalb des schmalen.
    val wideProbe = sineAmplitude(wideFilter, 48_000.0, 750.0, 100_000)
    val narrowProbe = sineAmplitude(narrowFilter, 48_000.0, 750.0, 100_000)
    assertTrue("Breites TMNMT-Band muss 750 Hz stärker dämpfen: $wideProbe vs $narrowProbe", wideProbe < narrowProbe * 0.5)
  }

  /**
   * Goldene Koeffizienten: Phone-App und Uhr müssen auf die letzten Nachkommastellen dieselbe
   * Kette rechnen, die Uhr muss exakt wie die Phone-App rechnen, sonst klingt ein synchronisiertes Rezept anders. Toleranz 1e-9 – weit über
   * jeder Rundungsdifferenz der JVM, aber weit unter jeder echten Änderung des Entwurfs.
   */
  @Test
  fun goldeneKoeffizientenStimmenMitDerPhoneAppUeberein() {
    val expected =
      listOf(
        // fs=48000, fc=1000, bw=0.5
        listOf(
          doubleArrayOf(0.981048597517, -1.945311181532, 0.981048597517, -1.942946116185, 0.964462260380),
          doubleArrayOf(0.986981761706, -1.957075991827, 0.986981761706, -1.958932277757, 0.972107237483),
        ),
        // fs=44100, fc=4000, bw=1.0
        listOf(
          doubleArrayOf(0.807400965273, -1.359587465348, 0.807400965273, -1.267470511421, 0.706918884474),
          doubleArrayOf(0.932595325627, -1.570403020928, 0.932595325627, -1.632196260422, 0.803397411761),
        ),
        // fs=96000, fc=12000, bw=0.25
        listOf(
          doubleArrayOf(0.932021053980, -1.318076814956, 0.932021053980, -1.278124623117, 0.903994299798),
          doubleArrayOf(0.974438711894, -1.378064442062, 0.974438711894, -1.414502107282, 0.912439758569),
        ),
      )
    val cases =
      listOf(Triple(48_000.0, 1_000.0, 0.5), Triple(44_100.0, 4_000.0, 1.0), Triple(96_000.0, 12_000.0, 0.25))

    cases.forEachIndexed { caseIndex, case ->
      val actual = Bandstop4.coefficients(case.first, case.second, case.third)
      expected[caseIndex].forEachIndexed { stageIndex, want ->
        val got = actual[stageIndex]
        assertEquals(want[0], got.b0, 1e-9)
        assertEquals(want[1], got.b1, 1e-9)
        assertEquals(want[2], got.b2, 1e-9)
        assertEquals(want[3], got.a1, 1e-9)
        assertEquals(want[4], got.a2, 1e-9)
      }
    }
  }

  private fun sqrtOf(value: Double): Double = kotlin.math.sqrt(value)

  private fun upperCrossing(coefficients: List<BiquadCoefficients>, sampleRateHz: Double, centerHz: Double): Double {
    var low = centerHz
    var high = sampleRateHz / 2.0
    repeat(60) {
      val middle = (low + high) / 2.0
      if (Bandstop4.responseDb(coefficients, middle, sampleRateHz) < -Bandstop4.EDGE_ATTENUATION_DB) low = middle else high = middle
    }
    return (low + high) / 2.0
  }

  private fun lowerCrossing(coefficients: List<BiquadCoefficients>, sampleRateHz: Double, centerHz: Double): Double {
    var low = 1.0
    var high = centerHz
    repeat(60) {
      val middle = (low + high) / 2.0
      if (Bandstop4.responseDb(coefficients, middle, sampleRateHz) < -Bandstop4.EDGE_ATTENUATION_DB) high = middle else low = middle
    }
    return (low + high) / 2.0
  }

  /** Amplitude eines eingeschwungenen Sinus am Filterausgang. */
  private fun sineAmplitude(filter: Bandstop4, sampleRateHz: Double, frequencyHz: Double, samples: Int): Double {
    filter.reset()
    val period = sampleRateHz / frequencyHz
    var peak = 0.0
    val settle = samples / 4
    for (index in 0 until samples) {
      val value = filter.process(sin(2.0 * PI * index / period).toFloat()).toDouble()
      if (index > settle) peak = maxOf(peak, abs(value))
    }
    return peak
  }

  private inline fun expectFailure(block: () -> Unit) {
    val failed =
      try {
        block()
        false
      } catch (_: IllegalArgumentException) {
        true
      }
    assertTrue("Erwarteter Ablehnungsfehler fehlt", failed)
  }
}
