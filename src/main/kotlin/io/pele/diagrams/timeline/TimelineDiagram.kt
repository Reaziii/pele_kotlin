package io.pele.diagrams.timeline

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Fit
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Scan
import io.pele.diagrams.common.ScanTokens
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.PaletteContext
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private object TimelineTokens {
  const val END = 0
  const val EOF = 1
  const val INVALID = 2
  const val NEWLINE = 3
  const val TIMELINE = 4
  const val TIMELINE_LR = 5
  const val TIMELINE_TD = 6
  const val TITLE = 7
  const val ACC_TITLE = 8
  const val ACC_TITLE_VALUE = 9
  const val ACC_DESCR = 10
  const val ACC_DESCR_VALUE = 11
  const val ACC_DESCR_MULTILINE_VALUE = 12
  const val SECTION = 13
  const val PERIOD = 14
  const val EVENT = 15

  val NAMES = arrayOf(
    "\$end",
    "EOF",
    "INVALID",
    "NEWLINE",
    "timeline",
    "timeline_lr",
    "timeline_td",
    "title",
    "acc_title",
    "acc_title_value",
    "acc_descr",
    "acc_descr_value",
    "acc_descr_multiline_value",
    "section",
    "period",
    "event",
  )

  fun tokenize(src: String): ScanTokens {
    val n = src.length
    val out = ScanTokens()
    var p = 0

    fun emit(type: Int, e: Int) {
      out.types.add(type)
      out.texts.add(src.substring(p, e))
      out.starts.add(p)
      p = e
    }

    while (true) {
      p = Scan.skipTrivia(src, p)
      if (p >= n) break
      val c = src[p].code
      var e = p + 1
      if (c == 10) {
        while (JsHelpers.charCodeAt(src, e) == 10) e++
        emit(NEWLINE, e)
        continue
      }
      if (Scan.keywordAt(src, p, "timeline")) {
        e = p + 8
        while (JsHelpers.charCodeAt(src, e) == 32 || JsHelpers.charCodeAt(src, e) == 9) e++
        val lr = Scan.keywordAt(src, e, "lr")
        if (e > p + 8 && (lr || Scan.keywordAt(src, e, "td")) && !Chars.isWord(JsHelpers.charCodeAt(src, e + 2))) {
          emit(if (lr) TIMELINE_LR else TIMELINE_TD, e + 2)
          continue
        }
        if (!Chars.isWord(JsHelpers.charCodeAt(src, p + 8))) {
          emit(TIMELINE, p + 8)
          continue
        }
      }
      if (Scan.keywordAt(src, p, "title")) {
        e = p + 5
        while (e < n && JsHelpers.charCodeAt(src, e) != 10 && Chars.isSpace(JsHelpers.charCodeAt(src, e))) e++
        if (e == n || JsHelpers.charCodeAt(src, e) == 10) {
          p = e
          continue
        }
        val sep = JsHelpers.charCodeAt(src, p + 5)
        if (sep != 13 && Chars.isSpace(sep)) {
          emit(TITLE, Scan.lineEnd(src, p + 6))
          continue
        }
      }
      e = Scan.accessibility(src, p, out, ACC_TITLE)
      if (e != p) {
        p = e
        continue
      }
      if (Scan.keywordAt(src, p, "section") && Chars.isSpace(JsHelpers.charCodeAt(src, p + 7))) {
        e = p + 8
        while (e < n && JsHelpers.charCodeAt(src, e) != 58 && JsHelpers.charCodeAt(src, e) != 10) e++
        if (e > p + 8) {
          emit(SECTION, e)
          continue
        }
      }
      if (c != 58) {
        e = p + 1
        while (e < n) {
          val k = src[e].code
          if (k == 35 || k == 58 || k == 10) break
          e++
        }
        emit(PERIOD, e)
        continue
      }
      if (Chars.isSpace(JsHelpers.charCodeAt(src, p + 1))) {
        e = p + 2
        while (e < n) {
          val k = src[e].code
          if (k == 10 || (k == 58 && Chars.isSpace(JsHelpers.charCodeAt(src, e + 1)))) break
          e++
        }
        if (e > p + 2) {
          emit(EVENT, e)
          continue
        }
      }
      emit(INVALID, p + 1)
    }

    if (out.starts.isEmpty() || out.starts[out.starts.size - 1] < n) {
      out.types.add(EOF)
      out.texts.add("")
      out.starts.add(n)
    }
    out.types.add(END)
    out.texts.add("")
    out.starts.add(n)
    return out
  }
}

internal data class TimelinePeriod(
  val text: String,
  val events: MutableList<String>,
  val section: String,
  val sectionIndex: Int,
)

internal class TimelineModel(
  var title: String? = null,
  var accTitle: String? = null,
  var accDescr: String? = null,
  var direction: String = "LR",
  val sections: MutableList<String> = ArrayList(),
  val periods: MutableList<TimelinePeriod> = ArrayList(),
) {
  private var currentSection = ""

  fun applyDiagramTitle(text: String) {
    title = text
  }

  fun applyAccTitle(text: String) {
    accTitle = RE_LEAD_SPACE.matcher(text).replaceFirst("")
  }

  fun applyAccDescription(text: String) {
    accDescr = RE_NL_SPACE.matcher(text).replaceAll("\n")
  }

  fun addSection(text: String) {
    currentSection = text
    sections.add(text)
  }

  fun addTask(period: String, event: String = "") {
    periods.add(
      TimelinePeriod(
        text = period,
        events = if (event.isNotEmpty()) mutableListOf(event) else ArrayList(),
        section = currentSection,
        sectionIndex = sections.size - 1,
      ),
    )
  }

  fun addEvent(event: String) {
    val period = periods.lastOrNull()
      ?: throw PeleError("An event needs a time period before it.", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "timeline"))
    period.events.add(event)
  }

  companion object {
    private val RE_LEAD_SPACE = Pattern.compile("^\\s+")
    private val RE_NL_SPACE = Pattern.compile("\\n\\s+")
  }
}

private object TimelineParser {
  private const val STATEMENT =
    "'EOF', 'SPACE', 'NEWLINE', 'title', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'section', 'period', 'event'"

  fun parse(src: String, db: TimelineModel) {
    val tokens = TimelineTokens.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts

    fun fail(i: Int, expected: String): Nothing {
      val t = types[i]
      val got = if (t == TimelineTokens.END) "1" else TimelineTokens.NAMES[t]
      throw syntaxError("timeline", src, starts[i], "Expecting $expected, got '$got'")
    }

    val head = types[0]
    if (head != TimelineTokens.TIMELINE && head != TimelineTokens.TIMELINE_LR && head != TimelineTokens.TIMELINE_TD) {
      fail(0, "'timeline', 'timeline_lr', 'timeline_td'")
    }
    if (head != TimelineTokens.TIMELINE) {
      db.direction = if (head == TimelineTokens.TIMELINE_LR) "LR" else "TD"
    }

    var i = 1
    while (true) {
      val text = texts[i]
      when (types[i]) {
        TimelineTokens.NEWLINE -> {}
        TimelineTokens.TITLE -> db.applyDiagramTitle(text.substring(6))
        TimelineTokens.ACC_TITLE -> db.applyAccTitle(JsHelpers.jsTrim(texts[++i]))
        TimelineTokens.ACC_DESCR -> db.applyAccDescription(JsHelpers.jsTrim(texts[++i]))
        TimelineTokens.ACC_DESCR_MULTILINE_VALUE -> db.applyAccDescription(JsHelpers.jsTrim(text))
        TimelineTokens.SECTION -> db.addSection(text.substring(8))
        TimelineTokens.PERIOD -> db.addTask(text, "")
        TimelineTokens.EVENT -> db.addEvent(text.substring(2))
        TimelineTokens.EOF -> return
        else -> fail(i, STATEMENT)
      }
      i++
    }
  }
}

internal object TimelineDiagram : Diagram<TimelineModel> {
  override val type: DiagramType = DiagramType.TIMELINE

  private const val PAD_X = 12.0
  private const val PAD_Y = 8.0
  private const val MIN_TEXT = 152.0
  private const val MAX_TEXT = 216.0
  private const val EVENT_TEXT_TD = 264.0
  private const val GAP = 20.0
  private const val AXIS = 20.0
  private const val SPINE = 14.0
  private const val EVENT_GAP = 8.0
  private const val SECTION_GAP = 8.0
  private const val TAIL = 12.0
  private const val ON_COLOR = " fill=\"var(--_bg)\""
  private const val LINE = " fill=\"none\" stroke=\"var(--_b)\""

  private class Group(val section: Int, val periods: MutableList<Int> = ArrayList())

  private fun box(x: Double, y: Double, w: Double, h: Double, attrs: String): String =
    "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(h)}\"${Theme.rounded(attrs)}/>"

  override fun parse(source: String, config: Config, title: String?, lineOffset: Int, limits: ParseLimits): TimelineModel {
    val db = TimelineModel(title = title)
    TimelineParser.parse(source, db)
    return db
  }

  override fun render(model: TimelineModel, config: Config, options: RenderOptions): Rendered {
    if (model.direction == "TD") return draw(model, config, options, true)
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, down) }
  }

  private fun draw(model: TimelineModel, config: Config, options: RenderOptions, vertical: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val measurer: TextMeasurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val multicolor = (config["timeline"] as? Map<*, *>)?.get("disableMulticolor") != true
    val periods = model.periods
    val hasSections = model.sections.isNotEmpty()

    val groups = model.sections.indices.map { section -> Group(section) }.toMutableList()
    val leading = Group(-1)
    for (i in periods.indices) {
      val idx = periods[i].sectionIndex
      if (idx in groups.indices) groups[idx].periods.add(i) else leading.periods.add(i)
    }
    if (leading.periods.isNotEmpty()) groups.add(0, leading)

    val maxW = options.maxWidth
    val room = if (vertical && maxW != null && maxW > 0.0) maxW - 2.0 * pad else Double.POSITIVE_INFINITY
    val taken = AXIS + SPINE * 2.0 + 4.0 * PAD_X
    val periodText = min(MIN_TEXT, max(80.0, JsHelpers.jsRound((room - taken) * 0.38)))
    val eventText = min(EVENT_TEXT_TD, max(110.0, room - taken - periodText))
    var textW = periodText
    fun eventTextW(): Double = if (vertical) eventText else textW
    var periodLabels = periods.map { p -> Fit.plainLabel(p.text, measurer, size, textW) }
    var eventLabels = periods.map { p -> p.events.map { e -> Fit.plainLabel(e, measurer, small, eventTextW()) } }
    var widest = 0.0
    for (label in periodLabels) widest = max(widest, label.width)
    if (!vertical) {
      for (labels in eventLabels) for (label in labels) widest = max(widest, label.width)
    }
    var overflow = widest > textW
    if (vertical) {
      for (labels in eventLabels) {
        for (label in labels) {
          if (label.width > eventText) overflow = true
        }
      }
    }
    if (overflow) {
      textW = min(max(ceil(widest), periodText), if (room.isInfinite()) MAX_TEXT else periodText)
      periodLabels = periods.map { p -> Fit.fitLabel(p.text, measurer, size, textW) }
      eventLabels = periods.map { p -> p.events.map { e -> Fit.fitLabel(e, measurer, small, eventTextW()) } }
    }

    val lineHeight = JsHelpers.jsRound(size * 1.5)
    val colW = textW + 2.0 * PAD_X
    val eventW = eventTextW() + 2.0 * PAD_X
    fun chipHeight(label: Label): Double = max(label.height, lineHeight) + 2.0 * PAD_Y
    fun eventHeight(label: Label): Double = max(label.height, JsHelpers.jsRound(small * 1.5)) + 2.0 * PAD_Y
    fun seriesOf(group: Group, period: Int): Int? =
      if (group.section >= 0) group.section else if (hasSections) null else if (multicolor) period else 0

    fun colorOf(group: Group, period: Int): String {
      val series = seriesOf(group, period)
      return if (series == null) "var(--_m)" else Theme.seriesColor(series)
    }

    fun onColor(series: Int?): String {
      val ink = if (series == null) "" else PaletteContext.seriesInkFill(series)
      return ink.ifEmpty { ON_COLOR }
    }

    var hasEvents = false
    for (labels in eventLabels) if (labels.isNotEmpty()) hasEvents = true
    var slots = 0
    for (group in groups) slots += max(group.periods.size, 1)

    val pitch = colW + GAP
    val drawn = periods.isNotEmpty()
    val bodyW = if (vertical) {
      colW + when {
        hasEvents -> AXIS + SPINE * 2.0 + eventW
        drawn -> AXIS + TAIL
        else -> 0.0
      }
    } else if (slots > 0) {
      slots * pitch - GAP + (if (drawn) TAIL + Edges.ARROW else 0.0)
    } else {
      0.0
    }

    val title = Fit.fitLabel(model.title, measurer, size, max(bodyW, 320.0), TextStyle.BOLD)
    val titleH = if (title.height > 0.0) title.height + 16.0 else 0.0
    val width = max(bodyW, title.width)
    val left = pad + (width - bodyW) / 2.0
    val top = pad + titleH

    fun sectionLabel(group: Group, w: Double): Label =
      Fit.fitLabel(model.sections[group.section], measurer, size, w - 2.0 * PAD_X, TextStyle.BOLD)

    fun header(group: Group, label: Label, x: Double, y: Double, w: Double, h: Double): String =
      box(x, y, w, h, " fill=\"${Theme.seriesColor(group.section)}\"") +
        labelSvg(label, x + w / 2.0, y + h / 2.0, " font-weight=\"var(--_hw)\"" + onColor(group.section))

    fun periodSvg(i: Int, group: Group, color: String, x: Double, y: Double, h: Double): String =
      box(x, y, colW, h, " fill=\"$color\"") +
        labelSvg(periodLabels[i], x + colW / 2.0, y + h / 2.0, onColor(seriesOf(group, i)))

    val smallStr = JsHelpers.jsNumberString(small)
    fun eventSvg(label: Label, color: String, x: Double, y: Double, h: Double): String =
      "<g class=\"pele-node pele-event\">" +
        box(x, y, eventW, h, " fill=\"$color\" fill-opacity=\"0.16\"") +
        labelSvg(label, x + eventW / 2.0, y + h / 2.0, " font-size=\"$smallStr\"") +
        "</g>"

    fun dot(x: Double, y: Double, color: String): String =
      "<circle class=\"pele-dot\" cx=\"${num(x)}\" cy=\"${num(y)}\" r=\"4\" fill=\"$color\" stroke=\"var(--_bg)\" stroke-width=\"2\"/>"

    fun open(group: Group): String =
      if (group.section >= 0) {
        "<g class=\"pele-cluster pele-section\" data-id=\"${escText(JsHelpers.jsTrim(model.sections[group.section]))}\">"
      } else {
        ""
      }

    fun openPeriod(i: Int): String =
      "<g class=\"pele-node pele-period\" data-id=\"${escText(JsHelpers.jsTrim(periods[i].text))}\">"

    val body = StringBuilder()
    val height: Double

    if (vertical) {
      val axisX = left + colW + AXIS
      val spineX = axisX + SPINE
      val eventsX = spineX + SPINE
      var y = top
      for (group in groups) {
        body.append(open(group))
        if (group.section >= 0) {
          val label = sectionLabel(group, bodyW)
          val h = chipHeight(label)
          body.append(header(group, label, left, y, bodyW, h))
          y += h + SECTION_GAP + 4.0
        }
        for (i in group.periods) {
          val color = colorOf(group, i)
          val h = chipHeight(periodLabels[i])
          val first = if (eventLabels[i].isNotEmpty()) eventHeight(eventLabels[i][0]) else h
          val cy = y + max(h, first) / 2.0
          val d = StringBuilder("M${num(left + colW)},${num(cy)}H${num(axisX)}")
          val cards = StringBuilder()
          var ey = cy - first / 2.0
          var last = cy
          for (label in eventLabels[i]) {
            val eh = eventHeight(label)
            last = ey + eh / 2.0
            d.append("M${num(spineX)},${num(last)}H${num(eventsX)}")
            cards.append(eventSvg(label, color, eventsX, ey, eh))
            ey += eh + EVENT_GAP
          }
          if (cards.isNotEmpty()) d.append("M${num(axisX)},${num(cy)}H${num(spineX)}V${num(last)}")
          body.append(openPeriod(i))
            .append(periodSvg(i, group, color, left, cy - h / 2.0, h))
            .append("<path class=\"pele-edge\" d=\"$d\"$LINE/>")
            .append(dot(axisX, cy, color))
            .append(cards)
            .append("</g>")
          y = max(cy + h / 2.0, ey - EVENT_GAP) + GAP
        }
        if (group.periods.isEmpty()) y += GAP - SECTION_GAP - 4.0
        if (group.section >= 0) body.append("</g>")
      }
      if (groups.isNotEmpty()) y -= GAP
      var bodyStr = body.toString()
      if (drawn) {
        val tip = y + TAIL + Edges.ARROW
        bodyStr =
          "<path class=\"pele-axis\" d=\"M${num(axisX)},${num(top)}V${num(tip - Edges.ARROW + 1.0)}\" fill=\"none\" stroke=\"var(--_l)\"/>" +
          Edges.marker("arrow_point", axisX, tip, 0.0, 1.0, "var(--_l)") +
          bodyStr
        y = tip
      }
      height = y + pad
      body.setLength(0)
      body.append(bodyStr)
    } else {
      var headerH = 0.0
      val sectionLabels = groups.map { group ->
        if (group.section < 0) {
          null
        } else {
          val label = sectionLabel(group, max(group.periods.size, 1) * pitch - GAP)
          headerH = max(headerH, chipHeight(label))
          label
        }
      }
      var chipH = 0.0
      for (label in periodLabels) chipH = max(chipH, chipHeight(label))
      val periodsY = top + (if (hasSections) headerH + SECTION_GAP else 0.0)
      val axisY = periodsY + chipH + (if (chipH > 0.0) AXIS else 0.0)
      val eventsY = axisY + AXIS
      var bottom = if (drawn) axisY + TAIL else top + headerH
      var slot = 0
      groups.forEachIndexed { g, group ->
        val span = max(group.periods.size, 1)
        val gx = left + slot * pitch
        body.append(open(group))
        val label = sectionLabels[g]
        if (label != null) body.append(header(group, label, gx, top, span * pitch - GAP, headerH))
        group.periods.forEachIndexed { k, i ->
          val color = colorOf(group, i)
          val x = gx + k * pitch
          val cx = x + colW / 2.0
          val d = StringBuilder("M${num(cx)},${num(periodsY + chipH)}V${num(if (eventLabels[i].isNotEmpty()) eventsY else axisY)}")
          val cards = StringBuilder()
          var ey = eventsY
          for (eventLabel in eventLabels[i]) {
            val eh = eventHeight(eventLabel)
            if (ey > eventsY) d.append("M${num(cx)},${num(ey - EVENT_GAP)}V${num(ey)}")
            cards.append(eventSvg(eventLabel, color, x, ey, eh))
            ey += eh + EVENT_GAP
          }
          bottom = max(bottom, ey - EVENT_GAP)
          body.append(openPeriod(i))
            .append(periodSvg(i, group, color, x, periodsY, chipH))
            .append("<path class=\"pele-edge\" d=\"$d\"$LINE/>")
            .append(dot(cx, axisY, color))
            .append(cards)
            .append("</g>")
        }
        if (group.section >= 0) body.append("</g>")
        slot += span
      }
      if (drawn) {
        val tip = left + bodyW
        val axis =
          "<path class=\"pele-axis\" d=\"M${num(left)},${num(axisY)}H${num(tip - Edges.ARROW + 1.0)}\" fill=\"none\" stroke=\"var(--_l)\"/>" +
            Edges.marker("arrow_point", tip, axisY, 1.0, 0.0, "var(--_l)")
        body.insert(0, axis)
      }
      height = bottom + pad
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val totalHeight = ceil(max(height, pad * 2.0)).toInt()
    val content =
      labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        body.toString()

    return Rendered(
      svg = Root.svgDocument("timeline", totalWidth, totalHeight, size, options, Accessible(model.accTitle, model.accDescr), content),
      width = totalWidth,
      height = totalHeight,
      links = ArrayList(),
    )
  }
}
