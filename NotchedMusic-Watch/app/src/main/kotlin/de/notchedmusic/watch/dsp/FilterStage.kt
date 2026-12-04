package de.notchedmusic.watch.dsp

import de.notchedmusic.watch.model.FilterBand

/**
 * Eine einzelne Filterstufe der Klangkette.
 *
 * Die Kette kennt zwei Bauformen: [Biquad] (ein Biquad nach dem RBJ-Cookbook für Notch, Bell,
 * Shelves und Cuts) und [Bandstop4] (Bandstopp 4. Ordnung aus zwei Biquads für TMNMT). Beide
 * werden über das Preset-Band bedient, damit die Kette den Typ wechseln kann, ohne den
 * Sample-Pfad zu kennen.
 */
interface FilterStage {

  /** Richtet die Stufe neu ein und löscht ihren Zustand. */
  fun configure(sampleRateHz: Double, band: FilterBand)

  /** Wechselt weich auf neue Bandparameter, ohne den laufenden Zustand zu löschen. */
  fun retarget(sampleRateHz: Double, band: FilterBand)

  /** Ein Abtastwert durch die Stufe. */
  fun process(x: Float): Float

  /** Löscht den inneren Zustand. */
  fun reset()
}
