package io.pele.svg

import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.num
import io.pele.text.Entities
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.PelePalette
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Resolves all CSS variables (`var(--_*)`, `var(--pele-*)`), `color-mix(in srgb, ...)`,
 * `calc(...)`, inline `style="..."` presentation/geometry properties, `currentColor`,
 * `baseline-shift`, nested `<svg>` icon/math elements, and group opacities into pure
 * static SVG 1.1 attributes compatible with native vector/Canvas SVG renderers.
 */
object Flattener {
  private val RE_URL_FALLBACK_FILL = Regex("""fill="(url\(#[^")]+\))\s+[^"]+"""")
  private val RE_NESTED_SVG = Regex("""<svg\s+(class="pele-(?:icon|math)"[^>]*)>([\s\S]*?)</svg>""")
  private val RE_ATTR_X = Regex("""\s+x="([^"]*)"""")
  private val RE_ATTR_Y = Regex("""\s+y="([^"]*)"""")
  private val RE_ATTR_WIDTH = Regex("""\s+width="([^"]*)"""")
  private val RE_ATTR_HEIGHT = Regex("""\s+height="([^"]*)"""")
  private val RE_ATTR_VIEWBOX = Regex("""\s+viewBox="([^"]*)"""")
  private val RE_ATTR_OVERFLOW = Regex("""\s+overflow="[^"]*"""")
  private val RE_WS_SPLIT = Regex("""[\s,]+""")
  private val RE_ROOT_SERIES_VAR = Regex("""(--pele-series-\d+)\s*:\s*([^;"]+)""")

  private val RE_VAR_EXPR = Regex("""var\(\s*(--[A-Za-z0-9_-]+)\s*(?:,\s*([^()]+?))?\s*\)""")
  private val RE_COLOR_MIX_EXPR = Regex("""color-mix\(\s*in\s+srgb\s*,((?:[^()]|\([0-9.,\s%/]+\))+)\)""")
  private val RE_CALC_EXPR = Regex("""calc\(\s*([+-]?\d+(?:\.\d+)?)(?:px)?\s*\+\s*([+-]?\d+(?:\.\d+)?)(?:px)?\s*\)""")
  private val RE_RGB_COLOR = Regex("""^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)""")
  private val RE_PART_PERCENT = Regex("""^(.*?)\s+(\d+(?:\.\d+)?)%\s*$""")

  private val RE_FONT_FAMILY_ATTR = Regex("""(?<=\s)font-family=""")
  private val RE_FONT_SIZE_ATTR = Regex("""(?<=\s)font-size=""")
  private val RE_TAG_WITH_STYLE = Regex("""<([a-zA-Z][a-zA-Z0-9]*)\b([^>]*?\sstyle="([^"]*)"[^>]*?)(/?)>""")
  private val RE_STYLE_ATTR_REPLACE = Regex("""\s+style="[^"]*"""")
  private val RE_ROOT_FONT_SHORTHAND = Regex("""(?:^|;)\s*font\s*:\s*([\d.]+)px\b""")

  private val RE_ANY_XML_TAG = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9]*)\b([^>]*?)(/?)>""")
  private val RE_FILL_OPACITY_ATTR = Regex("""\s+fill-opacity="([^"]*)"""")
  private val RE_STROKE_OPACITY_ATTR = Regex("""\s+stroke-opacity="([^"]*)"""")
  private val RE_GROUP_FONT_SIZE_ATTR = Regex("""\s+font-size="([^"]*)"""")
  private val RE_FILL_NONE_ATTR = Regex("""(?<=\s)fill="none"""")
  private val RE_STROKE_NONE_ATTR = Regex("""(?<=\s)stroke="none"""")

  private val RE_TEXT_WITH_CONTENT = Regex("""<text\b([^>]*)>([\s\S]*?)</text>""")
  private val RE_TSPAN_ELEMENT = Regex("""<tspan\b([^>]*)>([\s\S]*?)</tspan>""")
  private val RE_ATTR_DY = Regex("""\s+dy="([^"]*)"""")
  private val RE_ATTR_TEXT_ANCHOR = Regex("""\s+text-anchor="([^"]*)"""")
  private val RE_ATTR_FONT_WEIGHT_BOLD = Regex("""(?<=\s)font-weight="(?:bold|[6-9]00)"""")
  private val RE_ATTR_FONT_FAMILY_MONO = Regex(
    """(?<=\s)font-family="[^"]*(?:Menlo|Monaco|Consolas|monospace)[^"]*"""",
    RegexOption.IGNORE_CASE,
  )

  private val PX_STRIP_ATTRS = setOf("rx", "ry", "stroke-width", "font-size")
  private val PROMOTABLE_PROPS = setOf(
    "rx", "ry", "fill", "fill-opacity", "stroke", "stroke-width",
    "stroke-dasharray", "stroke-dashoffset", "stroke-linecap", "stroke-linejoin",
    "stroke-opacity", "opacity", "font-family", "font-size", "font-weight",
    "font-style", "text-decoration",
  )
  private val EXISTING_ATTR_RES: Map<String, Regex> = PROMOTABLE_PROPS.associateWith { prop ->
    Regex("(?<=\\s)$prop=\"[^\"]*\"")
  }
  private val CSS_SYSTEM_FONT_KEYWORDS = setOf(
    "-apple-system", "blinkmacsystemfont", "system-ui", "ui-sans-serif",
    "ui-monospace", "ui-serif", "segoe ui", "sfmono-regular",
    "sans-serif", "monospace", "serif",
  )
  private val OPACITY_TARGET_TAGS = setOf(
    "path", "polygon", "polyline", "rect", "circle", "ellipse", "line", "text", "use",
  )

  private val NAMED_RGB: Map<String, DoubleArray> = mapOf(
    "black" to doubleArrayOf(0.0, 0.0, 0.0),
    "white" to doubleArrayOf(255.0, 255.0, 255.0),
    "red" to doubleArrayOf(255.0, 0.0, 0.0),
    "green" to doubleArrayOf(0.0, 128.0, 0.0),
    "blue" to doubleArrayOf(0.0, 0.0, 255.0),
    "yellow" to doubleArrayOf(255.0, 255.0, 0.0),
    "cyan" to doubleArrayOf(0.0, 255.0, 255.0),
    "magenta" to doubleArrayOf(255.0, 0.0, 255.0),
    "gray" to doubleArrayOf(128.0, 128.0, 128.0),
    "grey" to doubleArrayOf(128.0, 128.0, 128.0),
    "orange" to doubleArrayOf(255.0, 165.0, 0.0),
    "purple" to doubleArrayOf(128.0, 0.0, 128.0),
    "pink" to doubleArrayOf(255.0, 192.0, 203.0),
    "brown" to doubleArrayOf(165.0, 42.0, 42.0),
  )

  fun flatten(svg: String, palette: PelePalette = PelePalette.LIGHT): String {
    val vars = buildVarMap(palette)
    extractRootSvgCustomSeriesVars(svg, vars)

    var out = resolveExpressions(svg, vars)
    out = out.replace("currentColor", palette.fg)
    out = out.replace("baseline-shift=\"sub\" font-size=\"smaller\"", "dy=\"3\" font-size=\"10\"")
    out = out.replace("baseline-shift=\"super\" font-size=\"smaller\"", "dy=\"-4\" font-size=\"10\"")
    out = flattenInlineStyles(out, palette)

    if (out.contains("fill=\"url(#")) {
      out = RE_URL_FALLBACK_FILL.replace(out) { m -> "fill=\"${m.groupValues[1]}\"" }
    }

    if (out.indexOf("<svg ", 5) >= 0) {
      out = flattenNestedSvgs(out)
    }

    out = propagateGroupOpacities(out)
    out = normalizeMultiSpanTextPositions(out)
    return out
  }

  private fun flattenNestedSvgs(svg: String): String {
    return RE_NESTED_SVG.replace(svg) { m ->
      var attrs = " ${m.groupValues[1]}"
      val inner = m.groupValues[2]

      val xVal = RE_ATTR_X.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
      val yVal = RE_ATTR_Y.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
      val wVal = RE_ATTR_WIDTH.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull()
      val hVal = RE_ATTR_HEIGHT.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull()
      val vbRaw = RE_ATTR_VIEWBOX.find(attrs)?.groupValues?.get(1)?.trim()

      attrs = RE_ATTR_X.replaceFirst(attrs, "")
      attrs = RE_ATTR_Y.replaceFirst(attrs, "")
      attrs = RE_ATTR_WIDTH.replaceFirst(attrs, "")
      attrs = RE_ATTR_HEIGHT.replaceFirst(attrs, "")
      attrs = RE_ATTR_VIEWBOX.replaceFirst(attrs, "")
      attrs = RE_ATTR_OVERFLOW.replaceFirst(attrs, "")

      val transforms = ArrayList<String>()
      if (xVal != 0.0 || yVal != 0.0) {
        transforms.add("translate(${num(xVal)},${num(yVal)})")
      }
      if (vbRaw != null && wVal != null && hVal != null) {
        val parts = vbRaw.split(RE_WS_SPLIT)
        if (parts.size == 4) {
          val vx = parts[0].toDoubleOrNull() ?: 0.0
          val vy = parts[1].toDoubleOrNull() ?: 0.0
          val vw = parts[2].toDoubleOrNull() ?: 0.0
          val vh = parts[3].toDoubleOrNull() ?: 0.0
          if (vw > 0.0 && vh > 0.0) {
            val sx = wVal / vw
            val sy = hVal / vh
            if (kotlin.math.abs(sx - 1.0) > 1e-6 || kotlin.math.abs(sy - 1.0) > 1e-6) {
              transforms.add(
                if (kotlin.math.abs(sx - sy) < 1e-6) "scale(${num(sx)})" else "scale(${num(sx)},${num(sy)})",
              )
            }
            if (vx != 0.0 || vy != 0.0) {
              transforms.add("translate(${num(-vx)},${num(-vy)})")
            }
          }
        }
      }

      val transformAttr = if (transforms.isNotEmpty()) " transform=\"${transforms.joinToString(" ")}\"" else ""
      "<g$attrs$transformAttr>$inner</g>"
    }
  }

  private fun extractRootSvgCustomSeriesVars(svg: String, vars: MutableMap<String, String>) {
    val svgEnd = svg.indexOf('>')
    if (svgEnd <= 0) return
    val head = svg.substring(0, svgEnd)
    for (m in RE_ROOT_SERIES_VAR.findAll(head)) {
      val key = m.groupValues[1].trim()
      val value = m.groupValues[2].trim()
      if (value.isNotEmpty()) vars[key] = value
    }
  }

  private fun buildVarMap(p: PelePalette): MutableMap<String, String> {
    val fgRgb = parseColor(p.fg) ?: doubleArrayOf(31.0, 31.0, 31.0)
    val bgRgb = parseColor(p.bg) ?: doubleArrayOf(255.0, 255.0, 255.0)
    fun mixFgBg(fgPercent: Double): String = formatRgb(mixRgb(fgRgb, bgRgb, fgPercent / 100.0))

    val muted = p.muted ?: mixFgBg(60.0)
    val line = p.line ?: p.fg
    val surface = p.surface ?: mixFgBg(5.0)
    val surfaceAlt = p.surfaceAlt
    val border = p.border ?: mixFgBg(45.0)
    val accent = p.accent ?: "#5b7bd5"
    val code = p.code ?: mixFgBg(8.0)
    val radiusStr = "${num(p.radius)}px"
    val swStr = num(p.strokeWidth)
    val tswStr = num(p.thickStrokeWidth)
    val hswStr = num(p.hairlineStrokeWidth)
    val resolvedFont = resolveConcreteFontFamily(p.fontFamily, isMono = false)
    val resolvedMonoFont = resolveConcreteFontFamily(p.monoFontFamily, isMono = true)

    val map = LinkedHashMap<String, String>(48)
    map["--_bg"] = p.bg
    map["--_fg"] = p.fg
    map["--_m"] = muted
    map["--_l"] = line
    map["--_s"] = surface
    map["--_a"] = surfaceAlt
    map["--_b"] = border
    map["--_c"] = accent
    map["--_r"] = radiusStr
    map["--_w"] = "bold"
    map["--_tw"] = "bold"
    map["--_hw"] = "bold"
    map["--_fm"] = resolvedMonoFont
    map["--pele-bg"] = p.bg
    map["--pele-fg"] = p.fg
    if (p.fgOnLight != null) map["--pele-fg-on-light"] = p.fgOnLight
    if (p.fgOnDark != null) map["--pele-fg-on-dark"] = p.fgOnDark
    map["--pele-muted"] = muted
    map["--pele-line"] = line
    map["--pele-surface"] = surface
    map["--pele-surface-alt"] = surfaceAlt
    map["--pele-accent"] = accent
    map["--pele-border"] = border
    map["--pele-code"] = code
    map["--pele-critical"] = p.critical
    map["--pele-radius"] = radiusStr
    map["--pele-bold-weight"] = "bold"
    map["--pele-title-weight"] = "bold"
    map["--pele-heading-weight"] = "bold"
    map["--pele-stroke-width"] = swStr
    map["--pele-thick-stroke-width"] = tswStr
    map["--pele-hairline-stroke-width"] = hswStr
    map["--pele-font"] = resolvedFont
    map["--pele-font-mono"] = resolvedMonoFont
    for (i in p.colors.indices) {
      map["--pele-c$i"] = p.colors[i]
      map["--pele-series-${i + 1}"] = p.colors[i]
    }
    return map
  }

  private fun resolveExpressions(input: String, vars: Map<String, String>): String {
    var current = input
    for (pass in 0 until 8) {
      var changed = false
      if (current.contains("var(")) {
        current = RE_VAR_EXPR.replace(current) { m ->
          changed = true
          val name = m.groupValues[1]
          val fallback = m.groupValues[2].trim().takeIf { it.isNotEmpty() }
          val resolved = vars[name] ?: fallback ?: ""
          resolved.replace('"', '\'')
        }
      }
      if (current.contains("color-mix(")) {
        current = RE_COLOR_MIX_EXPR.replace(current) { m ->
          val evaluated = evalColorMixBody(m.groupValues[1])
          if (evaluated != null) {
            changed = true
            evaluated
          } else {
            m.value
          }
        }
      }
      if (current.contains("calc(")) {
        current = RE_CALC_EXPR.replace(current) { m ->
          val a = m.groupValues[1].toDoubleOrNull()
          val b = m.groupValues[2].toDoubleOrNull()
          if (a != null && b != null) {
            changed = true
            num(a + b)
          } else {
            m.value
          }
        }
      }
      if (!changed) break
    }
    return current
  }

  private fun evalColorMixBody(body: String): String? {
    val parts = splitTopLevelComma(body)
    if (parts.size != 2) return null

    var c1Str = parts[0].trim()
    var c2Str = parts[1].trim()
    var p1: Double? = null
    var p2: Double? = null

    RE_PART_PERCENT.find(c1Str)?.let { m1 ->
      c1Str = m1.groupValues[1].trim()
      p1 = m1.groupValues[2].toDoubleOrNull()
    }
    RE_PART_PERCENT.find(c2Str)?.let { m2 ->
      c2Str = m2.groupValues[1].trim()
      p2 = m2.groupValues[2].toDoubleOrNull()
    }

    val rgb1 = parseColor(c1Str) ?: return null
    val rgb2 = parseColor(c2Str) ?: return null

    val w1 = when {
      p1 != null && p2 != null -> {
        val sum = p1 + p2
        if (sum > 0.0) p1 / sum else 0.5
      }
      p1 != null -> (p1 / 100.0).coerceIn(0.0, 1.0)
      p2 != null -> (1.0 - p2 / 100.0).coerceIn(0.0, 1.0)
      else -> 0.5
    }
    return formatRgb(mixRgb(rgb1, rgb2, w1))
  }

  private fun splitTopLevelComma(s: String): List<String> {
    val out = ArrayList<String>()
    var depth = 0
    var start = 0
    for (i in s.indices) {
      when (s[i]) {
        '(' -> depth++
        ')' -> depth--
        ',' -> if (depth == 0) {
          out.add(s.substring(start, i))
          start = i + 1
        }
      }
    }
    out.add(s.substring(start))
    return out
  }

  private fun mixRgb(a: DoubleArray, b: DoubleArray, w1: Double): DoubleArray {
    val w2 = 1.0 - w1
    return doubleArrayOf(
      a[0] * w1 + b[0] * w2,
      a[1] * w1 + b[1] * w2,
      a[2] * w1 + b[2] * w2,
    )
  }

  private fun formatRgb(rgb: DoubleArray): String {
    fun clampHex(v: Double): String {
      val byte = max(0, min(255, floor(v + 0.5).toInt()))
      return byte.toString(16).padStart(2, '0')
    }
    return "#${clampHex(rgb[0])}${clampHex(rgb[1])}${clampHex(rgb[2])}"
  }

  private fun parseColor(raw: String): DoubleArray? {
    val s = raw.trim().lowercase()
    NAMED_RGB[s]?.let { return it }
    if (s.startsWith('#')) {
      val hex = s.substring(1)
      if (hex.length == 3 || hex.length == 4) {
        val r = "${hex[0]}${hex[0]}".toIntOrNull(16)
        val g = "${hex[1]}${hex[1]}".toIntOrNull(16)
        val b = "${hex[2]}${hex[2]}".toIntOrNull(16)
        if (r != null && g != null && b != null) return doubleArrayOf(r.toDouble(), g.toDouble(), b.toDouble())
      } else if (hex.length == 6 || hex.length == 8) {
        val r = hex.substring(0, 2).toIntOrNull(16)
        val g = hex.substring(2, 4).toIntOrNull(16)
        val b = hex.substring(4, 6).toIntOrNull(16)
        if (r != null && g != null && b != null) return doubleArrayOf(r.toDouble(), g.toDouble(), b.toDouble())
      }
      return null
    }
    RE_RGB_COLOR.find(s)?.let { m ->
      val r = m.groupValues[1].toDoubleOrNull()
      val g = m.groupValues[2].toDoubleOrNull()
      val b = m.groupValues[3].toDoubleOrNull()
      if (r != null && g != null && b != null) return doubleArrayOf(r, g, b)
    }
    return null
  }

  private fun resolveConcreteFontFamily(cssFontStack: String, isMono: Boolean): String {
    val defaultFamily = if (isMono) "Menlo" else "Helvetica"
    val raw = cssFontStack.trim()
    if (raw.isEmpty()) return defaultFamily
    for (part in raw.split(',')) {
      var candidate = part.trim()
      if (candidate.length >= 2 &&
        ((candidate.startsWith('"') && candidate.endsWith('"')) || (candidate.startsWith('\'') && candidate.endsWith('\'')))
      ) {
        candidate = candidate.substring(1, candidate.length - 1).trim()
      }
      if (candidate.isEmpty()) continue
      if (candidate.lowercase() in CSS_SYSTEM_FONT_KEYWORDS) continue
      return candidate
    }
    return defaultFamily
  }

  private fun flattenInlineStyles(svg: String, palette: PelePalette): String {
    val rootFontFamily = resolveConcreteFontFamily(palette.fontFamily, isMono = false)
    return RE_TAG_WITH_STYLE.replace(svg) { m ->
      val tag = m.groupValues[1]
      val attrsAndStyle = m.groupValues[2]
      val styleContent = m.groupValues[3]
      val selfClose = m.groupValues[4]

      var attrsWithoutStyle = RE_STYLE_ATTR_REPLACE.replaceFirst(attrsAndStyle, "")

      if (tag == "svg" && attrsWithoutStyle.contains("class=\"pele")) {
        val extra = StringBuilder()
        if (!RE_FONT_FAMILY_ATTR.containsMatchIn(attrsWithoutStyle)) {
          extra.append(" font-family=\"${esc(rootFontFamily)}\"")
        }
        if (!RE_FONT_SIZE_ATTR.containsMatchIn(attrsWithoutStyle)) {
          val rootFontSize = RE_ROOT_FONT_SHORTHAND.find(styleContent)?.groupValues?.get(1) ?: "16"
          extra.append(" font-size=\"$rootFontSize\"")
        }
        return@replace "<$tag$attrsWithoutStyle$extra$selfClose>"
      }

      val promoted = LinkedHashMap<String, String>()
      val remainingStyle = ArrayList<String>()
      var cssColor: String? = null

      for (rawDecl in styleContent.split(';')) {
        val decl = rawDecl.trim()
        if (decl.isEmpty()) continue
        val colon = decl.indexOf(':')
        if (colon <= 0) continue
        val prop = decl.substring(0, colon).trim()
        var value = decl.substring(colon + 1).trim()
        if (prop.startsWith("--")) continue
        if (prop == "color") {
          cssColor = value
          continue
        }
        if (prop in PROMOTABLE_PROPS) {
          if (prop in PX_STRIP_ATTRS && value.endsWith("px")) {
            val stripped = value.substring(0, value.length - 2).trim()
            if (stripped.toDoubleOrNull() != null) value = stripped
          }
          if (prop == "font-family") {
            value = resolveConcreteFontFamily(value, isMono = value.lowercase().contains("mono"))
          }
          promoted[prop] = value
        } else {
          remainingStyle.add("$prop:$value")
        }
      }

      if (cssColor != null && !promoted.containsKey("fill") && (tag == "text" || tag == "tspan" || tag == "g")) {
        promoted["fill"] = cssColor
      }

      for ((attrName, attrVal) in promoted) {
        val existingRe = EXISTING_ATTR_RES.getValue(attrName)
        if (existingRe.containsMatchIn(attrsWithoutStyle)) {
          attrsWithoutStyle = existingRe.replaceFirst(attrsWithoutStyle, "$attrName=\"$attrVal\"")
        } else {
          attrsWithoutStyle += " $attrName=\"$attrVal\""
        }
      }

      if (remainingStyle.isNotEmpty()) {
        attrsWithoutStyle += " style=\"${remainingStyle.joinToString(";")};\""
      }

      "<$tag$attrsWithoutStyle$selfClose>"
    }
  }

  private data class GroupFrame(
    val fillOpacity: Double?,
    val strokeOpacity: Double?,
    val fontSize: String?,
  )

  private fun propagateGroupOpacities(svg: String): String {
    val hasOpacity = svg.contains("fill-opacity=") || svg.contains("stroke-opacity=")
    val hasGroupFontSize = svg.contains("<g ") && svg.contains("font-size=")
    if (!hasOpacity && !hasGroupFontSize) return svg

    val stack = ArrayList<GroupFrame>()
    return RE_ANY_XML_TAG.replace(svg) { m ->
      val isClose = m.groupValues[1] == "/"
      val tag = m.groupValues[2]
      var attrs = m.groupValues[3]
      val selfClose = m.groupValues[4]

      if (isClose) {
        if (tag == "g" && stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        return@replace m.value
      }

      val parentFillOp = stack.lastOrNull()?.fillOpacity
      val parentStrokeOp = stack.lastOrNull()?.strokeOpacity
      val parentFontSize = stack.lastOrNull()?.fontSize

      if (tag == "g") {
        var ownFillOp: Double? = null
        var ownStrokeOp: Double? = null
        var ownFontSize: String? = null

        if (hasOpacity) {
          RE_FILL_OPACITY_ATTR.find(attrs)?.let { fm ->
            ownFillOp = fm.groupValues[1].trim().toDoubleOrNull()
            if (ownFillOp != null) attrs = RE_FILL_OPACITY_ATTR.replaceFirst(attrs, "")
          }
          RE_STROKE_OPACITY_ATTR.find(attrs)?.let { sm ->
            ownStrokeOp = sm.groupValues[1].trim().toDoubleOrNull()
            if (ownStrokeOp != null) attrs = RE_STROKE_OPACITY_ATTR.replaceFirst(attrs, "")
          }
        }
        if (hasGroupFontSize) {
          ownFontSize = RE_GROUP_FONT_SIZE_ATTR.find(attrs)?.groupValues?.get(1)?.trim()
        }

        val effFillOp = if (ownFillOp != null && parentFillOp != null) ownFillOp * parentFillOp else (ownFillOp ?: parentFillOp)
        val effStrokeOp = if (ownStrokeOp != null && parentStrokeOp != null) ownStrokeOp * parentStrokeOp else (ownStrokeOp ?: parentStrokeOp)
        val effFontSize = ownFontSize ?: parentFontSize

        if (selfClose.isEmpty()) {
          stack.add(GroupFrame(effFillOp, effStrokeOp, effFontSize))
        }
        return@replace "<g$attrs$selfClose>"
      }

      var modified = false
      if (tag == "text" && parentFontSize != null && !RE_FONT_SIZE_ATTR.containsMatchIn(attrs)) {
        attrs += " font-size=\"$parentFontSize\""
        modified = true
      }

      if ((parentFillOp != null || parentStrokeOp != null) && tag in OPACITY_TARGET_TAGS) {
        if (parentFillOp != null && !RE_FILL_NONE_ATTR.containsMatchIn(attrs)) {
          val fm = RE_FILL_OPACITY_ATTR.find(attrs)
          if (fm != null) {
            val existing = fm.groupValues[1].trim().toDoubleOrNull()
            if (existing != null) {
              attrs = RE_FILL_OPACITY_ATTR.replaceFirst(attrs, " fill-opacity=\"${num(existing * parentFillOp)}\"")
            }
          } else {
            attrs += " fill-opacity=\"${num(parentFillOp)}\""
          }
          modified = true
        }
        if (parentStrokeOp != null && !RE_STROKE_NONE_ATTR.containsMatchIn(attrs)) {
          val sm = RE_STROKE_OPACITY_ATTR.find(attrs)
          if (sm != null) {
            val existing = sm.groupValues[1].trim().toDoubleOrNull()
            if (existing != null) {
              attrs = RE_STROKE_OPACITY_ATTR.replaceFirst(attrs, " stroke-opacity=\"${num(existing * parentStrokeOp)}\"")
            }
          } else {
            attrs += " stroke-opacity=\"${num(parentStrokeOp)}\""
          }
          modified = true
        }
      }

      if (modified) "<$tag$attrs$selfClose>" else m.value
    }
  }

  private class TspanSegment(
    val attrs: String,
    val text: String,
    val x: Double? = null,
    val y: Double? = null,
    val dy: Double? = null,
  )

  private class TspanLine(
    val x: Double,
    val y: Double,
    val segs: MutableList<TspanSegment>,
  )

  private fun normalizeMultiSpanTextPositions(svg: String): String {
    if (!svg.contains("<tspan")) return svg

    val rootFontSizeMatch = RE_GROUP_FONT_SIZE_ATTR.find(svg.substring(0, min(svg.length, 512)))
    val defaultFontSize = rootFontSizeMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: 16.0

    return RE_TEXT_WITH_CONTENT.replace(svg) { m ->
      val textAttrs = m.groupValues[1]
      val inner = m.groupValues[2]
      if (!inner.contains("<tspan")) return@replace m.value

      val textXStr = RE_ATTR_X.find(textAttrs)?.groupValues?.get(1)
      val textYStr = RE_ATTR_Y.find(textAttrs)?.groupValues?.get(1)

      if (!inner.contains(" dy=\"")) {
        if (textXStr != null && textYStr != null) return@replace m.value
        val firstX = textXStr ?: RE_ATTR_X.find(inner)?.groupValues?.get(1)
        val firstY = textYStr ?: RE_ATTR_Y.find(inner)?.groupValues?.get(1)
        if (firstX == null || firstY == null) return@replace m.value
        var updatedAttrs = textAttrs
        if (textXStr == null) updatedAttrs += " x=\"$firstX\""
        if (textYStr == null) updatedAttrs += " y=\"$firstY\""
        return@replace "<text$updatedAttrs>$inner</text>"
      }

      val textX = textXStr?.toDoubleOrNull()
      val textY = textYStr?.toDoubleOrNull()
      val segments = ArrayList<TspanSegment>()
      var cursor = 0
      for (tm in RE_TSPAN_ELEMENT.findAll(inner)) {
        if (tm.range.first > cursor) {
          val rawText = inner.substring(cursor, tm.range.first)
          if (rawText.isNotEmpty()) segments.add(TspanSegment("", rawText))
        }
        val sAttrs = tm.groupValues[1]
        val sText = tm.groupValues[2]
        val sx = RE_ATTR_X.find(sAttrs)?.groupValues?.get(1)?.toDoubleOrNull()
        val sy = RE_ATTR_Y.find(sAttrs)?.groupValues?.get(1)?.toDoubleOrNull()
        val sdy = RE_ATTR_DY.find(sAttrs)?.groupValues?.get(1)?.toDoubleOrNull()
        segments.add(TspanSegment(sAttrs, sText, sx, sy, sdy))
        cursor = tm.range.last + 1
      }
      if (cursor < inner.length) {
        val rawText = inner.substring(cursor)
        if (rawText.isNotEmpty()) segments.add(TspanSegment("", rawText))
      }
      if (segments.isEmpty()) return@replace m.value

      val lines = ArrayList<TspanLine>()
      for (seg in segments) {
        if (seg.x != null && seg.y != null) {
          lines.add(TspanLine(seg.x, seg.y, mutableListOf(seg)))
        } else if (lines.isNotEmpty()) {
          lines.last().segs.add(seg)
        } else if (textX != null && textY != null) {
          lines.add(TspanLine(textX, textY, mutableListOf(seg)))
        } else {
          return@replace m.value
        }
      }
      if (lines.isEmpty()) return@replace m.value

      val anchor = RE_ATTR_TEXT_ANCHOR.find(textAttrs)?.groupValues?.get(1)?.trim() ?: "start"
      val textFontSize = RE_GROUP_FONT_SIZE_ATTR.find(textAttrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: defaultFontSize
      val textBold = RE_ATTR_FONT_WEIGHT_BOLD.containsMatchIn(textAttrs)
      val textMono = RE_ATTR_FONT_FAMILY_MONO.containsMatchIn(textAttrs)

      val outSpans = StringBuilder()
      for (line in lines) {
        val widths = DoubleArray(line.segs.size)
        var totalWidth = 0.0
        for (i in line.segs.indices) {
          val seg = line.segs[i]
          val segFontSize = RE_GROUP_FONT_SIZE_ATTR.find(seg.attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: textFontSize
          val isBold = textBold || RE_ATTR_FONT_WEIGHT_BOLD.containsMatchIn(seg.attrs)
          val isMono = textMono || RE_ATTR_FONT_FAMILY_MONO.containsMatchIn(seg.attrs)
          var style = 0
          if (isBold) style = style or TextStyle.BOLD
          if (isMono) style = style or TextStyle.MONO
          val w = PeleMetricsMeasurer.width(Entities.decodeEntities(seg.text), segFontSize, style)
          widths[i] = w
          totalWidth += w
        }
        val xStart = when (anchor) {
          "end" -> line.x - totalWidth
          "middle" -> line.x - totalWidth / 2.0
          else -> line.x
        }
        var curX = xStart
        for (i in line.segs.indices) {
          val seg = line.segs[i]
          val spanY = line.y + (seg.dy ?: 0.0)
          var cleanedAttrs = RE_ATTR_X.replaceFirst(seg.attrs, "")
          cleanedAttrs = RE_ATTR_Y.replaceFirst(cleanedAttrs, "")
          cleanedAttrs = RE_ATTR_DY.replaceFirst(cleanedAttrs, "")
          cleanedAttrs = RE_ATTR_TEXT_ANCHOR.replaceFirst(cleanedAttrs, "")
          outSpans.append("<tspan x=\"${num(curX)}\" y=\"${num(spanY)}\"$cleanedAttrs>${seg.text}</tspan>")
          curX += widths[i]
        }
      }

      val firstLine = lines[0]
      var cleanedTextAttrs = RE_ATTR_X.replaceFirst(textAttrs, "")
      cleanedTextAttrs = RE_ATTR_Y.replaceFirst(cleanedTextAttrs, "")
      cleanedTextAttrs = RE_ATTR_TEXT_ANCHOR.replaceFirst(cleanedTextAttrs, "")
      "<text x=\"${num(firstLine.x)}\" y=\"${num(firstLine.y)}\"$cleanedTextAttrs text-anchor=\"start\">$outSpans</text>"
    }
  }
}
