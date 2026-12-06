package io.pele.diagrams.journey

import io.pele.detect.DiagramType
import io.pele.diagrams.common.Fit
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.Scan
import io.pele.diagrams.common.ScanTokens
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars
import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal class JourneyTask(
  val task: String,
  val score: Double,
  val people: List<String>,
  val section: String,
)

internal class JourneyDb : DiagramModel {
  override val type: DiagramType = DiagramType.JOURNEY
  var title: String? = null
  var accTitle: String? = null
  var accDescr: String? = null
  val sections: MutableList<String> = ArrayList()
  val tasks: MutableList<JourneyTask> = ArrayList()
  private var currentSection = ""

  fun applyDiagramTitle(text: String) {
    title = text
  }

  fun applyAccTitle(text: String) {
    accTitle = RE_LEAD_WS.matcher(text).replaceFirst("")
  }

  fun applyAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  fun addSection(text: String) {
    currentSection = text
    sections.add(text)
  }

  fun addTask(task: String, data: String) {
    val pieces = data.substring(1).split(':')
    val people = if (pieces.size == 1) emptyList() else pieces[1].split(',').map { JsHelpers.jsTrim(it) }
    tasks.add(JourneyTask(task, JsHelpers.jsNumber(pieces[0]), people, currentSection))
  }

  fun actors(): List<String> = journeyActors(tasks)

  companion object {
    private val RE_LEAD_WS = Pattern.compile("^\\s+")
    private val RE_NL_WS = Pattern.compile("\\n\\s+")

    fun journeyActors(tasks: List<JourneyTask>): List<String> {
      val names = HashSet<String>()
      for (task in tasks) {
        for (name in task.people) names.add(name)
      }
      return names.sorted()
    }
  }
}

private object JourneyT {
  const val END = 0
  const val EOF = 1
  const val INVALID = 2
  const val NEWLINE = 3
  const val JOURNEY = 4
  const val TITLE = 5
  const val ACC_TITLE = 6
  const val ACC_TITLE_VALUE = 7
  const val ACC_DESCR = 8
  const val ACC_DESCR_VALUE = 9
  const val ACC_DESCR_MULTILINE_VALUE = 10
  const val SECTION = 11
  const val TASK_NAME = 12
  const val TASK_DATA = 13
  const val COLON = 14
}

private val JOURNEY_TOKEN_NAMES = arrayOf(
  "\$end",
  "EOF",
  "INVALID",
  "NEWLINE",
  "journey",
  "title",
  "acc_title",
  "acc_title_value",
  "acc_descr",
  "acc_descr_value",
  "acc_descr_multiline_value",
  "section",
  "taskName",
  "taskData",
  ":",
)

private const val JOURNEY_STATEMENT =
  "'EOF', 'SPACE', 'NEWLINE', 'title', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'section', 'taskName'"

internal object JourneyDiagram : Diagram<JourneyDb> {
  override val type: DiagramType = DiagramType.JOURNEY

  private const val PAD_X = 10.0
  private const val PAD_Y = 8.0
  private const val MIN_TEXT = 124.0
  private const val MAX_TEXT = 200.0
  private const val GAP = 12.0
  private const val BAND_PAD = 6.0
  private const val GUTTER = 24.0
  private const val LEVEL = 26.0
  private const val FACE = 11.0
  private const val DOT = 5.0
  private const val DOT_STEP = 13.0
  private const val LEGEND_GAP = 20.0
  private const val EYES = "<circle cx=\"-3.6\" cy=\"-2.8\" r=\"1.3\"/><circle cx=\"3.6\" cy=\"-2.8\" r=\"1.3\"/>"
  private val MOUTHS = mapOf(
    "happy" to "M-5,2A6,6 0 0 0 5,2",
    "neutral" to "M-4.5,4.5H4.5",
    "sad" to "M-5,6.5A6,6 0 0 1 5,6.5",
  )

  private fun textEnd(src: String, from: Int, colon: Boolean): Int {
    val n = src.length
    var e = from
    while (e < n) {
      val c = src[e].code
      if (c == 35 || c == 10 || c == 59 || (colon && c == 58)) break
      e++
    }
    return e
  }

  private fun tokenize(src: String): ScanTokens {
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
        emit(JourneyT.NEWLINE, e)
        continue
      }
      if (Scan.keywordAt(src, p, "journey") && !Chars.isWord(JsHelpers.charCodeAt(src, p + 7))) {
        emit(JourneyT.JOURNEY, p + 7)
        continue
      }
      if (Scan.keywordAt(src, p, "title")) {
        e = p + 5
        while (JsHelpers.charCodeAt(src, e) != 10 && Chars.isSpace(JsHelpers.charCodeAt(src, e))) e++
        if (e == n || JsHelpers.charCodeAt(src, e) == 10) {
          p = e
          continue
        }
        val sep = JsHelpers.charCodeAt(src, p + 5)
        if (sep != 13 && Chars.isSpace(sep)) {
          e = textEnd(src, p + 6, false)
          if (e > p + 6) {
            emit(JourneyT.TITLE, e)
            continue
          }
        }
      }
      e = Scan.accessibility(src, p, out, JourneyT.ACC_TITLE)
      if (e != p) {
        p = e
        continue
      }
      if (Scan.keywordAt(src, p, "section") && Chars.isSpace(JsHelpers.charCodeAt(src, p + 7))) {
        e = textEnd(src, p + 8, true)
        if (e > p + 8) {
          emit(JourneyT.SECTION, e)
          continue
        }
      }
      if (c == 58) {
        e = textEnd(src, p + 1, false)
        if (e > p + 1) emit(JourneyT.TASK_DATA, e) else emit(JourneyT.COLON, p + 1)
      } else if (c == 59) {
        emit(JourneyT.INVALID, p + 1)
      } else {
        emit(JourneyT.TASK_NAME, textEnd(src, p + 1, true))
      }
    }
    if (out.starts.isEmpty() || out.starts.last() < n) emit(JourneyT.EOF, n)
    emit(JourneyT.END, n)
    return out
  }

  private fun parseJourney(src: String, db: JourneyDb) {
    val tok = tokenize(src)
    val types = tok.types
    val texts = tok.texts
    val starts = tok.starts
    fun fail(i: Int, expected: String): Nothing {
      val got = if (types[i] == JourneyT.END) "1" else JOURNEY_TOKEN_NAMES[types[i]]
      throw syntaxError("journey", src, starts[i], "Expecting $expected, got '$got'")
    }
    if (types[0] != JourneyT.JOURNEY) fail(0, "'journey'")
    var i = 1
    while (true) {
      val text = texts[i]
      when (types[i]) {
        JourneyT.NEWLINE -> {}
        JourneyT.TITLE -> db.applyDiagramTitle(text.substring(6))
        JourneyT.ACC_TITLE -> db.applyAccTitle(JsHelpers.jsTrim(texts[++i]))
        JourneyT.ACC_DESCR -> db.applyAccDescription(JsHelpers.jsTrim(texts[++i]))
        JourneyT.ACC_DESCR_MULTILINE_VALUE -> db.applyAccDescription(JsHelpers.jsTrim(text))
        JourneyT.SECTION -> db.addSection(text.substring(8))
        JourneyT.TASK_NAME -> {
          if (types[++i] != JourneyT.TASK_DATA) fail(i, "'taskData'")
          db.addTask(text, texts[i])
        }
        JourneyT.EOF -> return
        else -> fail(i, JOURNEY_STATEMENT)
      }
      i++
    }
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): JourneyDb {
    val db = JourneyDb()
    db.title = title
    parseJourney(source, db)
    return db
  }

  private fun face(x: Double, y: Double, mood: String): String =
    "<g class=\"pele-face pele-face-$mood\" transform=\"translate(${num(x)},${num(y)})\">" +
      "<circle r=\"${FACE.toInt()}\" fill=\"var(--_bg)\" stroke=\"var(--_l)\"/>" +
      "<g fill=\"var(--_l)\">$EYES</g>" +
      "<path d=\"${MOUTHS[mood]}\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\"/>" +
      "</g>"

  override fun render(model: JourneyDb, config: Config, options: RenderOptions): Rendered {
    return FitWidth.turnToFit(options) { down -> draw(model, config, options, down) }
  }

  private class LegendEntry(val name: String, val label: Label, val x: Double, val y: Double, val h: Double)
  private class SectionRun(val start: Int, val count: Int, val label: Label?)

  private fun draw(model: JourneyDb, config: Config, options: RenderOptions, down: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val tiny = JsHelpers.jsRoundLong(size * 0.75)
    val tinyD = tiny.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    if (down) return verticalJourney(model, options)

    val tasks = model.tasks
    val n = tasks.size
    val names = model.actors().filter { it.isNotEmpty() }
    val actor = HashMap<String, Int>(names.size)
    names.forEachIndexed { idx, name -> actor[name] = idx }

    var textW = MIN_TEXT
    var labels = tasks.map { Fit.plainLabel(it.task, measurer, smallD, textW) }
    var widest = 0.0
    for (label in labels) widest = max(widest, label.width)
    if (widest > textW) {
      textW = min(ceil(widest), MAX_TEXT)
      labels = tasks.map { Fit.fitLabel(it.task, measurer, smallD, textW) }
    }

    val cardW = textW + 2.0 * PAD_X
    val pitch = cardW + GAP
    val plotW = if (n > 0) n * pitch - GAP else 0.0
    val lineH = JsHelpers.jsRound(smallD * 1.5)
    val limit = max(plotW, 240.0)
    val legend = ArrayList<LegendEntry>()
    var legendW = 0.0
    var legendH = 0.0
    var lx = 0.0
    for (name in names) {
      val label = Fit.fitLabel(name, measurer, smallD, limit - 2.0 * DOT - 6.0)
      val w = 2.0 * DOT + 6.0 + label.width
      if (lx > 0.0 && lx + w > limit) {
        lx = 0.0
        legendH += 4.0
      }
      val y = if (lx > 0.0) legend.last().y else legendH
      val h = max(label.height, lineH)
      legend.add(LegendEntry(name, label, lx, y, h))
      legendW = max(legendW, lx + w)
      legendH = max(legendH, y + h)
      lx += w + LEGEND_GAP
    }

    val bodyW = if (n > 0) GUTTER + plotW else 0.0
    val title = Fit.fitLabel(model.title, measurer, size, max(bodyW, 320.0), TextStyle.BOLD)
    val titleH = if (title.height > 0.0) title.height + 16.0 else 0.0
    val finalWidth = max(bodyW, max(title.width, if (n > 0) GUTTER + legendW else 0.0))
    val left = pad + (finalWidth - bodyW) / 2.0 + GUTTER
    val top = pad + titleH

    val runs = ArrayList<SectionRun>()
    var bandH = 0.0
    run {
      var i = 0
      while (i < n) {
        var end = i + 1
        while (end < n && tasks[end].section == tasks[i].section) end++
        var label: Label? = null
        if (tasks[i].section.isNotEmpty()) {
          label = Fit.fitLabel(tasks[i].section, measurer, smallD, (end - i) * pitch - GAP - 2.0 * PAD_X, TextStyle.BOLD)
          bandH = max(bandH, max(label.height, lineH) + 2.0 * BAND_PAD)
        }
        runs.add(SectionRun(i, end - i, label))
        i = end
      }
    }

    var textH = lineH
    for (label in labels) textH = max(textH, label.height)
    val dotsH = if (names.isNotEmpty()) 2.0 * DOT + 6.0 else 0.0
    val cardH = textH + dotsH + 2.0 * PAD_Y
    val cardsY = top + (if (bandH > 0.0) bandH + BAND_PAD else 0.0)
    val chartTop = cardsY + cardH + FACE + 16.0
    val chartBottom = chartTop + 4.0 * LEVEL
    val right = left + plotW
    val body = StringBuilder()
    var bottom = top

    if (n > 0) {
      val grid = StringBuilder()
      val scale = StringBuilder()
      for (score in 5 downTo 1) {
        val y = chartTop + (5 - score) * LEVEL
        grid.append("M${num(left - 6.0)},${num(y)}H${num(right)}")
        scale.append("<text x=\"${num(left - 12.0)}\" y=\"${num(y + tinyD * 0.35)}\">$score</text>")
      }
      body
        .append("<path class=\"pele-grid\" d=\"$grid\" fill=\"none\" stroke=\"var(--_a)\"/>")
        .append("<g class=\"pele-scale\" font-size=\"$tiny\" text-anchor=\"end\" fill=\"var(--_m)\">$scale</g>")

      val line = StringBuilder()
      val stems = StringBuilder()
      val faces = StringBuilder()
      val cards = ArrayList<String>(n)

      tasks.forEachIndexed { i, task ->
        val x = left + i * pitch
        val cx = x + cardW / 2.0
        val score = task.score
        val level = if (score.isNaN()) 3.0 else min(5.0, max(1.0, score))
        val y = chartTop + (5.0 - level) * LEVEL
        line.append(if (i == 0) "M" else "L").append("${num(cx)},${num(y)}")
        stems.append("M${num(cx)},${num(cardsY + cardH)}V${num(y - FACE)}")
        val mood = when {
          score > 3.0 -> "happy"
          score < 3.0 -> "sad"
          else -> "neutral"
        }
        faces.append(face(cx, y, mood))
        val dots = StringBuilder()
        val people = task.people.filter { it.isNotEmpty() }
        val step = min(DOT_STEP, (cardW - 2.0 * PAD_X - 2.0 * DOT) / max(people.size - 1, 1))
        people.forEachIndexed { k, name ->
          dots
            .append("<circle class=\"pele-actor\" cx=\"${num(cx + (k - (people.size - 1) / 2.0) * step)}\" cy=\"${num(cardsY + cardH - PAD_Y - DOT)}\" r=\"${DOT.toInt()}\" fill=\"${Theme.seriesColor(actor[name] ?: 0)}\" stroke=\"var(--_s)\">")
            .append("<title>${escText(name)}</title></circle>")
        }
        cards.add(
          "<g class=\"pele-node pele-task\" data-id=\"${escText(JsHelpers.jsTrim(task.task))}\">" +
            "<rect x=\"${num(x)}\" y=\"${num(cardsY)}\" width=\"${num(cardW)}\" height=\"${num(cardH)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>" +
            labelSvg(labels[i], cx, cardsY + PAD_Y + textH / 2.0, " font-size=\"$small\"") +
            dots +
            "</g>",
        )
      }
      body.append("<path class=\"pele-stems\" d=\"$stems\" fill=\"none\" stroke=\"var(--_b)\" stroke-dasharray=\"2 3\"/>")
      if (n > 1) body.append("<path class=\"pele-edge\" d=\"$line\" fill=\"none\" stroke=\"var(--_l)\" stroke-linejoin=\"round\"/>")
      body.append(faces)

      for (run in runs) {
        val members = StringBuilder()
        for (idx in run.start until run.start + run.count) members.append(cards[idx])
        if (run.label == null) {
          body.append(members)
          continue
        }
        val x = left + run.start * pitch
        val w = run.count * pitch - GAP
        body
          .append("<g class=\"pele-cluster pele-section\" data-id=\"${escText(JsHelpers.jsTrim(tasks[run.start].section))}\">")
          .append("<rect x=\"${num(x)}\" y=\"${num(top)}\" width=\"${num(w)}\" height=\"${num(bandH)}\" fill=\"var(--_a)\"${Theme.ROUNDED}/>")
          .append(labelSvg(run.label, x + w / 2.0, top + bandH / 2.0, " font-size=\"$small\" font-weight=\"var(--_hw)\""))
          .append(members)
          .append("</g>")
      }

      bottom = chartBottom + FACE
      if (legend.isNotEmpty()) {
        val x0 = left + (plotW - legendW) / 2.0
        val y0 = bottom + 16.0
        val items = StringBuilder()
        for (item in legend) {
          val cy = y0 + item.y + item.h / 2.0
          items
            .append("<g class=\"pele-legend-item\" data-id=\"${escText(item.name)}\">")
            .append("<circle cx=\"${num(x0 + item.x + DOT)}\" cy=\"${num(cy)}\" r=\"${DOT.toInt()}\" fill=\"${Theme.seriesColor(actor[item.name] ?: 0)}\"/>")
            .append(labelSvg(item.label, x0 + item.x + 2.0 * DOT + 6.0 + item.label.width / 2.0, cy, ""))
            .append("</g>")
        }
        body.append("<g class=\"pele-legend\" font-size=\"$small\">$items</g>")
        bottom = y0 + legendH
      }
    }

    val totalWidth = ceil(finalWidth + 2.0 * pad).toInt()
    val totalHeight = ceil(max(bottom, pad) + pad).toInt()
    val content =
      labelSvg(title, pad + finalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        body
    val svg = Root.svgDocument(
      type = "journey",
      width = totalWidth,
      height = totalHeight,
      fontSize = size,
      options = options,
      acc = Accessible(model.accTitle, model.accDescr),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = totalHeight, links = mutableListOf())
  }

  private fun verticalJourney(model: JourneyDb, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRoundLong(size * 0.875)
    val smallD = small.toDouble()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val room = max(140.0, (options.maxWidth ?: 320.0) - 2.0 * pad)
    val title = Fit.fitLabel(model.title, measurer, size, room, TextStyle.BOLD)
    val names = JourneyDb.journeyActors(model.tasks).filter { it.isNotEmpty() }
    val actors = HashMap<String, Int>(names.size)
    names.forEachIndexed { idx, name -> actors[name] = idx }
    var y = pad + (if (title.height != 0.0) title.height + 16.0 else 0.0)
    var section: String? = null
    val body = StringBuilder()
    var width = title.width

    model.tasks.forEachIndexed { index, task ->
      if (task.section != section) {
        section = task.section
        val head = Fit.fitLabel(section, measurer, size, room - 16.0, TextStyle.BOLD)
        if (head.height != 0.0) {
          body.append(labelSvg(head, pad + 8.0 + head.width / 2.0, y + head.height / 2.0, " class=\"pele-cluster-label\" font-weight=\"var(--_hw)\""))
          width = max(width, head.width + 16.0)
          y += head.height + 8.0
        }
      }
      val label = Fit.fitLabel(task.task, measurer, smallD, room - 72.0)
      val people = task.people.filter { it.isNotEmpty() }.map { name -> name to Fit.fitLabel(name, measurer, smallD, room - 44.0) }
      val textH = max(label.height, 42.0)
      var h = 2.0 * PAD_Y + textH
      for ((_, plabel) in people) h += max(16.0, plabel.height) + 4.0
      val w = max(room, label.width + 72.0)
      body
        .append("<g class=\"pele-node pele-journey-step\" data-id=\"$index\">")
        .append("<rect x=\"${num(pad)}\" y=\"${num(y)}\" width=\"${num(w)}\" height=\"${num(h)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.ROUNDED}/>")
        .append(labelSvg(label, pad + PAD_X + label.width / 2.0, y + PAD_Y + label.height / 2.0, " class=\"pele-label\""))
      val cx = pad + w - 28.0
      val mood = when {
        task.score > 3.0 -> "happy"
        task.score < 3.0 -> "sad"
        else -> "neutral"
      }
      body.append(face(cx, y + PAD_Y + FACE, mood))
      if (!task.score.isNaN()) {
        body.append("<text class=\"pele-journey-score\" x=\"${num(cx)}\" y=\"${num(y + PAD_Y + 2.0 * FACE + smallD)}\" font-size=\"$small\" text-anchor=\"middle\">${num(min(5.0, max(1.0, task.score)))}</text>")
      }
      var py = y + PAD_Y + textH + 4.0
      for ((name, plabel) in people) {
        val ph = max(16.0, plabel.height)
        body
          .append("<circle class=\"pele-actor\" cx=\"${num(pad + 16.0)}\" cy=\"${num(py + ph / 2.0)}\" r=\"${DOT.toInt()}\" fill=\"${Theme.seriesColor(actors[name] ?: 0)}\"/>")
          .append(labelSvg(plabel, pad + 28.0 + plabel.width / 2.0, py + ph / 2.0, " class=\"pele-journey-actor\" font-size=\"$small\""))
        py += ph + 4.0
      }
      body.append("</g>")
      y += h
      if (index + 1 < model.tasks.size) {
        body.append("<path class=\"pele-edge\" d=\"M${num(pad + w / 2.0)},${num(y)}v16\" fill=\"none\" stroke=\"var(--_l)\"/>")
      }
      y += 16.0
      width = max(width, w)
    }

    val totalWidth = ceil(width + 2.0 * pad).toInt()
    val height = ceil(max(pad + title.height, y - (if (model.tasks.isNotEmpty()) 16.0 else 0.0)) + pad).toInt()
    val content = labelSvg(title, totalWidth / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") + body
    val svg = Root.svgDocument(
      type = "journey",
      width = totalWidth,
      height = height,
      fontSize = size,
      options = options,
      acc = Accessible(model.accTitle, model.accDescr),
      content = content,
    )
    return Rendered(svg = svg, width = totalWidth, height = height, links = mutableListOf())
  }
}
