package de.notchedmusic.watch.ui.filter

import de.notchedmusic.watch.model.EqPreset
import de.notchedmusic.watch.model.FilterBand
import de.notchedmusic.watch.model.FilterType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Die Kurztexte der EQ-Knöpfe müssen auf der Uhr knapp und eindeutig bleiben. */
class PresetSummaryTest {

  @Test
  fun presetOhneWirksameBaenderZeigtNurDenNamen() {
    val preset = EqPreset(id = "p3", name = "Preset 3", bands = listOf(FilterBand(type = FilterType.OFF)))
    assertEquals("Preset 3", presetSummary(preset))
  }

  @Test
  fun presetMitNormalenBaendernZeigtDieAnzahl() {
    val preset =
      EqPreset(
        id = "p1",
        name = "Preset 1",
        bands = listOf(FilterBand(type = FilterType.NOTCH, frequencyHz = 8_000.0), FilterBand(type = FilterType.PEAKING, frequencyHz = 250.0)),
      )
    assertEquals("Preset 1 · 2", presetSummary(preset))
  }

  @Test
  fun presetMitTmnmtZeigtDieKennung() {
    val preset =
      EqPreset(
        id = "p2",
        name = "Preset 2",
        bands = listOf(FilterBand(type = FilterType.TMNMT, frequencyHz = 4_000.0, bandwidthOctaves = 0.5)),
      )
    assertEquals("Preset 2 · TMNMT", presetSummary(preset))
  }

  @Test
  fun ausgeschaltetesTmnmtBandZeigtWiederDieAnzahl() {
    val preset =
      EqPreset(
        id = "p2",
        name = "Preset 2",
        bands =
          listOf(
            FilterBand(type = FilterType.TMNMT, frequencyHz = 4_000.0, enabled = false),
            FilterBand(type = FilterType.NOTCH, frequencyHz = 1_000.0),
          ),
      )
    assertEquals("Preset 2 · 1", presetSummary(preset))
  }
}
