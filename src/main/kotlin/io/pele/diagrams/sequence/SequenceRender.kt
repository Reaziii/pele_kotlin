package io.pele.diagrams.sequence

import io.pele.diagrams.common.FitWidth.tighten
import io.pele.diagrams.common.FitWidth.titleRoom
import io.pele.diagrams.common.LiteralLabel.breakLabel
import io.pele.svg.Accessible
import io.pele.svg.Edges
import io.pele.svg.Edges.marker
import io.pele.svg.Ink.ink
import io.pele.svg.Root.svgDocument
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.TitleSvg.titleLabel
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.MonospacePart
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers.jsNumberString
import io.pele.util.JsHelpers.jsRound
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal object SequenceRender {
  private object Head {
    const val None = 0
    const val Arrow = 1
    const val Cross = 2
    const val Open = 3
    const val HalfSolid = 4
    const val HalfStick = 5
  }

  private class LineStyle(
    val dotted: Boolean,
    val head: Int,
    val atStart: Boolean,
    val atEnd: Boolean,
    val bottom: Boolean,
  )

  private val STYLES = arrayOfNulls<LineStyle>(65).apply {
    fun style(type: Int, dotted: Boolean, head: Int, ends: Int = 1, bottom: Boolean = false) {
      this[type] = LineStyle(dotted, head, ends != 1, ends != 0, bottom)
    }
    style(LineType.SOLID, false, Head.Arrow)
    style(LineType.DOTTED, true, Head.Arrow)
    style(LineType.SOLID_CROSS, false, Head.Cross)
    style(LineType.DOTTED_CROSS, true, Head.Cross)
    style(LineType.SOLID_OPEN, false, Head.None)
    style(LineType.DOTTED_OPEN, true, Head.None)
    style(LineType.SOLID_POINT, false, Head.Open)
    style(LineType.DOTTED_POINT, true, Head.Open)
    style(LineType.BIDIRECTIONAL_SOLID, false, Head.Arrow, 2)
    style(LineType.BIDIRECTIONAL_DOTTED, true, Head.Arrow, 2)
    for (dotted in booleanArrayOf(false, true)) {
      val d = if (dotted) 10 else 0
      style(LineType.SOLID_TOP + d, dotted, Head.HalfSolid)
      style(LineType.SOLID_BOTTOM + d, dotted, Head.HalfSolid, 1, true)
      style(LineType.STICK_TOP + d, dotted, Head.HalfStick)
      style(LineType.STICK_BOTTOM + d, dotted, Head.HalfStick, 1, true)
      style(LineType.SOLID_ARROW_TOP_REVERSE + d, dotted, Head.HalfSolid, 0)
      style(LineType.SOLID_ARROW_BOTTOM_REVERSE + d, dotted, Head.HalfSolid, 0, true)
      style(LineType.STICK_ARROW_TOP_REVERSE + d, dotted, Head.HalfStick, 0)
      style(LineType.STICK_ARROW_BOTTOM_REVERSE + d, dotted, Head.HalfStick, 0, true)
    }
  }

  private val FRAME_KIND = mapOf(
    LineType.LOOP_START to "loop",
    LineType.ALT_START to "alt",
    LineType.OPT_START to "opt",
    LineType.PAR_START to "par",
    LineType.PAR_OVER_START to "par",
    LineType.CRITICAL_START to "critical",
    LineType.BREAK_START to "break",
    LineType.RECT_START to "rect",
  )

  private const val MSG_PAD = 12.0
  private const val SELF_W = 28.0
  private const val SELF_H = 22.0
  private const val ACT_W = 10.0
  private const val ACT_STEP = 4.0
  private const val ACT_MIN = 14.0
  private const val NOTE_GAP = 10.0
  private const val NOTE_OVER = 16.0
  private const val FRAME_PAD = 20.0
  private const val FRAME_NEST = 10.0
  private const val TAB_H = 20.0
  private const val FRAME_TEXT = 240.0
  private const val BADGE_H = 16.0
  private const val CENTRAL_R = 4.0
  private const val DASH = " stroke-dasharray=\"4 4\""

  class Numbering(
    val index: DoubleArray,
    val shown: BooleanArray,
    val visible: Boolean,
  )

  fun isLineMessage(type: Int?): Boolean = type != null && type in STYLES.indices && STYLES[type] != null

  fun numberMessages(messages: List<SeqMessage>, always: Boolean): Numbering {
    val index = DoubleArray(messages.size)
    val shown = BooleanArray(messages.size)
    var current = 1.0
    var step = 1.0
    var visible = false
    for (i in messages.indices) {
      val m = messages[i]
      index[i] = Double.NaN
      shown[i] = false
      if (m.type == LineType.AUTONUMBER) {
        val spec = m.message as SeqNumbering
        if (spec.start != null && spec.start != 0.0 && !spec.start.isNaN()) current = spec.start
        if (spec.step != null && spec.step != 0.0 && !spec.step.isNaN()) step = spec.step
        visible = spec.visible
      } else if (isLineMessage(m.type)) {
        index[i] = current
        shown[i] = visible || always
        current = jsRound((current + step) * 100.0) / 100.0
      }
    }
    return Numbering(index, shown, visible)
  }

  private class Column(
    val id: String,
    val actor: SeqActor,
    val kind: String,
    val label: Label,
    val size: ActorSize,
    var x: Double = 0.0,
    val createAt: Int,
    val destroyAt: Int,
    var top: Double = 0.0,
    var lifeStart: Double = 0.0,
    var lifeEnd: Double = -1.0,
    val activations: MutableList<Double> = ArrayList(),
  )

  private object V {
    const val Line = 0
    const val Self = 1
    const val Note = 2
  }

  private class View(
    val kind: Int,
    val a: Int,
    val b: Int,
    var label: Label,
    var x: Double = 0.0,
    var w: Double = 0.0,
  )

  private class Frame(
    val kind: String,
    var x0: Double = Double.POSITIVE_INFINITY,
    var x1: Double = Double.NEGATIVE_INFINITY,
    var top: Double = 0.0,
    var title: Label = LabelLayout.EMPTY,
    var tabW: Double = 0.0,
    val fill: String = "",
    val dividers: MutableList<Int> = ArrayList(),
    val dividerY: MutableList<Double> = ArrayList(),
    val dividerLabels: MutableList<Label> = ArrayList(),
  )

  private class BoxRun(
    val box: SeqBox,
    val first: Int,
    var last: Int,
    val title: Label,
    var grow: Double = 0.0,
  )

  private fun option(conf: Config, key: String, fallback: Double): Double {
    val value = conf[key]
    if (value is Number) {
      val d = value.toDouble()
      if (d >= 0.0 && d <= 2000.0) return d
    }
    return fallback
  }

  private fun half(x: Double, y: Double, dir: Double, up: Double, stick: Boolean, color: String): String {
    val bx = num(x - dir * Edges.ARROW)
    return if (stick) {
      "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L$bx,${num(y + up * 5.0)}\"/>"
    } else {
      "<path class=\"pele-marker\" d=\"M${num(x)},${num(y)}L$bx,${num(y + up * 4.5)}V${num(y)}Z\" fill=\"$color\" stroke=\"none\"/>"
    }
  }

  private fun head(type: Int, x: Double, y: Double, dir: Double, up: Double, color: String): String = when (type) {
    Head.Arrow -> marker("arrow_point", x, y, dir, 0.0, color)
    Head.Cross -> marker("arrow_cross", x, y, dir, 0.0, color)
    Head.Open -> "<path class=\"pele-marker\" d=\"M${num(x - dir * Edges.ARROW)},${num(y - 4.5)}L${num(x)},${num(y)}L${num(x - dir * Edges.ARROW)},${num(y + 4.5)}\" stroke-linejoin=\"round\"/>"
    Head.HalfSolid -> half(x, y, dir, up, false, color)
    Head.HalfStick -> half(x, y, dir, up, true, color)
    else -> ""
  }

  private fun trim(type: Int): Double = when (type) {
    Head.Arrow -> Edges.ARROW - 1.0
    Head.Cross -> 4.0
    else -> 0.0
  }

  fun renderSequence(db: SeqDb, config: Config, options: RenderOptions): Rendered =
    tighten(options) { tight -> draw(db, config, options, tight) }

  private fun draw(
    db: SeqDb,
    config: Config,
    options: RenderOptions,
    tight: Boolean,
    hold: Double = 0.0,
    byNeed: Boolean = true,
  ): Rendered {
    @Suppress("UNCHECKED_CAST")
    val conf: Config = (config["sequence"] as? Map<*, *> as? Config) ?: emptyMap()
    val size = options.fontSize ?: 16.0
    val small = jsRound(size * 0.875)
    val tiny = jsRound(size * 0.75)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val monospaced = options.monospace?.contains(MonospacePart.MESSAGES) == true
    val messageMeasurer = if (monospaced) {
      TextMeasurer { t, s, style -> measurer.width(t, s, style or TextStyle.MONO) }
    } else {
      measurer
    }
    val icons = options.icons
    val pad = options.padding ?: 8.0
    val mirror = conf["mirrorActors"] != false
    val rightAngles = conf["rightAngles"] == true
    val actorMargin = min(option(conf, "actorMargin", 40.0), if (tight) 8.0 else Double.POSITIVE_INFINITY)
    val minW = min(option(conf, "width", 64.0), if (tight) 48.0 else Double.POSITIVE_INFINITY)
    val minH = option(conf, "height", jsRound(size * 1.5) + 20.0)
    val wrapW = min(
      option(conf, "width", 160.0),
      if (tight) max(32.0, ((options.maxWidth ?: 320.0) - 2.0 * pad) / max(1, db.actors.size) - actorMargin - 24.0) else Double.POSITIVE_INFINITY,
    )
    val msgGap = max(4.0, 14.0 + option(conf, "messageMargin", 35.0) - 35.0)
    val notePad = min(option(conf, "noteMargin", 10.0), if (tight) 6.0 else Double.POSITIVE_INFINITY)
    val boxPad = min(option(conf, "boxMargin", 10.0), if (tight) 6.0 else Double.POSITIVE_INFINITY)
    val align = when (conf["messageAlign"]) {
      "left" -> -1
      "right" -> 1
      else -> 0
    }

    val msgPad = if (tight) 6.0 else MSG_PAD
    val noteOver = if (tight) 8.0 else NOTE_OVER
    val framePad = if (tight) 12.0 else FRAME_PAD
    val frameNest = if (tight) 6.0 else FRAME_NEST
    val messages = db.messages
    val count = messages.size
    val numbering = numberMessages(messages, conf["showSequenceNumbers"] == true)

    fun text(raw: String?, fontSize: Double, wrap: Boolean, width: Double = wrapW, by: TextMeasurer = measurer): Label {
      val label = layoutLabel(raw, false, by, fontSize, if (tight || wrap) width else Double.POSITIVE_INFINITY)
      return if (tight) breakLabel(label, by, max(120.0, width)) else label
    }

    fun messageText(raw: String, wrap: Boolean, width: Double = wrapW): Label = text(raw, small, wrap, width, messageMeasurer)

    val used: HashSet<String?>? = if (conf["hideUnusedParticipants"] == true) {
      HashSet<String?>().apply {
        for (m in messages) {
          add(m.from)
          add(m.to)
        }
      }
    } else {
      null
    }

    val nextLine = IntArray(count + 1)
    nextLine[count] = -1
    for (i in count - 1 downTo 0) {
      nextLine[i] = if (isLineMessage(messages[i].type)) i else nextLine[i + 1]
    }

    val cols = ArrayList<Column>()
    val colOf = HashMap<String, Int>()
    for ((id, actor) in db.actors) {
      if (used != null && !used.contains(id)) continue
      val kind = SequenceActors.actorKind(actor.type)
      val label = text(actor.description, size, actor.wrap)
      val created = db.createdActors[id]
      val destroyed = db.destroyedActors[id]
      var createAt = if (created == null) -1 else nextLine[min(created, count)]
      if (createAt >= 0 && messages[createAt].to != id) createAt = -1
      var destroyAt = if (destroyed == null) -1 else nextLine[min(destroyed, count)]
      if (destroyAt >= 0 && messages[destroyAt].to != id && messages[destroyAt].from != id) destroyAt = -1
      colOf[id] = cols.size
      cols.add(
        Column(
          id = id,
          actor = actor,
          kind = kind,
          label = label,
          size = SequenceActors.actorSize(kind, label, minW, minH, if (tight) 8.0 else 16.0),
          createAt = createAt,
          destroyAt = destroyAt,
        ),
      )
    }
    val last = cols.size - 1

    val needs = LinkedHashMap<Int, Double>()
    fun need(lo: Int, hi: Int, width: Double) {
      if (lo < 0 || hi > last) return
      val key = lo * cols.size + hi
      if ((needs[key] ?: 0.0) < width) needs[key] = width
    }

    fun badgeWidth(i: Int): Double =
      if (numbering.shown[i]) max(BADGE_H, measurer.width(jsNumberString(numbering.index[i]), tiny, 0) + 8.0) else 0.0

    val views = arrayOfNulls<View>(count)
    val sized = arrayOfNulls<MutableMap<Double, Label>>(count)
    fun sizedText(i: Int, room: Double): Label {
      var known = sized[i]
      if (known == null) {
        if (room == wrapW) return views[i]!!.label
        known = HashMap()
        known[wrapW] = views[i]!!.label
        sized[i] = known
      }
      return known.getOrPut(room) { messageText(messages[i].message as String, true, room) }
    }

    for (i in 0 until count) {
      val m = messages[i]
      val a = if (m.from == null) null else colOf[m.from]
      val b = if (m.to == null) null else colOf[m.to]
      if (a == null || b == null || m.message !is String) continue
      if (m.type == LineType.NOTE) {
        val label = text(m.message, small, m.wrap)
        val w = label.width + 2.0 * notePad
        when {
          m.placement == Placement.LEFTOF -> need(a - 1, a, w + 2.0 * NOTE_GAP + ACT_W)
          m.placement == Placement.RIGHTOF -> need(a, a + 1, w + 2.0 * NOTE_GAP + ACT_W)
          a == b -> {
            need(a - 1, a, w / 2.0 + NOTE_GAP)
            need(a, a + 1, w / 2.0 + NOTE_GAP)
          }
          else -> need(min(a, b), max(a, b), w - 2.0 * noteOver)
        }
        views[i] = View(V.Note, a, b, label, w = w)
      } else if (isLineMessage(m.type)) {
        val label = messageText(m.message, m.wrap)
        val badge = badgeWidth(i)
        if (a == b) {
          need(a, a + 1, SELF_W + 8.0 + label.width + 16.0 + ACT_W + badge)
          views[i] = View(V.Self, a, b, label)
        } else {
          val created = if (cols[b].createAt == i) cols[b].size.w / 2.0 else 0.0
          val central = if ((m.centralConnection ?: 0) != 0) 4.0 * CENTRAL_R else 0.0
          val w = if (tight) min(label.width, max(16.0, wrapW - 16.0)) else label.width
          need(min(a, b), max(a, b), w + 2.0 * msgPad + ACT_W + badge + created + central)
          views[i] = View(V.Line, a, b, label)
        }
      }
    }

    val runs = ArrayList<BoxRun>()
    for (i in 0..last) {
      val box = cols[i].actor.box
      val run = runs.lastOrNull()
      if (box != null && run != null && run.box === box && run.last == i - 1) {
        run.last = i
      } else if (box != null) {
        runs.add(BoxRun(box, i, i, text(box.name, small, box.wrap)))
      }
    }

    val gaps = DoubleArray(max(last, 0))
    for (i in 0 until last) {
      val left = cols[i]
      val right = cols[i + 1]
      val boxed = if (left.actor.box !== right.actor.box) {
        (if (left.actor.box != null) boxPad else 0.0) + (if (right.actor.box != null) boxPad else 0.0)
      } else {
        0.0
      }
      gaps[i] = max(left.size.w / 2.0 + right.size.w / 2.0 + actorMargin + boxed, needs[i * cols.size + i + 1] ?: 0.0)
    }

    val spans = ArrayList<Triple<Int, Int, Double>>()
    for ((key, width) in needs) {
      val lo = key / cols.size
      val hi = key % cols.size
      if (hi - lo > 1) spans.add(Triple(lo, hi, width))
    }
    spans.sortWith { p, q ->
      val cmp = (p.second - p.first) - (q.second - q.first)
      if (cmp != 0) cmp else p.first - q.first
    }
    for ((lo, hi, width) in spans) {
      var total = 0.0
      for (i in lo until hi) total += gaps[i]
      if (total >= width) continue
      val share = (width - total) / (hi - lo)
      for (i in lo until hi) gaps[i] += share
    }

    fun place() {
      for (i in 1..last) cols[i].x = cols[i - 1].x + gaps[i - 1]
    }
    place()
    for (run in runs) {
      val inner = cols[run.last].x + cols[run.last].size.w / 2.0 - (cols[run.first].x - cols[run.first].size.w / 2.0)
      run.grow = max(0.0, (run.title.width - inner) / 2.0)
      if (run.grow == 0.0) continue
      if (run.first > 0) gaps[run.first - 1] += run.grow
      if (run.last < last) gaps[run.last] += run.grow
    }

    var minX = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    fun extend(x0: Double, x1: Double) {
      if (x0 < minX) minX = x0
      if (x1 > maxX) maxX = x1
    }

    fun boxEdges(run: BoxRun): Pair<Double, Double> =
      (cols[run.first].x - cols[run.first].size.w / 2.0 - boxPad - run.grow) to
        (cols[run.last].x + cols[run.last].size.w / 2.0 + boxPad + run.grow)

    val frames = arrayOfNulls<Frame>(count)
    fun layout() {
      place()
      minX = Double.POSITIVE_INFINITY
      maxX = Double.NEGATIVE_INFINITY
      for (col in cols) extend(col.x - col.size.w / 2.0, col.x + col.size.w / 2.0)
      for (run in runs) {
        val (bx0, bx1) = boxEdges(run)
        extend(bx0, bx1)
      }

      val open = ArrayList<Frame>()
      fun spanAll(): Pair<Double, Double> = if (last < 0) 0.0 to 120.0 else (cols[0].x - framePad) to (cols[last].x + framePad)
      for (i in 0 until count) {
        val m = messages[i]
        val type = m.type
        val frameKind = if (type == null) null else FRAME_KIND[type]
        val view = views[i]
        if (frameKind != null) {
          val frame = Frame(
            kind = frameKind,
            fill = if (frameKind == "rect" && m.message is String) m.message else "",
            dividers = mutableListOf(i),
          )
          frames[i] = frame
          open.add(frame)
        } else if (type == LineType.ALT_ELSE || type == LineType.PAR_AND || type == LineType.CRITICAL_OPTION) {
          open.lastOrNull()?.dividers?.add(i)
        } else if (type == LineType.LOOP_END ||
          type == LineType.ALT_END ||
          type == LineType.OPT_END ||
          type == LineType.PAR_END ||
          type == LineType.CRITICAL_END ||
          type == LineType.BREAK_END ||
          type == LineType.RECT_END
        ) {
          val frame = open.removeLastOrNull() ?: continue
          frames[i] = frame
          if (frame.x0 > frame.x1) {
            val (sx0, sx1) = spanAll()
            frame.x0 = sx0
            frame.x1 = sx1
          }
          if (frame.kind != "rect") {
            frame.tabW = measurer.width(frame.kind, tiny, TextStyle.BOLD) + 14.0
            for (k in frame.dividers.indices) {
              val raw = messages[frame.dividers[k]].message as? String
              val tab = if (k == 0) frame.tabW + 8.0 else 0.0
              val room = frame.x1 - frame.x0 - 16.0 - tab
              val label = if (!raw.isNullOrEmpty()) {
                text("[$raw]", small, true, max(room, if (tight) min(FRAME_TEXT, wrapW) else FRAME_TEXT))
              } else {
                LabelLayout.EMPTY
              }
              if (label.width > room) frame.x1 += label.width - room
              if (k == 0) frame.title = label else frame.dividerLabels.add(label)
            }
          }
          extend(frame.x0, frame.x1)
          val parent = open.lastOrNull()
          if (parent != null) {
            parent.x0 = min(parent.x0, frame.x0 - frameNest)
            parent.x1 = max(parent.x1, frame.x1 + frameNest)
          }
        } else if (view != null) {
          val a = cols[view.a]
          val b = cols[view.b]
          var x0: Double
          var x1: Double
          when (view.kind) {
            V.Note -> {
              when {
                m.placement == Placement.LEFTOF -> view.x = a.x - NOTE_GAP - view.w
                m.placement == Placement.RIGHTOF -> view.x = a.x + NOTE_GAP
                view.a == view.b -> view.x = a.x - view.w / 2.0
                else -> {
                  val lo = min(a.x, b.x) - noteOver
                  val hi = max(a.x, b.x) + noteOver
                  if (tight || m.wrap) {
                    view.label = text(m.message as String, small, true, max(wrapW, hi - lo - 2.0 * notePad))
                  }
                  view.w = max(hi - lo, view.label.width + 2.0 * notePad)
                  view.x = (lo + hi - view.w) / 2.0
                }
              }
              x0 = view.x
              x1 = view.x + view.w
            }
            V.Self -> {
              x0 = a.x
              x1 = a.x + ACT_W + SELF_W + 8.0 + view.label.width + badgeWidth(i)
            }
            else -> {
              x0 = min(a.x, b.x)
              x1 = max(a.x, b.x)
              if (tight || m.wrap) view.label = sizedText(i, max(wrapW, x1 - x0 - 2.0 * msgPad - ACT_W))
              if (b.createAt == i) {
                if (b.x > a.x) x1 += b.size.w / 2.0 else x0 -= b.size.w / 2.0
              }
            }
          }
          extend(x0, x1)
          val frame = open.lastOrNull()
          if (frame != null) {
            frame.x0 = min(frame.x0, x0 - framePad)
            frame.x1 = max(frame.x1, x1 + framePad)
          }
        }
      }
    }
    layout()

    var grown = false
    var uneven = false
    if (tight && options.maxWidth != null) {
      val spare = floor(options.maxWidth) - ceil(maxX - minX + 2.0 * pad) - hold
      val stretch = IntArray(cols.size)
      val want = DoubleArray(gaps.size)
      val wrapped = ArrayList<Int>()
      var linesCount = 0
      for (i in views.indices) {
        if (spare <= 0.0) break
        val view = views[i]
        if (view == null || view.kind != V.Line) continue
        val natural = messageText(messages[i].message as String, false, Double.POSITIVE_INFINITY)
        if (view.label.lines.size <= natural.lines.size) continue
        wrapped.add(i)
        linesCount += view.label.lines.size
        val lo = min(view.a, view.b)
        val hi = max(view.a, view.b)
        stretch[lo]++
        stretch[hi]--
        val short = (natural.width - (cols[hi].x - cols[lo].x - 2.0 * msgPad - ACT_W)) / (hi - lo)
        for (g in lo until hi) want[g] = max(want[g], short)
      }
      var active = 0
      var crossed = 0
      for (i in gaps.indices) {
        active += stretch[i]
        stretch[i] = if (active > 0) 1 else 0
        crossed += stretch[i]
      }
      if (crossed > 0) {
        val before = gaps.copyOf()
        fun spread(share: (Int) -> Double): IntArray {
          for (g in gaps.indices) gaps[g] = before[g] + share(g)
          layout()
          return IntArray(wrapped.size) { k -> views[wrapped[k]]!!.label.lines.size }
        }

        fun even(g: Int): Double = (stretch[g] * spare) / crossed
        var counts = spread(::even)
        val missing = want.sum()
        fun needFn(g: Int): Double = (want[g] * (spare - 0.01)) / missing
        if (byNeed && crossed > 1 && missing > 0.0 && gaps.indices.any { g -> needFn(g) > even(g) }) {
          val first = counts
          counts = spread(::needFn)
          uneven = counts.sum() < first.sum() && counts.indices.all { k -> counts[k] <= first[k] }
          if (!uneven) counts = spread(::even)
        }
        grown = counts.sum() < linesCount
        if (!grown) {
          before.copyInto(gaps)
          layout()
        }
      }
    }

    var boxTitleH = 0.0
    for (run in runs) boxTitleH = max(boxTitleH, run.title.height)
    val boxTop = if (runs.isNotEmpty()) boxPad + (if (boxTitleH > 0.0) boxTitleH + 4.0 else 0.0) else 0.0
    var rowH = 0.0
    for (col in cols) if (col.createAt < 0) rowH = max(rowH, col.size.h)
    val headBottom = boxTop + rowH
    for (col in cols) {
      col.top = headBottom - col.size.h
      col.lifeStart = headBottom
    }

    val xs = DoubleArray(cols.size) { cols[it].x }
    fun crosses(x0: Double, x1: Double): Boolean {
      var lo = 0
      var hi = xs.size
      while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (xs[mid] <= x0) lo = mid + 1 else hi = mid
      }
      return lo < xs.size && xs[lo] < x1
    }

    val stack = ArrayList<Frame>()
    val inks = HashMap<String, String?>()
    fun inkOf(fill: String?): String? {
      if (fill.isNullOrEmpty()) return null
      if (!inks.containsKey(fill)) inks[fill] = ink(resolveStyle(listOf("fill:$fill")).shape)
      return inks[fill]
    }

    fun inkOn(fill: String?): String {
      val color = inkOf(fill)
      return if (!color.isNullOrEmpty()) " fill=\"$color\"" else ""
    }

    fun fillUnder(l: Double, r: Double): String? {
      for (k in stack.size - 1 downTo 0) if (stack[k].kind == "rect") return stack[k].fill
      for (run in runs) {
        val (x0, x1) = boxEdges(run)
        if (l >= x0 && r <= x1) return run.box.fill
      }
      return null
    }

    fun under(l: Double, r: Double): String = inkOn(fillUnder(l, r))

    fun backed(label: Label, cx: Double, cy: Double, frame: Boolean = false): String {
      if (label.width == 0.0) return ""
      val l = cx - label.width / 2.0
      val plate = crosses(l, l + label.width)
      val back = if (plate) {
        "<rect x=\"${num(l - 3.0)}\" y=\"${num(cy - label.height / 2.0 + 2.0)}\" width=\"${num(label.width + 6.0)}\" height=\"${num(label.height - 4.0)}\" rx=\"3\" fill=\"var(--_bg)\" stroke=\"none\"/>"
      } else {
        ""
      }
      val fill = if (plate) "" else under(l, l + label.width)
      val attrs = if (frame) " class=\"pele-frame-label\"${fill.ifEmpty { " fill=\"var(--_m)\"" }} stroke=\"none\"" else fill
      return back + labelSvg(label, cx, cy, attrs, icons)
    }

    fun leftEdge(col: Column, extra: Int = 0): Double =
      if (col.activations.size + extra > 0) col.x - ACT_W / 2.0 else col.x

    fun rightEdge(col: Column, extra: Int = 0): Double {
      val depth = col.activations.size + extra
      return if (depth > 0) col.x + ACT_W / 2.0 + (depth - 1) * ACT_STEP else col.x
    }

    val rectsOut = ArrayList<String>()
    val activationsOut = ArrayList<String>()
    val framesOut = StringBuilder()
    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    val notesOut = StringBuilder()
    val actorsOut = StringBuilder()
    val crossesOut = StringBuilder()

    fun endActivation(col: Column, end: Double): Double {
      val start = col.activations.removeAt(col.activations.size - 1)
      val bottom = max(end, start + ACT_MIN)
      val x = col.x - ACT_W / 2.0 + col.activations.size * ACT_STEP
      extend(x, x + ACT_W)
      activationsOut.add(
        "<rect class=\"pele-activation\" data-id=\"${escText(col.id)}\" x=\"${num(x)}\" y=\"${num(start)}\" width=\"${ACT_W.toInt()}\" height=\"${num(bottom - start)}\" rx=\"2\"/>",
      )
      return bottom
    }

    fun destroy(col: Column, lineY: Double): Double {
      val cx = col.x
      val cy = lineY + 16.0
      col.lifeEnd = cy
      crossesOut.append("<path class=\"pele-destroy\" data-id=\"").append(escText(col.id))
        .append("\" d=\"M").append(num(cx - 6.0)).append(',').append(num(cy - 6.0))
        .append('L').append(num(cx + 6.0)).append(',').append(num(cy + 6.0))
        .append('M').append(num(cx + 6.0)).append(',').append(num(cy - 6.0))
        .append('L').append(num(cx - 6.0)).append(',').append(num(cy + 6.0)).append("\"/>")
      return cy + 6.0
    }

    fun actorSvg(col: Column, top: Double, footer: Boolean): String {
      val cls = col.actor.properties["class"]
      return "<g class=\"pele-node pele-actor pele-actor-${col.kind}${if (footer) " pele-actor-footer" else ""}${if (cls is String) classNames(cls) else ""}\" data-id=\"${escText(col.id)}\">" +
        SequenceActors.drawActor(col.kind, col.x, top, col.size, col.label, icons, if (SequenceActors.isFigure(col.kind)) inkOn(col.actor.box?.fill) else "") +
        "</g>"
    }

    fun badge(i: Int, cx: Double, cy: Double, w: Double): String =
      "<g class=\"pele-sequence-number\"><rect x=\"${num(cx - w / 2.0)}\" y=\"${num(cy - BADGE_H / 2.0)}\" width=\"${num(w)}\" height=\"${BADGE_H.toInt()}\" rx=\"${(BADGE_H / 2.0).toInt()}\" fill=\"var(--_l)\" stroke=\"none\"/><text x=\"${num(cx)}\" y=\"${num(cy + tiny * 0.35)}\" text-anchor=\"middle\" font-size=\"${num(tiny)}\" fill=\"var(--_bg)\" stroke=\"none\">${esc(jsNumberString(numbering.index[i]))}</text></g>"

    var y = headBottom + 6.0
    for (i in 0 until count) {
      val m = messages[i]
      val type = m.type
      val view = views[i]
      val frame = frames[i]

      if (type == LineType.ACTIVE_START) {
        val col = if (m.from == null) null else colOf[m.from]
        if (col != null) cols[col].activations.add(y)
      } else if (type == LineType.ACTIVE_END) {
        val col = if (m.from == null) null else colOf[m.from]
        if (col != null && cols[col].activations.isNotEmpty()) y = max(y, endActivation(cols[col], y))
      } else if (frame != null && frame.dividers[0] == i) {
        stack.add(frame)
        if (frame.kind == "rect") {
          frame.top = y + 8.0
          y = frame.top
        } else {
          frame.top = y + 12.0
          y = frame.top + max(TAB_H, frame.title.height + 2.0)
        }
      } else if (frame != null) {
        stack.removeAt(stack.size - 1)
        val bottom = y + 12.0
        val x = num(frame.x0)
        val w = num(frame.x1 - frame.x0)
        if (frame.kind == "rect") {
          val fill = if (frame.fill.isNotEmpty()) resolveStyle(listOf("fill:${frame.fill}")).shape else ""
          rectsOut.add(
            "<rect class=\"pele-rect\" x=\"$x\" y=\"${num(frame.top)}\" width=\"$w\" height=\"${num(bottom - frame.top)}\"${rounded((if (fill.isNotEmpty()) "" else " fill-opacity=\"0.5\"") + fill)}/>",
          )
        } else {
          val inner = StringBuilder()
          inner.append("<rect x=\"").append(x).append("\" y=\"").append(num(frame.top)).append("\" width=\"").append(w)
            .append("\" height=\"").append(num(bottom - frame.top)).append("\" fill=\"none\"").append(Theme.ROUNDED).append("/>")
          for (k in frame.dividerY.indices) {
            val dy = frame.dividerY[k]
            val label = frame.dividerLabels[k]
            inner.append("<path d=\"M").append(x).append(',').append(num(dy)).append('H').append(num(frame.x1)).append('"').append(DASH).append("/>")
              .append(backed(label, frame.x0 + 8.0 + label.width / 2.0, dy + 2.0 + label.height / 2.0, true))
          }
          inner.append("<rect x=\"").append(x).append("\" y=\"").append(num(frame.top))
            .append("\" width=\"").append(num(frame.tabW)).append("\" height=\"").append(TAB_H.toInt())
            .append("\" fill=\"var(--_s)\"").append(Theme.ROUNDED).append("/>")
            .append("<text class=\"pele-frame-kind\" x=\"").append(num(frame.x0 + frame.tabW / 2.0))
            .append("\" y=\"").append(num(frame.top + TAB_H / 2.0 + tiny * 0.35))
            .append("\" text-anchor=\"middle\" font-size=\"").append(num(tiny))
            .append("\" font-weight=\"var(--_hw)\" fill=\"var(--_m)\" stroke=\"none\">").append(frame.kind).append("</text>")
            .append(
              backed(
                frame.title,
                frame.x0 + frame.tabW + 8.0 + frame.title.width / 2.0,
                frame.top + max(TAB_H, frame.title.height) / 2.0,
                true,
              ),
            )
          framesOut.append("<g class=\"pele-frame pele-frame-").append(frame.kind).append("\">").append(inner).append("</g>")
        }
        y = bottom
      } else if (type == LineType.ALT_ELSE || type == LineType.PAR_AND || type == LineType.CRITICAL_OPTION) {
        val current = stack.lastOrNull()
        if (current != null) {
          val label = current.dividerLabels[current.dividerY.size]
          current.dividerY.add(y + 12.0)
          y += 12.0 + (if (label.height > 0.0) label.height else 0.0)
        }
      } else if (view != null && view.kind == V.Note) {
        val a = cols[view.a]
        val h = view.label.height + 2.0 * max(4.0, notePad - 4.0)
        val top = y + 10.0
        var x = view.x
        if (m.placement == Placement.RIGHTOF) x += rightEdge(a) - a.x
        else if (m.placement == Placement.LEFTOF) x += leftEdge(a) - a.x
        extend(x, x + view.w)
        notesOut.append("<g class=\"pele-note\" data-id=\"i").append(escText(m.id)).append("\">")
          .append("<rect x=\"").append(num(x)).append("\" y=\"").append(num(top))
          .append("\" width=\"").append(num(view.w)).append("\" height=\"").append(num(h)).append('"').append(Theme.ROUNDED).append("/>")
          .append(labelSvg(view.label, x + view.w / 2.0, top + h / 2.0, " class=\"pele-label\" stroke=\"none\" fill=\"var(--_fg)\"", icons))
          .append("</g>")
        y = top + h
      } else if (view != null) {
        val st = STYLES[type!!]!!
        val a = cols[view.a]
        val b = cols[view.b]
        val label = view.label
        val bw = badgeWidth(i)
        var starting = 0
        for (k in i + 1 until count) {
          val t = messages[k].type
          if (t == LineType.ACTIVE_START) {
            if (messages[k].from == m.to) starting++
          } else if (t != LineType.ACTIVE_END && t != LineType.CENTRAL_CONNECTION && t != LineType.CENTRAL_CONNECTION_REVERSE) {
            break
          }
        }
        val up = if (st.bottom) 1.0 else -1.0
        val attrs = if (st.dotted) DASH else ""
        val cc = m.centralConnection
        val circleTo = cc == LineType.CENTRAL_CONNECTION || cc == LineType.CENTRAL_CONNECTION_DUAL
        val circleFrom = cc == LineType.CENTRAL_CONNECTION_REVERSE || cc == LineType.CENTRAL_CONNECTION_DUAL
        val line: String?
        var color = "var(--_l)"
        fun circle(cx: Double, cy: Double): String =
          "<circle class=\"pele-central\" cx=\"${num(cx)}\" cy=\"${num(cy)}\" r=\"${CENTRAL_R.toInt()}\" fill=\"$color\" stroke=\"none\"/>"
        val tailAtEnd = st.atStart && !st.atEnd
        val headTrim = trim(st.head)
        val innerPrefix = StringBuilder()
        val lineY: Double

        if (view.kind == V.Self) {
          val top = y + msgGap + max(0.0, (label.height - SELF_H) / 2.0)
          val bottom = top + SELF_H
          var x0 = if (circleFrom) a.x + CENTRAL_R else rightEdge(a)
          var x1 = if (circleTo) a.x + CENTRAL_R else rightEdge(a, starting)
          val out = max(x0, x1) + SELF_W + bw / 2.0
          line = inkOf(fillUnder(a.x, out))
          if (line != null) color = line
          if (circleFrom) innerPrefix.append(circle(a.x, top))
          if (circleTo) innerPrefix.append(circle(a.x, bottom))
          if (bw > 0.0) {
            innerPrefix.append(badge(i, if (tailAtEnd) x1 else x0, if (tailAtEnd) bottom else top, bw))
            if (tailAtEnd) x1 += bw / 2.0 else x0 += bw / 2.0
          }
          val heads = (if (st.atStart) head(st.head, x0, top, -1.0, up, color) else "") +
            (if (st.atEnd) head(st.head, x1, bottom, -1.0, -up, color) else "")
          val from = num(x0 + (if (st.atStart) headTrim else 0.0))
          val to = num(x1 + (if (st.atEnd) headTrim else 0.0))
          val d = if (rightAngles) {
            "M$from,${num(top)}H${num(out)}V${num(bottom)}H$to"
          } else {
            "M$from,${num(top)}H${num(out - 6.0)}A6,6 0 0 1 ${num(out)},${num(top + 6.0)}V${num(bottom - 6.0)}A6,6 0 0 1 ${num(out - 6.0)},${num(bottom)}H$to"
          }
          innerPrefix.insert(0, "<path d=\"$d\"$attrs/>$heads")
          extend(a.x, out + 8.0 + label.width)
          if (label.width > 0.0) {
            labelsOut.append("<g class=\"pele-edge-label\" data-id=\"i").append(escText(m.id)).append("\">")
              .append(labelSvg(label, out + 8.0 + label.width / 2.0, (top + bottom) / 2.0, under(out + 8.0, out + 8.0 + label.width), icons))
              .append("</g>")
          }
          lineY = max(bottom, (top + bottom) / 2.0 + label.height / 2.0)
        } else {
          val dir = if (b.x > a.x) 1.0 else -1.0
          val creating = b.createAt == i
          line = inkOf(fillUnder(min(a.x, b.x), max(a.x, b.x)))
          if (line != null) color = line
          lineY = y + msgGap + max(if (label.height > 0.0) label.height + 2.0 else 6.0, if (creating) b.size.h / 2.0 - msgGap + 6.0 else 0.0)
          var x0 = if (dir > 0.0) rightEdge(a) else leftEdge(a)
          var x1 = if (dir > 0.0) leftEdge(b, starting) else rightEdge(b, starting)
          if (creating) {
            b.top = lineY - b.size.h / 2.0
            b.lifeStart = b.top + b.size.h
            x1 = b.x - dir * (if (SequenceActors.isFigure(b.kind)) 18.0 else b.size.w / 2.0 + 1.0)
          }
          if (circleFrom) {
            innerPrefix.append(circle(a.x, lineY))
            x0 = a.x + dir * CENTRAL_R
          }
          if (circleTo) {
            innerPrefix.append(circle(b.x, lineY))
            x1 = b.x - dir * CENTRAL_R
          }
          if (bw > 0.0) {
            if (tailAtEnd) {
              val cx = if (circleTo) x1 - dir * (bw / 2.0 + 2.0) else x1
              innerPrefix.append(badge(i, cx, lineY, bw))
              x1 = cx - (dir * bw) / 2.0
            } else {
              val cx = if (circleFrom) x0 + dir * (bw / 2.0 + 2.0) else x0
              innerPrefix.append(badge(i, cx, lineY, bw))
              x0 = cx + (dir * bw) / 2.0
            }
          }
          val heads = (if (st.atStart) head(st.head, x0, lineY, -dir, up * dir, color) else "") +
            (if (st.atEnd) head(st.head, x1, lineY, dir, up * dir, color) else "")
          val from = x0 + (if (st.atStart) dir * headTrim else 0.0)
          val to = x1 - (if (st.atEnd) dir * headTrim else 0.0)
          innerPrefix.insert(0, "<path d=\"M${num(from)},${num(lineY)}H${num(to)}\"$attrs/>$heads")
          if (label.width > 0.0) {
            val l = min(x0, x1)
            val r = max(x0, x1)
            val cx = if (align < 0) l + msgPad + label.width / 2.0 else if (align > 0) r - msgPad - label.width / 2.0 else (l + r) / 2.0
            extend(cx - label.width / 2.0, cx + label.width / 2.0)
            labelsOut.append("<g class=\"pele-edge-label\" data-id=\"i").append(escText(m.id)).append("\">")
              .append(backed(label, cx, lineY - 4.0 - label.height / 2.0))
              .append("</g>")
          }
          if (creating) y = lineY + b.size.h / 2.0 - 6.0
        }
        edgesOut.append("<g class=\"pele-edge pele-message\" data-id=\"i").append(escText(m.id)).append('"')
          .append(if (!line.isNullOrEmpty()) " stroke=\"$line\"" else "")
          .append('>').append(innerPrefix).append("</g>")
        y = max(y, lineY)
        if (a.destroyAt == i) y = max(y, destroy(a, lineY))
        if (b.destroyAt == i && b !== a) y = max(y, destroy(b, lineY))
      }
    }

    y += 20.0
    for (col in cols) while (col.activations.isNotEmpty()) endActivation(col, y)
    var bottom = y
    if (mirror) {
      var footH = 0.0
      for (col in cols) {
        if (col.lifeEnd >= 0.0) continue
        footH = max(footH, col.size.h)
        actorsOut.append(actorSvg(col, y, true))
      }
      bottom = y + footH
    }
    val lifelines = StringBuilder()
    for (col in cols) {
      actorsOut.append(actorSvg(col, col.top, false))
      val end = if (col.lifeEnd >= 0.0) col.lifeEnd else y
      if (end > col.lifeStart) {
        lifelines.append("<path class=\"pele-lifeline\" data-id=\"").append(escText(col.id))
          .append("\" d=\"M").append(num(col.x)).append(',').append(num(col.lifeStart)).append('V').append(num(end)).append("\"/>")
      }
    }

    val boxesOut = StringBuilder()
    for (run in runs) {
      val (x0, x1) = boxEdges(run)
      val fill = if (run.box.fill == "transparent") "" else resolveStyle(listOf("fill:${run.box.fill}")).shape
      boxesOut.append("<g class=\"pele-cluster pele-box\"")
        .append(if (!run.box.name.isNullOrEmpty()) " data-id=\"${escText(run.box.name)}\"" else "")
        .append("><rect x=\"").append(num(x0)).append("\" y=\"0\" width=\"").append(num(x1 - x0))
        .append("\" height=\"").append(num(bottom + boxPad)).append("\" fill=\"var(--_a)\" stroke=\"var(--_b)\"")
        .append(rounded((if (fill.isNotEmpty()) "" else " fill-opacity=\"0.5\"") + fill)).append("/>")
        .append(labelSvg(run.title, (x0 + x1) / 2.0, boxPad / 2.0 + 2.0 + run.title.height / 2.0, " class=\"pele-cluster-label\"${inkOn(run.box.fill).ifEmpty { " fill=\"var(--_m)\"" }}", icons))
        .append("</g>")
    }
    if (runs.isNotEmpty()) bottom += boxPad

    var minY = 0.0
    var titleOut = ""
    val room = titleRoom(options)
    val plainTitle = titleLabel(db.title, measurer, size, if (tight) room else Double.POSITIVE_INFINITY)
    val title = if (tight) breakLabel(plainTitle, measurer, max(120.0, room)) else plainTitle
    if (minX > maxX) extend(0.0, max(title.width, 40.0))
    if (title.width > 0.0) {
      val cx = (minX + maxX) / 2.0
      extend(cx - title.width / 2.0, cx + title.width / 2.0)
      minY = -title.height - 12.0
      titleOut = labelSvg(title, cx, minY + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"", icons)
    }

    val width = ceil(maxX - minX + 2.0 * pad).toInt()
    if (grown && width > options.maxWidth!!) {
      return draw(
        db,
        config,
        options,
        tight,
        if (uneven) hold else if (hold > 0.0) Double.POSITIVE_INFINITY else width - floor(options.maxWidth),
        false,
      )
    }
    val height = ceil(bottom - minY + 2.0 * pad).toInt()

    val innerContent = StringBuilder()
    innerContent.append("<g transform=\"translate(").append(num(pad - minX)).append(',').append(num(pad - minY)).append(")\">")
    innerContent.append(titleOut)
    if (boxesOut.isNotEmpty()) innerContent.append("<g class=\"pele-boxes\" font-size=\"").append(num(small)).append("\">").append(boxesOut).append("</g>")
    if (rectsOut.isNotEmpty()) innerContent.append("<g class=\"pele-rects\" fill=\"var(--_a)\">").append(rectsOut.asReversed().joinToString("")).append("</g>")
    if (lifelines.isNotEmpty()) innerContent.append("<g class=\"pele-lifelines\" fill=\"none\" stroke=\"var(--_b)\">").append(lifelines).append("</g>")
    if (activationsOut.isNotEmpty()) innerContent.append("<g class=\"pele-activations\" fill=\"var(--_s)\" stroke=\"var(--_b)\">").append(activationsOut.asReversed().joinToString("")).append("</g>")
    if (framesOut.isNotEmpty()) innerContent.append("<g class=\"pele-frames\" font-size=\"").append(num(small)).append("\" stroke=\"var(--_b)\">").append(framesOut).append("</g>")
    if (edgesOut.isNotEmpty()) innerContent.append("<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">").append(edgesOut).append("</g>")
    if (crossesOut.isNotEmpty()) innerContent.append("<g class=\"pele-destroys\" fill=\"none\" stroke=\"var(--_l)\" stroke-width=\"1.5\" stroke-linecap=\"round\">").append(crossesOut).append("</g>")
    if (labelsOut.isNotEmpty()) {
      innerContent.append("<g class=\"pele-edge-labels\" font-size=\"").append(num(small)).append('"')
        .append(if (monospaced) " font-family=\"${Theme.FONT_MONO}\"" else "").append('>').append(labelsOut).append("</g>")
    }
    if (notesOut.isNotEmpty()) innerContent.append("<g class=\"pele-notes\" font-size=\"").append(num(small)).append("\" fill=\"var(--_a)\" stroke=\"var(--_b)\">").append(notesOut).append("</g>")
    if (actorsOut.isNotEmpty()) innerContent.append("<g class=\"pele-nodes\">").append(actorsOut).append("</g>")
    innerContent.append("</g>")

    val svg = svgDocument("sequence", width, height, size, options, Accessible(db.accTitle, db.accDescr), innerContent.toString())
    return Rendered(svg, width, height, mutableListOf())
  }
}
