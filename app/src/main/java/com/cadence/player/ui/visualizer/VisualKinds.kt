package com.cadence.player.ui.visualizer

import kotlin.random.Random

// The visualizer page names its visuals this way (see assets/milkdrop/milk.js).
const val OWN_PREFIX = "Mine · "
const val FOSFORA_PREFIX = "Fosfora · "

enum class VisualKind(val label: String) { All("All visuals"), MilkDrop("MilkDrop only"), Fosfora("Fosfora only"), Mine("Only my own") }

private fun kindOf(name: String) = when {
    name.startsWith(OWN_PREFIX) -> VisualKind.Mine
    name.startsWith(FOSFORA_PREFIX) -> VisualKind.Fosfora
    else -> VisualKind.MilkDrop
}

/** The visuals of one kind. If there are none, all of them, unless [strict]. */
fun ofKind(names: List<String>, kind: VisualKind, strict: Boolean = false): List<String> {
    if (kind == VisualKind.All) return names
    val some = names.filter { kindOf(it) == kind }
    return if (some.isEmpty() && !strict) names else some
}

/** A random visual other than [current]. The few Fosfora ones and the person's own get a fair turn among hundreds of MilkDrop ones. */
fun pickVisual(pool: List<String>, current: String?, random: Random = Random.Default): String? {
    val groups = pool.filter { it != current }.groupBy(::kindOf)
    if (groups.isEmpty()) return null
    fun weight(k: VisualKind) = when (k) { VisualKind.MilkDrop -> 3; else -> 2 }
    var at = random.nextInt(groups.keys.sumOf(::weight))
    for ((k, names) in groups) {
        at -= weight(k)
        if (at < 0) return names[random.nextInt(names.size)]
    }
    return null
}
