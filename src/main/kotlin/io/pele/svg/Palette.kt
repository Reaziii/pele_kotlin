package io.pele.svg

import io.pele.detect.DiagramType
import io.pele.preprocess.Preprocess
import io.pele.types.Config
import java.util.regex.Pattern

internal data class ThemePalette(val style: String, val inks: List<String?>)

internal object PaletteContext {
  private data class PaletteDef(val prefix: String, val first: Int, val repeat: Boolean = false)

  private val PALETTES = mapOf(
    DiagramType.PIE to PaletteDef("pie", 1),
    DiagramType.GIT_GRAPH to PaletteDef("git", 0),
    DiagramType.TIMELINE to PaletteDef("cScale", 0),
    DiagramType.RADAR to PaletteDef("cScale", 0),
    DiagramType.TREEMAP to PaletteDef("cScale", 0),
    DiagramType.MINDMAP to PaletteDef("cScale", 1),
    DiagramType.VENN to PaletteDef("venn", 1, repeat = true),
  )

  private const val SLOTS = 8
  private val RE_CHARS = Pattern.compile("^[\\w\\s#%.,+\\-/()]{1,200}$")
  private val RE_FUNCTION = Pattern.compile("([\\w-]*)\\s*\\(")
  private val RE_VAR = Pattern.compile("var\\(\\s*([\\w-]*)", Pattern.CASE_INSENSITIVE)
  private val FUNCTIONS = setOf(
    "rgb", "rgba", "hsl", "hsla", "hwb", "lab", "lch", "oklab", "oklch",
    "color", "color-mix", "light-dark", "var",
  )

  private fun safeColor(value: Any?): String? {
    if (value !is String) return null
    val color = value.trim()
    if (!RE_CHARS.matcher(color).matches()) return null
    if (!color.contains('(')) return if (Ink.plainColor(color)) color else null
    var depth = 0
    for (ch in color) {
      if (ch == '(') depth++
      else if (ch == ')' && --depth < 0) return null
    }
    if (depth != 0) return null
    val fm = RE_FUNCTION.matcher(color)
    while (fm.find()) {
      if (fm.group(1).lowercase() !in FUNCTIONS) return null
    }
    val vm = RE_VAR.matcher(color)
    while (vm.find()) {
      if (!vm.group(1).startsWith("--pele-")) return null
    }
    return color
  }

  private fun splitList(value: String): List<String> {
    val parts = ArrayList<String>()
    var depth = 0
    var from = 0
    for (i in value.indices) {
      when (value[i]) {
        '(' -> depth++
        ')' -> if (depth > 0) depth--
        ',' -> if (depth == 0) {
          parts.add(value.substring(from, i))
          from = i + 1
        }
      }
    }
    parts.add(value.substring(from))
    return parts
  }

  private fun entries(type: DiagramType, vars: Map<*, *>): Pair<List<Any?>, Boolean>? {
    if (type == DiagramType.XYCHART) {
      val list = vars["xyChart"]?.let { it as? Map<*, *> }?.get("plotColorPalette")
      if (list is String) return Pair(splitList(list), true)
    }
    val def = PALETTES[type] ?: return null
    var list = MutableList<Any?>(SLOTS) { i -> vars["${def.prefix}${def.first + i}"] }
    if (def.repeat) {
      list = list.filter { it != null && it != "" }.toMutableList()
    }
    return Pair(list, def.repeat)
  }

  val NONE = ThemePalette("", emptyList())

  fun palette(type: DiagramType, config: Config): ThemePalette {
    val tv = config["themeVariables"] as? Map<*, *> ?: return NONE
    if (!Preprocess.isRecord(tv)) return NONE
    val found = entries(type, tv) ?: return NONE
    val (list, repeat) = found
    if (list.isEmpty()) return NONE
    val style = StringBuilder()
    val inks = ArrayList<String?>()
    for (i in 0 until SLOTS) {
      if (!repeat && i >= list.size) break
      val c = safeColor(list[i % list.size])
      if (c == null) {
        while (inks.size <= i) inks.add(null)
        continue
      }
      style.append(";--pele-series-${i + 1}:$c")
      while (inks.size < i) inks.add(null)
      inks.add(Ink.ink(";fill:$c"))
    }
    return if (style.isEmpty()) NONE else ThemePalette(SvgBuilder.esc(style.toString()), inks)
  }

  private val currentLocal = ThreadLocal.withInitial { NONE }

  fun <T> withPalette(next: ThemePalette, run: () -> T): T {
    val outer = currentLocal.get()
    currentLocal.set(next)
    return try {
      run()
    } finally {
      currentLocal.set(outer)
    }
  }

  fun paletteStyle(): String = currentLocal.get().style

  fun seriesInkFill(index: Int): String {
    val inks = currentLocal.get().inks
    if (inks.isEmpty()) return ""
    val k = ((index % SLOTS) + SLOTS) % SLOTS
    val color = if (k < inks.size) inks[k] else null
    return if (color != null) " fill=\"$color\"" else ""
  }
}
