package io.pele.diagrams.classdiagram

import io.pele.diagrams.common.FitWidth.runsAcross
import io.pele.diagrams.common.FitWidth.tighten
import io.pele.diagrams.common.FitWidth.turnToFit
import io.pele.diagrams.common.Generics.parseGenericTypes
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.ComponentsLayout.wrapComponents
import io.pele.layout.CompoundLayout.compoundLayout
import io.pele.layout.Dir
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.ClusterSvg.clusterTitleX
import io.pele.svg.ClusterSvg.markCrossings
import io.pele.svg.ClusterSvg.struckTitle
import io.pele.svg.ClusterSvg.titleCrossed
import io.pele.svg.Crossings
import io.pele.svg.EdgePath
import io.pele.svg.Edges.edgeLabelSvg
import io.pele.svg.Edges.routePath
import io.pele.svg.Ink.inkFill
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root.svgDocument
import io.pele.svg.Shapes.endSide
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.TitleSvg.withTitle
import io.pele.text.Entities.decodeEntities
import io.pele.text.Label
import io.pele.text.LabelLayout
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.LinkInfo
import io.pele.types.MonospacePart
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.JsHelpers
import io.pele.util.JsHelpers.jsRound
import io.pele.util.UrlSanitizer.linked
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal object ClassRender {
  private const val NODE_SEP = 40.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 56.0
  private const val GROUP_PAD = 20.0
  private const val LOOP = 26.0
  private const val PAD_X = 12.0
  private const val TITLE_PAD = 8.0
  private const val SECTION_PAD = 6.0
  private const val EMPTY_SECTION = 10.0
  private const val MIN_WIDTH = 64.0
  private const val FOLD = 8.0
  private const val LINE = "var(--_l)"
  private val TARGETS = setOf("_self", "_blank", "_parent", "_top")
  private val RE_FONT_FAMILY = Pattern.compile("[\";]font-family:")
  private val RE_DEFAULT_PREFIX = Pattern.compile("^default\\s?")

  private fun numberOption(config: Config, key: String, fallback: Double): Double {
    val value = config[key]
    if (value is Number) {
      val d = value.toDouble()
      if (d > 0.0) return min(d, 2000.0)
    }
    return fallback
  }

  private class MemberLine(
    val text: String,
    val width: Double,
    val classifier: String,
  )

  private sealed interface AnnotationItem {
    class Text(val value: String) : AnnotationItem
    class Math(val label: Label) : AnnotationItem
  }

  private class View(
    val node: GraphNode,
    val style: ResolvedStyle,
    val label: Label,
    var w: Double,
    val h: Double,
    var loops: Int = 0,
    val annotations: List<AnnotationItem> = emptyList(),
    val attributes: List<MemberLine> = emptyList(),
    val methods: List<MemberLine> = emptyList(),
    val titleH: Double = 0.0,
    val attributesH: Double = 0.0,
    val fontSize: Double,
  )

  private class End(
    val route: MutableList<Double>,
    val at: Int,
    val toward: Double,
    val order: Int,
    val room: Double,
    val side: Int,
    val after: Boolean,
  )

  private class CardItem(
    val text: String,
    val math: Label?,
    var x: Double,
    var y: Double,
    val w: Double,
    val h: Double,
    val parent: Int,
  )

  private fun memberLine(member: ClassMember, measurer: TextMeasurer, size: Double, mono: Boolean): MemberLine {
    val text = JsHelpers.jsTrim(decodeEntities(member.displayText()))
    val style = (if (member.classifier == "*") TextStyle.ITALIC else 0) or (if (mono) TextStyle.MONO else 0)
    return MemberLine(text, measurer.width(text, size, style), member.classifier)
  }

  fun renderClass(db: ClassDb, config: Config, options: RenderOptions): Rendered {
    val fitted = { down: Boolean -> tighten(options) { tight -> draw(db, config, options, down, tight) } }
    return if (runsAcross(db.direction)) turnToFit(options, fitted) else fitted(false)
  }

  private fun draw(db: ClassDb, config: Config, options: RenderOptions, turned: Boolean, tight: Boolean): Rendered {
    @Suppress("UNCHECKED_CAST")
    val conf: Config = (config["class"] as? Map<*, *> as? Config) ?: emptyMap()
    val graph = ClassGraphBuilder.buildClassGraph(db, conf["hierarchicalNamespaces"] != false)
    val hideEmpty = conf["hideEmptyMembersBox"] == true
    val monospaced = options.monospace?.contains(MonospacePart.MEMBERS) == true
    fun mono(style: ResolvedStyle): Boolean = monospaced && !RE_FONT_FAMILY.matcher(style.text).find()
    val size = options.fontSize ?: 16.0
    val small = jsRound(size * 0.875)
    val tiny = jsRound(size * 0.8)
    val tinyHeight = jsRound(tiny * 1.4)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0

    fun mathText(raw: String, fontSize: Double): Label? {
      if (!raw.contains("$$")) return null
      val label = layoutLabel(raw, false, measurer, fontSize, 4000.0)
      return if (label.lines.any { LabelLayout.hasMath(it) }) label else null
    }

    fun cardWidth(raw: String): Double =
      if (raw.isNotEmpty()) (mathText(raw, tiny)?.width ?: measurer.width(decodeEntities(raw), tiny, 0)) else 0.0

    val rootDir = if (turned) Dir.TB else direction(db.direction)

    val effect = HashMap<String, String>()
    val fromDefs = HashMap<String, List<Pair<String, String>>>()
    val kept = LinkedHashMap<String, String>()
    fun keep(decl: String) {
      var prop = effect[decl]
      if (prop == null) {
        val one = resolveStyle(listOf(decl))
        val colon = decl.indexOf(':')
        prop = if (one.shape.isEmpty() && one.text.isEmpty()) "" else JsHelpers.jsTrim(decl.substring(0, colon)).lowercase()
        effect[decl] = prop
      }
      if (prop.isNotEmpty()) kept[prop] = decl
    }

    fun classStyle(cls: ClassNode): ResolvedStyle {
      kept.clear()
      var base = fromDefs[cls.cssClasses]
      if (base == null) {
        for (name in cls.cssClasses.split(' ')) {
          val def = db.styleClasses[name] ?: continue
          for (s in def.styles) for (part in s.split(',')) keep(part)
        }
        base = kept.entries.map { it.key to it.value }
        fromDefs[cls.cssClasses] = base
      } else {
        for ((prop, decl) in base) kept[prop] = decl
      }
      for (s in cls.styles) keep(s)
      return resolveStyle(if (kept.isEmpty()) emptyList() else kept.values.toList())
    }

    val children = IntArray(graph.nodes.size)
    for (node in graph.nodes) if (node.parent >= 0) children[node.parent]++

    val crossed = BooleanArray(graph.nodes.size)
    for (edge in graph.edges) {
      if (edge.source < 0 || edge.target < 0) continue
      val a = graph.nodes[edge.source].parent
      val b = graph.nodes[edge.target].parent
      if (a == b) continue
      var g = a
      while (g >= 0 && !crossed[g]) {
        crossed[g] = true
        g = graph.nodes[g].parent
      }
      g = b
      while (g >= 0 && !crossed[g]) {
        crossed[g] = true
        g = graph.nodes[g].parent
      }
    }

    fun baseView(node: GraphNode, label: Label, w: Double, h: Double, fontSize: Double): View = View(
      node = node,
      style = Theme.NONE,
      label = label,
      w = w,
      h = h,
      fontSize = fontSize,
    )

    fun classView(node: GraphNode, cls: ClassNode): View {
      val style = classStyle(cls)
      val fontSize = style.fontSize ?: size
      val memberSize = jsRound(fontSize * 0.875)
      val lineHeight = jsRound(memberSize * 1.5)
      val generic = if (cls.type.isNotEmpty()) "&lt;${parseGenericTypes(cls.type).replace("<", "&lt;").replace(">", "&gt;")}&gt;" else ""
      val label = layoutLabel(cls.label + generic, false, measurer, fontSize, 4000.0, TextStyle.BOLD or (if (style.italic) TextStyle.ITALIC else 0))
      val annotations = if (cls.annotations.isNotEmpty()) {
        cls.annotations.map { a ->
          val m = mathText("«${JsHelpers.jsTrim(a)}»", tiny)
          if (m != null) AnnotationItem.Math(m) else AnnotationItem.Text("«${JsHelpers.jsTrim(decodeEntities(a))}»")
        }
      } else {
        emptyList()
      }
      val isMono = mono(style)
      val attributes = if (cls.members.isNotEmpty()) cls.members.map { memberLine(it, measurer, memberSize, isMono) } else emptyList()
      val methods = if (cls.methods.isNotEmpty()) cls.methods.map { memberLine(it, measurer, memberSize, isMono) } else emptyList()
      var inner = label.width
      var annotationsH = 0.0
      for (a in annotations) {
        when (a) {
          is AnnotationItem.Text -> {
            inner = max(inner, measurer.width(a.value, tiny, 0))
            annotationsH += tinyHeight
          }
          is AnnotationItem.Math -> {
            inner = max(inner, a.label.width)
            annotationsH += max(tinyHeight, a.label.height)
          }
        }
      }
      for (line in attributes) inner = max(inner, line.width)
      for (line in methods) inner = max(inner, line.width)
      val sections = !(hideEmpty && attributes.isEmpty() && methods.isEmpty())
      fun section(count: Int): Double = if (!sections) 0.0 else if (count > 0) 2.0 * SECTION_PAD + count * lineHeight else EMPTY_SECTION
      val titleH = 2.0 * TITLE_PAD + annotationsH + max(label.height, jsRound(fontSize * 1.5))
      val attributesH = section(attributes.size)
      return View(
        node = node,
        style = style,
        label = label,
        w = max(inner + 2.0 * PAD_X, MIN_WIDTH),
        h = titleH + attributesH + section(methods.size),
        annotations = annotations,
        attributes = attributes,
        methods = methods,
        titleH = titleH,
        attributesH = attributesH,
        fontSize = fontSize,
      )
    }

    val views = ArrayList<View>(graph.nodes.size)
    val cnodes = ArrayList<CNode>(graph.nodes.size)
    graph.nodes.forEachIndexed { i, node ->
      val view: View
      val c: CNode
      if (node.isGroup) {
        val label = layoutLabel(node.label, false, measurer, size, 4000.0)
        if (children[i] > 0) {
          view = baseView(node, label, 0.0, 0.0, size)
          c = cnode(0.0, 0.0)
          c.isGroup = true
          c.padX = GROUP_PAD
          c.padTop = if (label.height > 0.0) label.height + 16.0 else GROUP_PAD
          c.padBottom = GROUP_PAD
          c.minW = label.width + 2.0 * GROUP_PAD - 12.0 + (if (crossed[i] && !tight) min(label.width + 24.0, 240.0) else 0.0)
        } else {
          view = baseView(node, label, max(label.width + 2.0 * GROUP_PAD, 80.0), label.height + 2.0 * GROUP_PAD, size)
          c = cnode(view.w, view.h)
        }
      } else if (node.classNode != null) {
        view = classView(node, node.classNode)
        c = cnode(view.w, view.h)
      } else if (node.shape == "note") {
        val label = layoutLabel(node.label, true, measurer, small, 260.0)
        view = baseView(node, label, max(label.width + 2.0 * PAD_X, 40.0), label.height + 2.0 * TITLE_PAD, small)
        c = cnode(view.w, view.h)
      } else {
        val label = layoutLabel(node.label, false, measurer, small, 200.0)
        view = baseView(node, label, max(label.width, 12.0) + 4.0, max(label.height, 12.0), small)
        c = cnode(view.w, view.h)
      }
      c.parent = node.parent
      c.seq = i.toDouble()
      views.add(view)
      cnodes.add(c)
    }

    val cedges = ArrayList<CEdge>()
    val drawn = ArrayList<GraphEdge>()
    val edgeLabels = ArrayList<Label>()
    val startRoom = ArrayList<Double>()
    val endRoom = ArrayList<Double>()
    val crowd = DoubleArray(views.size * 4)
    fun meet(item: Int, slot: Int, room: Double) {
      crowd[item * 4 + slot]++
      if (room > crowd[item * 4 + slot + 1]) crowd[item * 4 + slot + 1] = room
    }

    for (edge in graph.edges) {
      if (edge.source < 0 || edge.target < 0) continue
      val label = layoutLabel(edge.label, true, measurer, small, 200.0)
      val startW = cardWidth(edge.startLabelRight)
      val endW = cardWidth(edge.endLabelLeft)
      if (edge.source == edge.target) {
        views[edge.source].loops++
        cnodes[edge.source].w += 2.0 * (LOOP + (if (label.width > 0.0) label.width + 12.0 else 0.0))
      } else {
        meet(edge.source, 0, startW)
        meet(edge.target, 2, endW)
      }
      startRoom.add(startW)
      endRoom.add(endW)
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(
        CEdge(
          src = edge.source,
          dst = edge.target,
          minlen = 1,
          labelW = if (label.width > 0.0) label.width + 12.0 else 0.0,
          labelH = if (label.height > 0.0) label.height + 4.0 else 0.0,
        ),
      )
    }

    if (rootDir == Dir.TB || rootDir == Dir.BT) {
      for (i in views.indices) {
        if (views[i].node.classNode == null) continue
        var need = 0.0
        var slot = 0
        while (slot < 4) {
          val count = crowd[i * 4 + slot]
          val room = crowd[i * 4 + slot + 1]
          if (count > 1.0) need = max(need, (count - 1.0) * (if (room > 0.0) room + 24.0 else 14.0) + 24.0)
          slot += 2
        }
        need = min(need, 480.0)
        if (need > views[i].w) {
          cnodes[i].w += need - views[i].w
          views[i].w = need
        }
      }
    }

    var lettered = false
    for (i in drawn.indices) {
      if (startRoom[i] > 0.0 || endRoom[i] > 0.0) {
        lettered = true
        break
      }
    }
    var tallCards = 0.0
    if (rootDir == Dir.TB || rootDir == Dir.BT) {
      fun cardHeight(raw: String): Double =
        if (raw.isNotEmpty()) max(tinyHeight, mathText(raw, tiny)?.height ?: 0.0) else 0.0
      for (edge in drawn) {
        tallCards = max(tallCards, cardHeight(edge.startLabelRight) + cardHeight(edge.endLabelLeft) - 2.0 * tinyHeight)
      }
    }

    val layout = compoundLayout(
      cnodes,
      cedges,
      rootDir,
      LayeredOptions(
        nodeSep = numberOption(conf, "nodeSpacing", NODE_SEP),
        edgeSep = EDGE_SEP,
        rankSep = numberOption(conf, "rankSpacing", if (lettered) RANK_SEP + 16.0 else RANK_SEP) + tallCards,
        portSep = 20.0,
        apart = true,
      ),
    )

    val sides = LinkedHashMap<Int, MutableList<End>>()
    val cards = ArrayList<CardItem>()
    fun attach(ce: CEdge, at: Int, item: Int, room: Double, order: Int): End? {
      val route = ce.route
      val c = cnodes[item]
      val side = endSide(route, at, c)
      if (side < 0) return null
      val slack = (c.w - views[item].w) / 2.0
      if (side == 1) route[at] -= slack
      else if (side == 3) route[at] += slack
      val across = side and 1
      val toward = route[(if (at == 0) 3 else at - 3) + across]
      val bend = toward - route[at + across]
      val end = End(route, at, toward, order, room, side, if (across != 0) bend > 0.0 else bend >= 0.0)
      val key = item * 4 + side
      sides.getOrPut(key) { ArrayList() }.add(end)
      return end
    }

    val starts = ArrayList<End?>(cedges.size)
    val ends = ArrayList<End?>(cedges.size)
    for (i in cedges.indices) {
      val ce = cedges[i]
      val routed = ce.src != ce.dst && ce.route.size >= 6
      starts.add(if (routed) attach(ce, 0, ce.src, startRoom[i], i) else null)
      ends.add(if (routed) attach(ce, ce.route.size - 3, ce.dst, endRoom[i], i) else null)
    }

    fun onBorder(item: Int, x: Double, y: Double): Boolean {
      var g = cnodes[item].parent
      var hops = 0
      while (g >= 0 && hops < 10000) {
        val c = cnodes[g]
        val dx = abs(x - c.x)
        val dy = abs(y - c.y)
        if ((abs(dy - c.h / 2.0) < 0.5 && dx <= c.w / 2.0 + 0.5) ||
          (abs(dx - c.w / 2.0) < 0.5 && dy <= c.h / 2.0 + 0.5)
        ) {
          return true
        }
        g = cnodes[g].parent
        hops++
      }
      return false
    }

    val gaps = ArrayList<Double>()
    for ((key, list) in sides) {
      if (list.size < 2) continue
      val item = key shr 2
      val across = key and 1
      val length = if (across != 0) views[item].h else views[item].w
      list.sortWith { a, b ->
        val cmp = a.toward.compareTo(b.toward)
        if (cmp != 0) cmp else a.order - b.order
      }
      var total = 0.0
      gaps.clear()
      for (j in 0 until list.size - 1) {
        val a = list[j]
        val b = list[j + 1]
        var gap = if (across != 0) 20.0 else 24.0
        if (a.room > 0.0 && a.after) gap += if (across != 0) tinyHeight + 6.0 else a.room
        if (b.room > 0.0 && !b.after) gap += if (across != 0) tinyHeight + 6.0 else b.room
        gaps.add(gap)
        total += gap
      }
      val scale = min(1.0, (length - 24.0) / total)
      if (scale <= 0.0) continue
      var at = (if (across != 0) cnodes[item].y else cnodes[item].x) - (total * scale) / 2.0
      for (j in list.indices) {
        val endObj = list[j]
        val route = endObj.route
        val end = endObj.at
        val step = if (end == 0) 3 else -3
        val first = end + step
        var border = -1
        var k = first
        while (k >= 0 && k < route.size && abs(route[k + across] - route[first + across]) < 0.5) {
          if (onBorder(item, route[k], route[k + 1])) {
            border = k
            break
          }
          k += step
        }
        if (border >= 0 && abs(route[first + across] - at) <= 24.0) {
          var m = first
          while (m != border + step) {
            route[m + across] = at
            m += step
          }
        }
        route[end + across] = at
        if (j < gaps.size) at += gaps[j] * scale
      }
    }

    fun straighten(route: MutableList<Double>, end: End?, room: Double, first: Boolean) {
      if (end == null || room <= 0.0) return
      val across = end.side and 1
      val at = if (first) 0 else route.size - 3
      val along = at + 1 - across
      val reach = abs(route[(if (first) 3 else at - 3) + 1 - across] - route[along])
      val length = min(if (across != 0) room + 10.0 else tinyHeight + 6.0, reach * 0.35)
      if (length < 4.0) return
      val px = route[at]
      val py = route[at + 1]
      val pz = route[at + 2]
      val delta = (if (end.side == 0 || end.side == 3) -1.0 else 1.0) * length
      val nx = if (1 - across == 0) px + delta else px
      val ny = if (1 - across == 1) py + delta else py
      val insertAt = if (first) 3 else at
      route.add(insertAt, pz)
      route.add(insertAt, ny)
      route.add(insertAt, nx)
    }
    for (i in cedges.indices) {
      straighten(cedges[i].route, starts[i], startRoom[i], true)
      straighten(cedges[i].route, ends[i], endRoom[i], false)
    }

    var minX = 0.0
    var minY = 0.0
    var maxX = layout.width
    var maxY = layout.height
    fun card(parent: Int, raw: String, width: Double, x: Double, y: Double, side: Int, after: Boolean) {
      if (raw.isEmpty()) return
      val math = mathText(raw, tiny)
      val h = if (math != null) max(tinyHeight, math.height) else tinyHeight
      var cx = x
      var cy = y
      if ((side and 1) != 0) {
        cx += (if (side == 3) -1.0 else 1.0) * (5.0 + width / 2.0)
        cy += (if (after) 1.0 else -1.0) * (7.0 + h / 2.0)
      } else {
        cx += (if (after) 1.0 else -1.0) * (9.0 + width / 2.0)
        cy += (if (side == 0) -1.0 else 1.0) * (3.0 + h / 2.0)
      }
      cards.add(CardItem(decodeEntities(raw), math, cx, cy, width, h, parent))
      minX = min(minX, cx - width / 2.0)
      maxX = max(maxX, cx + width / 2.0)
      minY = min(minY, cy - h / 2.0)
      maxY = max(maxY, cy + h / 2.0)
    }

    val loopSeen = HashMap<Int, Int>()
    val loopAt = IntArray(cedges.size)
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val route = ce.route
      if (ce.src == ce.dst) {
        val k = loopSeen[ce.src] ?: 0
        loopSeen[ce.src] = k + 1
        loopAt[i] = k
        val c = cnodes[ce.src]
        val view = views[ce.src]
        val x = c.x + view.w / 2.0
        val spread = min(view.h / 2.0 - 4.0, 8.0 + k * 6.0)
        card(ce.src, edge.startLabelRight, startRoom[i], x, c.y - spread, 1, false)
        card(ce.dst, edge.endLabelLeft, endRoom[i], x, c.y + spread, 1, true)
        ce.labelX = c.x + view.w / 2.0 + LOOP + k * 8.0 + 4.0 + ce.labelW / 2.0
        ce.labelY = c.y
      } else if (route.size >= 6) {
        val last = route.size - 3
        val from = starts[i]
        val to = ends[i]
        card(ce.src, edge.startLabelRight, startRoom[i], route[0], route[1], from?.side ?: 2, from?.after ?: true)
        card(ce.dst, edge.endLabelLeft, endRoom[i], route[last], route[last + 1], to?.side ?: 0, to?.after ?: true)
      }
    }

    val available = options.maxWidth
    if (available != null && available > 0.0 && maxX - minX + 2.0 * pad > available) {
      val cardNodes = cards.map { item ->
        cnode(item.w, item.h, item.parent).apply {
          x = item.x
          y = item.y
        }
      }
      val wrapped = wrapComponents(cnodes + cardNodes, cedges, max(1.0, available - 2.0 * pad), numberOption(conf, "nodeSpacing", NODE_SEP))
      if (wrapped != null) {
        cards.forEachIndexed { idx, item ->
          item.x = cardNodes[idx].x
          item.y = cardNodes[idx].y
        }
        minX = 0.0
        minY = 0.0
        maxX = wrapped.width
        maxY = wrapped.height
      }
    }

    val ox = pad - minX
    val oy = pad - minY
    val width = ceil(maxX - minX + 2.0 * pad)
    val height = ceil(maxY - minY + 2.0 * pad)
    val links = ArrayList<LinkInfo>()

    val crossings: Crossings = HashMap()
    if (graph.nodes.isNotEmpty() && graph.nodes[0].isGroup) {
      for (e in cedges) markCrossings(crossings, e.route)
    }

    fun classSvg(view: View, cls: ClassNode, id: String, at: String): String {
      val w = view.w
      val h = view.h
      val style = view.style
      val left = -w / 2.0
      val top = -h / 2.0
      val memberSize = jsRound(view.fontSize * 0.875)
      val lineHeight = jsRound(memberSize * 1.5)
      val body = StringBuilder()
      body.append("<rect x=\"").append(num(left)).append("\" y=\"").append(num(top))
        .append("\" width=\"").append(num(w)).append("\" height=\"").append(num(h))
        .append("\" fill=\"var(--_s)\" stroke=\"var(--_b)\"").append(rounded(style.shape)).append("/>")
      val ink = inkFill(style)
      val first = top + view.titleH
      val second = first + view.attributesH
      if (h > view.titleH) {
        val stroke = if (!style.stroke.isNullOrEmpty()) " style=\"stroke:${esc(style.stroke)}\"" else ""
        body.append("<path class=\"pele-divider\" d=\"M").append(num(left)).append(',').append(num(first))
          .append('H').append(num(-left)).append('M').append(num(left)).append(',').append(num(second))
          .append('H').append(num(-left)).append("\" fill=\"none\" stroke=\"var(--_b)\"").append(stroke).append("/>")
      }
      var y = top + TITLE_PAD
      for (annotation in view.annotations) {
        when (annotation) {
          is AnnotationItem.Text -> {
            body.append("<text class=\"pele-annotation\" x=\"0\" y=\"")
              .append(num(y + tinyHeight / 2.0 + tiny * 0.35))
              .append("\" text-anchor=\"middle\" font-size=\"").append(num(tiny)).append('"')
              .append(ink.ifEmpty { " fill=\"var(--_m)\"" }).append('>')
              .append(esc(annotation.value)).append("</text>")
            y += tinyHeight
          }
          is AnnotationItem.Math -> {
            val ah = max(tinyHeight, annotation.label.height)
            body.append(
              labelSvg(
                annotation.label,
                0.0,
                y + ah / 2.0,
                " class=\"pele-annotation\" font-size=\"${num(tiny)}\"${ink.ifEmpty { " fill=\"var(--_m)\"" }}",
                options.icons,
              ),
            )
            y += ah
          }
        }
      }
      val titleSize = if (view.fontSize == size) "" else " font-size=\"${num(view.fontSize)}\""
      body.append(
        labelSvg(
          view.label,
          0.0,
          (y + first - TITLE_PAD) / 2.0,
          " class=\"pele-label\"$titleSize font-weight=\"var(--_hw)\"$ink${style.text}",
          options.icons,
        ),
      )

      fun lines(list: List<MemberLine>, kind: String, from: Double): String {
        val out = StringBuilder()
        var baseline = from + SECTION_PAD + lineHeight / 2.0 + memberSize * 0.35
        for (line in list) {
          val mark = when (line.classifier) {
            "$" -> " pele-static\"${if (style.text.isNotEmpty()) style.text.substring(0, style.text.length - 1) + "text-decoration:underline\"" else " style=\"text-decoration:underline\""}"
            "*" -> " pele-abstract\" font-style=\"italic\"${style.text}"
            else -> "\"${style.text}"
          }
          out.append("<text class=\"pele-member pele-").append(kind).append(mark)
            .append(" x=\"").append(num(left + PAD_X)).append("\" y=\"").append(num(baseline)).append("\">")
            .append(esc(line.text)).append("</text>")
          baseline += lineHeight
        }
        return out.toString()
      }

      if (view.attributes.isNotEmpty() || view.methods.isNotEmpty()) {
        body.append("<g class=\"pele-members\" font-size=\"").append(num(memberSize)).append('"').append(ink)
          .append(if (mono(style)) " font-family=\"${Theme.FONT_MONO}\"" else "")
          .append('>').append(lines(view.attributes, "attribute", first)).append(lines(view.methods, "method", second)).append("</g>")
      }
      var finalBody = body.toString()
      val tip = cls.tooltip
      if (!tip.isNullOrEmpty()) finalBody = "<title>${escText(tip)}</title>$finalBody"
      val clsLink = cls.link
      if (!clsLink.isNullOrEmpty()) {
        val targetAttr = if (!cls.linkTarget.isNullOrEmpty() && cls.linkTarget in TARGETS) " target=\"${cls.linkTarget}\"" else ""
        finalBody = linked(finalBody, clsLink, cls.id, links, options, targetAttr)
      }
      return "<g class=\"pele-node pele-class${classNames(RE_DEFAULT_PREFIX.matcher(cls.cssClasses).replaceFirst(""))}\" data-id=\"$id\"$at>$finalBody</g>"
    }

    val clusters = StringBuilder()
    val struckTitles = StringBuilder()
    val nodesOut = StringBuilder()
    for (i in views.indices) {
      val view = views[i]
      val c = cnodes[i]
      val node = view.node
      val x = c.x + ox
      val y = c.y + oy
      val id = escText(node.id)
      val w = if (c.isGroup) c.w else view.w
      val h = if (c.isGroup) c.h else view.h
      if (node.isGroup) {
        val titleX = if (c.isGroup) clusterTitleX(c, view.label.width, crossings, GROUP_PAD) else c.x
        val titleY = y - h / 2.0 + 8.0 + view.label.height / 2.0
        val titleAttrs = " class=\"pele-cluster-label\" fill=\"var(--_m)\""
        val struck = c.isGroup && titleCrossed(c, view.label.width, titleX, crossings)
        if (struck) struckTitles.append(struckTitle(view.label, titleX + ox, titleY, titleAttrs, id, cnodes, i))
        clusters.append("<g class=\"pele-cluster pele-namespace\" data-id=\"").append(id).append("\">")
          .append("<rect x=\"").append(num(x - w / 2.0)).append("\" y=\"").append(num(y - h / 2.0))
          .append("\" width=\"").append(num(w)).append("\" height=\"").append(num(h))
          .append("\" fill=\"var(--_a)\" fill-opacity=\"0.5\" stroke=\"var(--_b)\"").append(Theme.ROUNDED).append("/>")
          .append(if (struck) "" else labelSvg(view.label, titleX + ox, titleY, titleAttrs))
          .append("</g>")
        continue
      }
      val at = " transform=\"translate(${num(x)},${num(y)})\""
      if (node.classNode != null) {
        nodesOut.append(classSvg(view, node.classNode, id, at))
      } else if (node.shape == "note") {
        val r = w / 2.0
        val t = -h / 2.0
        nodesOut.append("<g class=\"pele-node pele-note\" data-id=\"").append(id).append('"').append(at).append('>')
          .append("<path d=\"M").append(num(-r)).append(',').append(num(t)).append('H').append(num(r - FOLD))
          .append('L').append(num(r)).append(',').append(num(t + FOLD)).append('V').append(num(-t)).append('H').append(num(-r))
          .append("Z\" fill=\"var(--_a)\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"/>")
          .append("<path d=\"M").append(num(r - FOLD)).append(',').append(num(t)).append('V').append(num(t + FOLD))
          .append('H').append(num(r)).append("\" fill=\"none\" stroke=\"var(--_b)\" stroke-linejoin=\"round\"/>")
          .append(labelSvg(view.label, 0.0, 0.0, " class=\"pele-label\" font-size=\"${num(small)}\"", options.icons))
          .append("</g>")
      } else {
        nodesOut.append("<g class=\"pele-node pele-interface\" data-id=\"").append(id).append('"').append(at).append('>')
          .append(labelSvg(view.label, 0.0, 0.0, " class=\"pele-label\" font-size=\"${num(small)}\"", options.icons))
          .append("</g>")
      }
    }

    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val startType = edge.arrowTypeStart
      val endType = edge.arrowTypeEnd
      val startTrim = ClassMarkers.classMarkerTrim(startType)
      val endTrim = ClassMarkers.classMarkerTrim(endType)
      val path: EdgePath = if (ce.src == ce.dst) {
        val c = cnodes[ce.src]
        val view = views[ce.src]
        val k = loopAt[i]
        val x = c.x + ox + view.w / 2.0
        val y = c.y + oy
        val spread = min(view.h / 2.0 - 4.0, 8.0 + k * 6.0)
        val reachDist = LOOP + k * 8.0
        EdgePath(
          d = "M${num(x + startTrim)},${num(y - spread)}C${num(x + reachDist + startTrim)},${num(y - spread)} ${num(x + reachDist + endTrim)},${num(y + spread)} ${num(x + endTrim)},${num(y + spread)}",
          sx = x,
          sy = y - spread,
          sdx = -1.0,
          sdy = 0.0,
          ex = x,
          ey = y + spread,
          edx = -1.0,
          edy = 0.0,
        )
      } else {
        val route = ce.route
        var k = 0
        while (k < route.size) {
          route[k] += ox
          route[k + 1] += oy
          k += 3
        }
        routePath(route, null, startTrim, endTrim)
      }
      val attrs = when (edge.pattern) {
        "dashed" -> " stroke-dasharray=\"6 4\""
        "dotted" -> " stroke-dasharray=\"2 4\""
        else -> ""
      }
      edgesOut.append("<g class=\"pele-edge").append(if (edge.pattern == "dotted") " pele-note-edge" else " pele-relation")
        .append("\" data-id=\"").append(escText(edge.id)).append("\"><path d=\"").append(path.d).append('"').append(attrs).append("/>")
        .append(ClassMarkers.classMarker(startType, path.sx, path.sy, path.sdx, path.sdy, LINE))
        .append(ClassMarkers.classMarker(endType, path.ex, path.ey, path.edx, path.edy, LINE))
        .append("</g>")
      if (label.width > 0.0) {
        labelsOut.append(edgeLabelSvg(edge.id, label, ce.labelX + ox, ce.labelY + oy, "", options.icons))
      }
    }

    val cardsOut = StringBuilder()
    for (item in cards) {
      if (item.math != null) {
        cardsOut.append(labelSvg(item.math, item.x + ox, item.y + oy, " class=\"pele-cardinality\"", options.icons))
      } else {
        cardsOut.append("<text class=\"pele-cardinality\" x=\"").append(num(item.x + ox))
          .append("\" y=\"").append(num(item.y + oy + tiny * 0.35))
          .append("\" text-anchor=\"middle\">").append(esc(item.text)).append("</text>")
      }
    }

    val content = StringBuilder()
    if (clusters.isNotEmpty()) content.append("<g class=\"pele-clusters\">").append(clusters).append("</g>")
    if (edgesOut.isNotEmpty()) content.append("<g class=\"pele-edges\" fill=\"none\" stroke=\"").append(LINE).append("\" stroke-linecap=\"round\">").append(edgesOut).append("</g>")
    if (struckTitles.isNotEmpty()) content.append("<g class=\"pele-cluster-titles\">").append(struckTitles).append("</g>")
    if (labelsOut.isNotEmpty()) content.append("<g class=\"pele-edge-labels\" font-size=\"").append(num(small)).append("\">").append(labelsOut).append("</g>")
    if (cardsOut.isNotEmpty()) content.append("<g class=\"pele-cardinalities\" font-size=\"").append(num(tiny)).append("\" fill=\"var(--_m)\">").append(cardsOut).append("</g>")
    content.append("<g class=\"pele-nodes\">").append(nodesOut).append("</g>")

    val titled = withTitle(db.title, measurer, size, pad, width, height, content.toString())
    val outW = titled.width.toInt()
    val outH = titled.height.toInt()
    val svg = svgDocument("class", outW, outH, size, options, Accessible(db.accTitle, db.accDescr), titled.content)
    return Rendered(svg, outW, outH, links)
  }
}
