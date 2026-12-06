package io.pele.diagrams.c4

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth.tighten
import io.pele.diagrams.common.FitWidth.titleRoom
import io.pele.diagrams.common.LiteralLabel.leftLabelSvg
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Edges.ARROW
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeInk
import io.pele.svg.Edges.fillUnder
import io.pele.svg.Edges.hollowOn
import io.pele.svg.Edges.marker
import io.pele.svg.Edges.markerTrim
import io.pele.svg.Edges.casing
import io.pele.svg.FillRegion
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root.svgDocument
import io.pele.svg.Shapes.drawShape
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.text.Label
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.LinkInfo
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.jsParseInt
import io.pele.util.JsHelpers.jsRoundLong
import io.pele.util.JsHelpers.matchStickyEnd
import io.pele.util.UrlSanitizer.linked
import io.pele.util.UrlSanitizer.sanitizeUrl
import java.util.IdentityHashMap
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class C4Named(val key: String, val value: String)

internal sealed interface C4Attr {
  data class Str(val value: String) : C4Attr
  data class Named(val named: C4Named) : C4Attr
}

internal open class C4Element(
  var alias: String = "",
  var label: String = "",
  var aliasAttr: C4Named? = null,
  var labelAttr: C4Named? = null,
  var parent: C4Boundary? = null,
  var typeName: String? = null,
  var descr: String? = null,
  var techn: String? = null,
  var sprite: String? = null,
  var tags: String? = null,
  var link: String? = null,
  var bgColor: String? = null,
  var fontColor: String? = null,
  var borderColor: String? = null,
  var shadowing: String? = null,
  var shape: String? = null,
  var legendText: String? = null,
  var legendSprite: String? = null,
  var extra: MutableMap<String, String>? = null,
)

internal class C4Shape(var kind: String = "") : C4Element()

internal class C4Boundary(var nodeType: String? = null) : C4Element()

internal class C4Rel(
  var type: String,
  var from: String = "",
  var to: String = "",
  var label: String = "",
  var fromAttr: C4Named? = null,
  var toAttr: C4Named? = null,
  var labelAttr: C4Named? = null,
  var techn: String? = null,
  var descr: String? = null,
  var sprite: String? = null,
  var tags: String? = null,
  var link: String? = null,
  var textColor: String? = null,
  var lineColor: String? = null,
  var offsetX: Double? = null,
  var offsetY: Double? = null,
  var extra: MutableMap<String, String>? = null,
)

internal class C4Db : DiagramModel {
  override val type = DiagramType.C4
  var c4Type: String? = null
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set
  val shapes = ArrayList<C4Shape>()
  val boundaries = ArrayList<C4Boundary>().apply {
    add(C4Boundary().apply {
      alias = "global"
      label = "global"
      typeName = "global"
    })
  }
  val rels = ArrayList<C4Rel>()
  var shapeInRow = 4
  var boundaryInRow = 2

  private val shapeIndex = HashMap<String, C4Shape>()
  private val boundaryIndex = HashMap<String, C4Boundary>()
  private val relIndex = HashMap<String, HashMap<String, C4Rel>>()
  private var current: C4Boundary = boundaries[0]
  private val stack = ArrayList<C4Boundary>()

  fun setAccDescription(descr: String) {
    accDescr = descr.replace(RE_NL_WS, "\n")
  }

  private fun setElementField(target: C4Element, field: String, value: String) {
    when (field) {
      "label" -> target.label = value
      "type" -> target.typeName = value
      "descr" -> target.descr = value
      "techn" -> target.techn = value
      "sprite" -> target.sprite = value
      "tags" -> target.tags = value
      "link" -> target.link = value
      "bgColor" -> target.bgColor = value
      "fontColor" -> target.fontColor = value
      "borderColor" -> target.borderColor = value
      "shadowing" -> target.shadowing = value
      "shape" -> target.shape = value
      "legendText" -> target.legendText = value
      "legendSprite" -> target.legendSprite = value
    }
  }

  private fun setRelField(target: C4Rel, field: String, value: String) {
    when (field) {
      "label" -> target.label = value
      "descr" -> target.descr = value
      "techn" -> target.techn = value
      "sprite" -> target.sprite = value
      "tags" -> target.tags = value
      "link" -> target.link = value
      "textColor" -> target.textColor = value
      "lineColor" -> target.lineColor = value
    }
  }

  private fun named(target: C4Element, attr: C4Named) {
    if (attr.key in ELEMENT_FIELDS) {
      setElementField(target, attr.key, attr.value)
    } else {
      val map = target.extra ?: LinkedHashMap<String, String>().also { target.extra = it }
      map[attr.key] = attr.value
    }
  }

  private fun named(target: C4Rel, attr: C4Named) {
    when (attr.key) {
      "offsetX" -> target.offsetX = jsParseInt(attr.value)
      "offsetY" -> target.offsetY = jsParseInt(attr.value)
      in REL_FIELDS -> setRelField(target, attr.key, attr.value)
      else -> {
        val map = target.extra ?: LinkedHashMap<String, String>().also { target.extra = it }
        map[attr.key] = attr.value
      }
    }
  }

  private fun put(target: C4Element, field: String, attr: C4Attr?) {
    if (attr == null) return
    when (attr) {
      is C4Attr.Str -> setElementField(target, field, attr.value)
      is C4Attr.Named -> named(target, attr.named)
    }
  }

  private fun put(target: C4Rel, field: String, attr: C4Attr?) {
    if (attr == null) return
    when (attr) {
      is C4Attr.Str -> setRelField(target, field, attr.value)
      is C4Attr.Named -> named(target, attr.named)
    }
  }

  private fun text(target: C4Element, field: String, attr: C4Attr?) {
    if (attr == null) {
      if (field == "descr" && target.descr == null) target.descr = ""
      else if (field == "techn" && target.techn == null) target.techn = ""
    } else {
      put(target, field, attr)
    }
  }

  private fun text(target: C4Rel, field: String, attr: C4Attr?) {
    if (attr == null) {
      if (field == "descr" && target.descr == null) target.descr = ""
      else if (field == "techn" && target.techn == null) target.techn = ""
    } else {
      put(target, field, attr)
    }
  }

  private fun setLabel(target: C4Element, attr: C4Attr?) {
    target.labelAttr = null
    if (attr is C4Attr.Named) {
      target.label = ""
      target.labelAttr = attr.named
      named(target, attr.named)
    } else {
      target.label = (attr as? C4Attr.Str)?.value ?: ""
    }
  }

  private fun setLabel(target: C4Rel, attr: C4Attr?) {
    target.labelAttr = null
    if (attr is C4Attr.Named) {
      target.label = ""
      target.labelAttr = attr.named
      named(target, attr.named)
    } else {
      target.label = (attr as? C4Attr.Str)?.value ?: ""
    }
  }

  private fun <E : C4Element> element(
    list: MutableList<E>,
    index: MutableMap<String, E>,
    alias: C4Attr?,
    title: C4Attr?,
    create: () -> E,
  ): E {
    var el = if (alias is C4Attr.Str) index[alias.value] else null
    if (el == null) {
      el = create()
      list.add(el)
      if (alias is C4Attr.Str) {
        el.alias = alias.value
        index[alias.value] = el
      } else if (alias is C4Attr.Named) {
        el.aliasAttr = alias.named
        named(el, alias.named)
      }
    }
    setLabel(el, title)
    return el
  }

  fun addPersonOrSystem(kind: String, attrs: List<C4Attr>) {
    val shape = element(shapes, shapeIndex, attrs.getOrNull(0), attrs.getOrNull(1)) { C4Shape() }
    text(shape, "descr", attrs.getOrNull(2))
    finishShape(shape, kind, attrs, 3)
  }

  fun addContainer(kind: String, attrs: List<C4Attr>) {
    val shape = element(shapes, shapeIndex, attrs.getOrNull(0), attrs.getOrNull(1)) { C4Shape() }
    text(shape, "techn", attrs.getOrNull(2))
    text(shape, "descr", attrs.getOrNull(3))
    finishShape(shape, kind, attrs, 4)
  }

  fun addComponent(kind: String, attrs: List<C4Attr>) {
    addContainer(kind, attrs)
  }

  private fun finishShape(shape: C4Shape, kind: String, attrs: List<C4Attr>, at: Int) {
    put(shape, "sprite", attrs.getOrNull(at))
    put(shape, "tags", attrs.getOrNull(at + 1))
    put(shape, "link", attrs.getOrNull(at + 2))
    shape.kind = kind
    shape.parent = current
  }

  private fun boundary(attrs: List<C4Attr>, fallback: String): C4Boundary {
    val b = element(boundaries, boundaryIndex, attrs.getOrNull(0), attrs.getOrNull(1)) { C4Boundary() }
    if (attrs.getOrNull(2) == null) b.typeName = fallback else put(b, "type", attrs[2])
    return b
  }

  private fun open(boundary: C4Boundary) {
    boundary.parent = current
    stack.add(current)
    current = boundary
  }

  fun addPersonOrSystemBoundary(attrs: List<C4Attr>, fallback: String = "system") {
    val b = boundary(attrs, fallback)
    put(b, "tags", attrs.getOrNull(3))
    put(b, "link", attrs.getOrNull(4))
    open(b)
  }

  fun addContainerBoundary(attrs: List<C4Attr>) {
    addPersonOrSystemBoundary(attrs, "container")
  }

  fun addDeploymentNode(nodeType: String, attrs: List<C4Attr>) {
    val b = boundary(attrs, "node")
    text(b, "descr", attrs.getOrNull(3))
    put(b, "sprite", attrs.getOrNull(4))
    put(b, "tags", attrs.getOrNull(5))
    put(b, "link", attrs.getOrNull(6))
    b.nodeType = nodeType
    open(b)
  }

  fun popBoundaryParseStack() {
    current = if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) else boundaries[0]
  }

  fun addRel(type: String, attrs: List<C4Attr>) {
    val from = attrs.getOrNull(0) ?: return
    val to = attrs.getOrNull(1) ?: return
    val labelAttr = attrs.getOrNull(2) ?: return
    val known = from is C4Attr.Str && to is C4Attr.Str
    var rel = if (known) relIndex[(from as C4Attr.Str).value]?.get((to as C4Attr.Str).value) else null
    if (rel == null) {
      rel = C4Rel(type)
      rels.add(rel)
      if (known) {
        val f = (from as C4Attr.Str).value
        val t = (to as C4Attr.Str).value
        relIndex.getOrPut(f) { HashMap() }[t] = rel
      }
      if (from is C4Attr.Str) rel.from = from.value else if (from is C4Attr.Named) rel.fromAttr = from.named
      if (to is C4Attr.Str) rel.to = to.value else if (to is C4Attr.Named) rel.toAttr = to.named
    }
    rel.type = type
    setLabel(rel, labelAttr)
    text(rel, "techn", attrs.getOrNull(3))
    text(rel, "descr", attrs.getOrNull(4))
    put(rel, "sprite", attrs.getOrNull(5))
    put(rel, "tags", attrs.getOrNull(6))
    put(rel, "link", attrs.getOrNull(7))
  }

  fun getC4Shape(alias: String): C4Element? = shapeIndex[alias] ?: boundaryIndex[alias]

  fun updateElStyle(attrs: List<C4Attr>) {
    val alias = (attrs.getOrNull(0) as? C4Attr.Str)?.value ?: return
    val el = getC4Shape(alias) ?: return
    when (el) {
      is C4Shape -> {
        put(el, "bgColor", attrs.getOrNull(1))
        put(el, "fontColor", attrs.getOrNull(2))
        put(el, "borderColor", attrs.getOrNull(3))
        put(el, "shadowing", attrs.getOrNull(4))
        put(el, "shape", attrs.getOrNull(5))
        put(el, "sprite", attrs.getOrNull(6))
        put(el, "techn", attrs.getOrNull(7))
        put(el, "legendText", attrs.getOrNull(8))
        put(el, "legendSprite", attrs.getOrNull(9))
      }
      is C4Boundary -> {
        put(el, "bgColor", attrs.getOrNull(1))
        put(el, "fontColor", attrs.getOrNull(2))
        put(el, "borderColor", attrs.getOrNull(3))
        put(el, "shadowing", attrs.getOrNull(4))
        put(el, "shape", attrs.getOrNull(5))
        put(el, "sprite", attrs.getOrNull(6))
        put(el, "techn", attrs.getOrNull(7))
        put(el, "legendText", attrs.getOrNull(8))
        put(el, "legendSprite", attrs.getOrNull(9))
      }
    }
  }

  fun updateRelStyle(attrs: List<C4Attr>) {
    val from = attrs.getOrNull(0) as? C4Attr.Str ?: return
    val to = attrs.getOrNull(1) as? C4Attr.Str ?: return
    val rel = relIndex[from.value]?.get(to.value) ?: return
    put(rel, "textColor", attrs.getOrNull(2))
    put(rel, "lineColor", attrs.getOrNull(3))
    val x = attrs.getOrNull(4)
    val y = attrs.getOrNull(5)
    when (x) {
      is C4Attr.Str -> rel.offsetX = jsParseInt(x.value)
      is C4Attr.Named -> named(rel, x.named)
      null -> {}
    }
    when (y) {
      is C4Attr.Str -> rel.offsetY = jsParseInt(y.value)
      is C4Attr.Named -> named(rel, y.named)
      null -> {}
    }
  }

  fun updateLayoutConfig(attrs: List<C4Attr>) {
    fun count(attr: C4Attr?): Double {
      val s = when (attr) {
        null -> return Double.NaN
        is C4Attr.Str -> attr.value
        is C4Attr.Named -> attr.named.value
      }
      return jsParseInt(s)
    }
    val shapesCount = count(attrs.getOrNull(0))
    val boundariesCount = count(attrs.getOrNull(1))
    if (shapesCount >= 1.0) shapeInRow = shapesCount.toInt()
    if (boundariesCount >= 1.0) boundaryInRow = boundariesCount.toInt()
  }

  companion object {
    private val RE_NL_WS = Regex("\\n\\s+")
    private val ELEMENT_FIELDS = setOf(
      "label", "type", "descr", "techn", "sprite", "tags", "link",
      "bgColor", "fontColor", "borderColor", "shadowing", "shape", "legendText", "legendSprite",
    )
    private val REL_FIELDS = setOf("label", "descr", "techn", "sprite", "tags", "link", "textColor", "lineColor")
  }
}

private object C4Tokens {
  const val END = 0
  const val ERROR = 1
  const val DIRECTION_TB = 2
  const val DIRECTION_BT = 3
  const val DIRECTION_RL = 4
  const val DIRECTION_LR = 5
  const val TITLE = 6
  const val ACC_DESCRIPTION = 7
  const val ACC_TITLE = 8
  const val ACC_TITLE_VALUE = 9
  const val ACC_DESCR = 10
  const val ACC_DESCR_VALUE = 11
  const val ACC_DESCR_MULTILINE_VALUE = 12
  const val NEWLINE = 13
  const val C4_CONTEXT = 14
  const val C4_CONTAINER = 15
  const val C4_COMPONENT = 16
  const val C4_DYNAMIC = 17
  const val C4_DEPLOYMENT = 18
  const val PERSON = 19
  const val PERSON_EXT = 20
  const val SYSTEM = 21
  const val SYSTEM_DB = 22
  const val SYSTEM_QUEUE = 23
  const val SYSTEM_EXT = 24
  const val SYSTEM_EXT_DB = 25
  const val SYSTEM_EXT_QUEUE = 26
  const val CONTAINER = 27
  const val CONTAINER_DB = 28
  const val CONTAINER_QUEUE = 29
  const val CONTAINER_EXT = 30
  const val CONTAINER_EXT_DB = 31
  const val CONTAINER_EXT_QUEUE = 32
  const val COMPONENT = 33
  const val COMPONENT_DB = 34
  const val COMPONENT_QUEUE = 35
  const val COMPONENT_EXT = 36
  const val COMPONENT_EXT_DB = 37
  const val COMPONENT_EXT_QUEUE = 38
  const val ENTERPRISE_BOUNDARY = 39
  const val SYSTEM_BOUNDARY = 40
  const val BOUNDARY = 41
  const val CONTAINER_BOUNDARY = 42
  const val NODE = 43
  const val NODE_L = 44
  const val NODE_R = 45
  const val REL = 46
  const val BIREL = 47
  const val REL_U = 48
  const val REL_D = 49
  const val REL_L = 50
  const val REL_R = 51
  const val REL_B = 52
  const val REL_INDEX = 53
  const val UPDATE_EL_STYLE = 54
  const val UPDATE_REL_STYLE = 55
  const val UPDATE_LAYOUT_CONFIG = 56
  const val EOF_IN_STRUCT = 57
  const val ATTRIBUTE_EMPTY = 58
  const val STR = 59
  const val STR_KEY = 60
  const val STR_VALUE = 61
  const val LBRACE = 62
  const val RBRACE = 63
  const val EOF = 64

  val NAMES = arrayOf(
    "\$end",
    "INVALID",
    "direction_tb",
    "direction_bt",
    "direction_rl",
    "direction_lr",
    "title",
    "accDescription",
    "acc_title",
    "acc_title_value",
    "acc_descr",
    "acc_descr_value",
    "acc_descr_multiline_value",
    "NEWLINE",
    "C4_CONTEXT",
    "C4_CONTAINER",
    "C4_COMPONENT",
    "C4_DYNAMIC",
    "C4_DEPLOYMENT",
    "PERSON",
    "PERSON_EXT",
    "SYSTEM",
    "SYSTEM_DB",
    "SYSTEM_QUEUE",
    "SYSTEM_EXT",
    "SYSTEM_EXT_DB",
    "SYSTEM_EXT_QUEUE",
    "CONTAINER",
    "CONTAINER_DB",
    "CONTAINER_QUEUE",
    "CONTAINER_EXT",
    "CONTAINER_EXT_DB",
    "CONTAINER_EXT_QUEUE",
    "COMPONENT",
    "COMPONENT_DB",
    "COMPONENT_QUEUE",
    "COMPONENT_EXT",
    "COMPONENT_EXT_DB",
    "COMPONENT_EXT_QUEUE",
    "ENTERPRISE_BOUNDARY",
    "SYSTEM_BOUNDARY",
    "BOUNDARY",
    "CONTAINER_BOUNDARY",
    "NODE",
    "NODE_L",
    "NODE_R",
    "REL",
    "BIREL",
    "REL_U",
    "REL_D",
    "REL_L",
    "REL_R",
    "REL_B",
    "REL_INDEX",
    "UPDATE_EL_STYLE",
    "UPDATE_REL_STYLE",
    "UPDATE_LAYOUT_CONFIG",
    "EOF_IN_STRUCT",
    "ATTRIBUTE_EMPTY",
    "STR",
    "STR_KEY",
    "STR_VALUE",
    "LBRACE",
    "RBRACE",
    "EOF",
  )
}

private object C4Lexer {
  private const val S_INITIAL = 0
  private const val S_STRUCT = 1
  private const val S_ATTRIBUTE = 2
  private const val S_STRING = 3
  private const val S_STRING_KV = 4
  private const val S_STRING_KV_KEY = 5
  private const val S_STRING_KV_VALUE = 6
  private const val S_ACC = 7
  private const val S_ACC_DESCR_MULTILINE = 8

  private val KEYWORDS = mapOf(
    "C4Context" to C4Tokens.C4_CONTEXT,
    "C4Container" to C4Tokens.C4_CONTAINER,
    "C4Component" to C4Tokens.C4_COMPONENT,
    "C4Dynamic" to C4Tokens.C4_DYNAMIC,
    "C4Deployment" to C4Tokens.C4_DEPLOYMENT,
    "Person" to C4Tokens.PERSON,
    "Person_Ext" to C4Tokens.PERSON_EXT,
    "System" to C4Tokens.SYSTEM,
    "SystemDb" to C4Tokens.SYSTEM_DB,
    "SystemQueue" to C4Tokens.SYSTEM_QUEUE,
    "System_Ext" to C4Tokens.SYSTEM_EXT,
    "SystemDb_Ext" to C4Tokens.SYSTEM_EXT_DB,
    "SystemQueue_Ext" to C4Tokens.SYSTEM_EXT_QUEUE,
    "Container" to C4Tokens.CONTAINER,
    "ContainerDb" to C4Tokens.CONTAINER_DB,
    "ContainerQueue" to C4Tokens.CONTAINER_QUEUE,
    "Container_Ext" to C4Tokens.CONTAINER_EXT,
    "ContainerDb_Ext" to C4Tokens.CONTAINER_EXT_DB,
    "ContainerQueue_Ext" to C4Tokens.CONTAINER_EXT_QUEUE,
    "Component" to C4Tokens.COMPONENT,
    "ComponentDb" to C4Tokens.COMPONENT_DB,
    "ComponentQueue" to C4Tokens.COMPONENT_QUEUE,
    "Component_Ext" to C4Tokens.COMPONENT_EXT,
    "ComponentDb_Ext" to C4Tokens.COMPONENT_EXT_DB,
    "ComponentQueue_Ext" to C4Tokens.COMPONENT_EXT_QUEUE,
    "Enterprise_Boundary" to C4Tokens.ENTERPRISE_BOUNDARY,
    "System_Boundary" to C4Tokens.SYSTEM_BOUNDARY,
    "Boundary" to C4Tokens.BOUNDARY,
    "Container_Boundary" to C4Tokens.CONTAINER_BOUNDARY,
    "Deployment_Node" to C4Tokens.NODE,
    "Node" to C4Tokens.NODE,
    "Node_L" to C4Tokens.NODE_L,
    "Node_R" to C4Tokens.NODE_R,
    "Rel" to C4Tokens.REL,
    "BiRel" to C4Tokens.BIREL,
    "Rel_Up" to C4Tokens.REL_U,
    "Rel_U" to C4Tokens.REL_U,
    "Rel_Down" to C4Tokens.REL_D,
    "Rel_D" to C4Tokens.REL_D,
    "Rel_Left" to C4Tokens.REL_L,
    "Rel_L" to C4Tokens.REL_L,
    "Rel_Right" to C4Tokens.REL_R,
    "Rel_R" to C4Tokens.REL_R,
    "Rel_Back" to C4Tokens.REL_B,
    "RelIndex" to C4Tokens.REL_INDEX,
    "UpdateElementStyle" to C4Tokens.UPDATE_EL_STYLE,
    "UpdateRelStyle" to C4Tokens.UPDATE_REL_STYLE,
    "UpdateLayoutConfig" to C4Tokens.UPDATE_LAYOUT_CONFIG,
  )

  private const val JS_WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private const val JS_HWS = "[ \\t\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private val RE_DIRECTION = arrayOf(
    Pattern.compile(".*direction$JS_WS+TB[^\\n]*"),
    Pattern.compile(".*direction$JS_WS+BT[^\\n]*"),
    Pattern.compile(".*direction$JS_WS+RL[^\\n]*"),
    Pattern.compile(".*direction$JS_WS+LR[^\\n]*"),
  )
  private val RE_LINE_END = Pattern.compile("[\\n\\r\\u2028\\u2029]")
  private val RE_BARE_TITLE = Pattern.compile("title$JS_HWS*(?=[\\r\\n]|$)$JS_WS*")

  class TokenStream(
    val types: IntArray,
    val starts: IntArray,
    val ends: IntArray,
  )

  fun tokenize(src: String): TokenStream {
    val n = src.length
    val types = ArrayList<Int>()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    var state = S_INITIAL
    var accValue = C4Tokens.ACC_TITLE_VALUE
    var p = 0
    var done = false
    var dirNext = -2
    var lineEnd = -1
    var dirFailed = 0

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      starts.add(s)
      ends.add(e)
      p = e
    }

    fun skipWs(qStart: Int): Int {
      var q = qStart
      while (q < n && isSpace(charCodeAt(src, q))) q++
      return q
    }

    fun upTo(ch: Char, from: Int): Int {
      val q = src.indexOf(ch, from)
      return if (q == -1) n else q
    }

    fun statement(word: String, type: Int): Boolean {
      var q = p + word.length
      if (!src.startsWith(word, p) || !isSpace(charCodeAt(src, q))) return false
      val from = ++q
      while (q < n) {
        val c = charCodeAt(src, q)
        if (c == 35 || c == 10 || c == 59) break
        q++
      }
      if (q == from) return false
      emit(type, p, q)
      return true
    }

    while (true) {
      if (done) {
        emit(C4Tokens.END, n, n)
        break
      }
      if (p >= n) done = true
      val c = charCodeAt(src, p)
      if (state == S_INITIAL) {
        if (p >= n) {
          emit(C4Tokens.EOF, n, n)
          continue
        }
        if (dirNext != -1 && p >= dirFailed) {
          if (dirNext < p) dirNext = src.indexOf("direction", p)
          if (dirNext != -1) {
            if (lineEnd < p) {
              val m = RE_LINE_END.matcher(src)
              lineEnd = if (m.find(p)) m.start() else n
            }
            if (dirNext < lineEnd) {
              var matched = false
              var i = 0
              while (i < 4 && !matched) {
                val e = matchStickyEnd(RE_DIRECTION[i], src, p)
                if (e >= 0) {
                  emit(C4Tokens.DIRECTION_TB + i, p, e)
                  matched = true
                }
                i++
              }
              if (matched) continue
              dirFailed = lineEnd
            }
          }
        }
        if (c == 116) {
          val e = matchStickyEnd(RE_BARE_TITLE, src, p)
          if (e >= 0) {
            p = e
            continue
          }
          if (statement("title", C4Tokens.TITLE)) continue
        }
        if (c == 97) {
          if (statement("accDescription", C4Tokens.ACC_DESCRIPTION)) continue
          val title = src.startsWith("accTitle", p)
          if (title || src.startsWith("accDescr", p)) {
            val q = skipWs(p + 8)
            val d = charCodeAt(src, q)
            if (d == 58) {
              emit(if (title) C4Tokens.ACC_TITLE else C4Tokens.ACC_DESCR, p, skipWs(q + 1))
              accValue = if (title) C4Tokens.ACC_TITLE_VALUE else C4Tokens.ACC_DESCR_VALUE
              state = S_ACC
              continue
            }
            if (d == 123 && !title) {
              p = skipWs(q + 1)
              state = S_ACC_DESCR_MULTILINE
              continue
            }
          }
        }
        if (c == 37 && charCodeAt(src, p + 1) == 37) {
          var q = upTo('\n', p + 2)
          while (q < n && (charCodeAt(src, q) == 10 || charCodeAt(src, q) == 13)) q++
          p = q
          continue
        }
        if (isSpace(c)) {
          var q = p
          var last = -1
          while (q < n) {
            val d = charCodeAt(src, q)
            if (!isSpace(d)) break
            if (d == 10) last = q
            q++
          }
          if (last != -1) emit(C4Tokens.NEWLINE, p, last + 1) else p = q
          continue
        }
        if (c == 123) {
          emit(C4Tokens.LBRACE, p, p + 1)
          continue
        }
        if (c == 125) {
          emit(C4Tokens.RBRACE, p, p + 1)
          continue
        }
        if (isWord(c)) {
          var q = p + 1
          while (q < n && isWord(charCodeAt(src, q))) q++
          val type = if (q - p <= 19) KEYWORDS[src.substring(p, q)] else null
          if (type != null) {
            if (type > C4Tokens.C4_DEPLOYMENT) state = S_STRUCT
            emit(type, p, q)
            continue
          }
        }
        emit(C4Tokens.ERROR, p, p)
        break
      }
      if (state == S_STRUCT) {
        if (p >= n) {
          emit(C4Tokens.EOF_IN_STRUCT, n, n)
        } else if (c == 40) {
          var q = p + 1
          while (charCodeAt(src, q) == 32) q++
          if (charCodeAt(src, q) == 44) emit(C4Tokens.ATTRIBUTE_EMPTY, p, q + 1) else p++
          state = S_ATTRIBUTE
        } else if (c == 41) {
          p++
          state = S_INITIAL
        } else {
          emit(C4Tokens.ERROR, p, p)
          break
        }
        continue
      }
      if (state == S_ATTRIBUTE) {
        if (p >= n) continue
        if (c == 41) {
          p++
          state = S_INITIAL
        } else if (c == 44) {
          if (charCodeAt(src, p + 1) == 44) emit(C4Tokens.ATTRIBUTE_EMPTY, p, p + 2) else p++
        } else {
          var q = p
          while (charCodeAt(src, q) == 32) q++
          val d = charCodeAt(src, q)
          if (d == 34) {
            if (charCodeAt(src, q + 1) == 34) {
              emit(C4Tokens.ATTRIBUTE_EMPTY, p, q + 2)
            } else {
              p = q + 1
              state = S_STRING
            }
          } else if (d == 36) {
            p = q + 1
            state = S_STRING_KV
          } else {
            emit(C4Tokens.STR, p, upTo(',', p))
          }
        }
        continue
      }
      if (state == S_STRING) {
        if (c == 34) {
          p++
          state = S_ATTRIBUTE
        } else {
          emit(C4Tokens.STR, p, upTo('"', p))
        }
        continue
      }
      if (state == S_STRING_KV) {
        emit(C4Tokens.STR_KEY, p, upTo('=', p))
        state = S_STRING_KV_KEY
        continue
      }
      if (state == S_STRING_KV_KEY) {
        if (p >= n) continue
        var q = p + 1
        if (c == 61) while (charCodeAt(src, q) == 32) q++
        if (c != 61 || charCodeAt(src, q) != 34) {
          emit(C4Tokens.ERROR, p, p)
          break
        }
        p = q + 1
        state = S_STRING_KV_VALUE
        continue
      }
      if (state == S_STRING_KV_VALUE) {
        if (p >= n) continue
        if (c == 34) {
          p++
          state = S_ATTRIBUTE
        } else {
          emit(C4Tokens.STR_VALUE, p, upTo('"', p))
        }
        continue
      }
      if (state == S_ACC) {
        emit(accValue, p, upTo('\n', p))
        state = S_INITIAL
        continue
      }
      if (c == 125) {
        p++
        state = S_INITIAL
      } else {
        emit(C4Tokens.ACC_DESCR_MULTILINE_VALUE, p, upTo('}', p))
      }
    }
    return TokenStream(types.toIntArray(), starts.toIntArray(), ends.toIntArray())
  }
}

private object C4Parser {
  private val KINDS = arrayOf(
    "person",
    "external_person",
    "system",
    "system_db",
    "system_queue",
    "external_system",
    "external_system_db",
    "external_system_queue",
    "container",
    "container_db",
    "container_queue",
    "external_container",
    "external_container_db",
    "external_container_queue",
    "component",
    "component_db",
    "component_queue",
    "external_component",
    "external_component_db",
    "external_component_queue",
  )
  private val REL_TYPES = arrayOf("rel", "birel", "rel_u", "rel_d", "rel_l", "rel_r", "rel_b", "rel")
  private val NODE_TYPES = arrayOf("node", "nodeL", "nodeR")
  private const val HEADERS =
    "'direction_tb', 'direction_bt', 'direction_rl', 'direction_lr', 'C4_CONTEXT', 'C4_CONTAINER', 'C4_COMPONENT', 'C4_DYNAMIC', 'C4_DEPLOYMENT'"
  private const val ATTRIBUTES = "'STR', 'STR_KEY', 'ATTRIBUTE', 'ATTRIBUTE_EMPTY'"

  private const val P_ITEM = 0
  private const val P_DIAGRAM = 1
  private const val P_ITEM_OR_END = 2
  private const val P_AFTER_OTHER = 3
  private const val P_AFTER_DIAGRAM = 4

  private fun isOther(t: Int): Boolean =
    t == C4Tokens.TITLE || t == C4Tokens.ACC_DESCRIPTION || t == C4Tokens.ACC_TITLE ||
      t == C4Tokens.ACC_DESCR || t == C4Tokens.ACC_DESCR_MULTILINE_VALUE

  private fun isDiagram(t: Int): Boolean =
    t >= C4Tokens.PERSON && t <= C4Tokens.UPDATE_LAYOUT_CONFIG

  fun parse(src: String, db: C4Db) {
    val tokens = C4Lexer.tokenize(src)
    val types = tokens.types
    val starts = tokens.starts
    val ends = tokens.ends
    var i = 0

    fun text(at: Int): String = src.substring(starts[at], ends[at])

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == C4Tokens.ERROR) throw syntaxError("c4", src, starts[i], "", true)
      throw syntaxError("c4", src, starts[i], "Expecting $expected, got '${C4Tokens.NAMES[t]}'")
    }

    fun expect(type: Int) {
      if (types[i] != type) fail("'${C4Tokens.NAMES[type]}'")
      i++
    }

    fun attributes(): MutableList<C4Attr> {
      val attrs = ArrayList<C4Attr>()
      while (true) {
        val t = types[i]
        if (t == C4Tokens.STR) {
          attrs.add(C4Attr.Str(text(i++).trim()))
        } else if (t == C4Tokens.ATTRIBUTE_EMPTY) {
          attrs.add(C4Attr.Str(""))
          i++
        } else if (t == C4Tokens.STR_KEY) {
          i++
          if (types[i] != C4Tokens.STR_VALUE) fail("'STR_VALUE'")
          attrs.add(C4Attr.Named(C4Named(text(i - 1).trim(), text(i).trim())))
          i++
        } else {
          break
        }
      }
      if (attrs.isEmpty()) fail(ATTRIBUTES)
      return attrs
    }

    fun other(t: Int) {
      when (t) {
        C4Tokens.TITLE -> db.title = text(i++).substring(6)
        C4Tokens.ACC_DESCRIPTION -> db.setAccDescription(text(i++).substring(15))
        C4Tokens.ACC_DESCR_MULTILINE_VALUE -> db.setAccDescription(text(i++).trim())
        else -> {
          i++
          if (t == C4Tokens.ACC_TITLE) {
            if (types[i] != C4Tokens.ACC_TITLE_VALUE) fail("'acc_title_value'")
            db.title = text(i++).trim()
          } else {
            if (types[i] != C4Tokens.ACC_DESCR_VALUE) fail("'acc_descr_value'")
            db.setAccDescription(text(i++).trim())
          }
        }
      }
    }

    fun diagram(t: Int): Boolean {
      i++
      val attrs = attributes()
      if (t <= C4Tokens.SYSTEM_EXT_QUEUE) {
        db.addPersonOrSystem(KINDS[t - C4Tokens.PERSON], attrs)
      } else if (t <= C4Tokens.CONTAINER_EXT_QUEUE) {
        db.addContainer(KINDS[t - C4Tokens.PERSON], attrs)
      } else if (t <= C4Tokens.COMPONENT_EXT_QUEUE) {
        db.addComponent(KINDS[t - C4Tokens.PERSON], attrs)
      } else if (t <= C4Tokens.NODE_R) {
        val insertIndex = min(2, attrs.size)
        when (t) {
          C4Tokens.ENTERPRISE_BOUNDARY -> attrs.add(insertIndex, C4Attr.Str("ENTERPRISE"))
          C4Tokens.SYSTEM_BOUNDARY -> attrs.add(insertIndex, C4Attr.Str("SYSTEM"))
          C4Tokens.CONTAINER_BOUNDARY -> attrs.add(insertIndex, C4Attr.Str("CONTAINER"))
        }
        if (t >= C4Tokens.NODE) db.addDeploymentNode(NODE_TYPES[t - C4Tokens.NODE], attrs)
        else if (t == C4Tokens.CONTAINER_BOUNDARY) db.addContainerBoundary(attrs)
        else db.addPersonOrSystemBoundary(attrs)
        if (types[i] == C4Tokens.LBRACE) {
          i++
          expect(C4Tokens.NEWLINE)
        } else if (types[i] == C4Tokens.NEWLINE) {
          i++
          expect(C4Tokens.LBRACE)
          if (types[i] == C4Tokens.NEWLINE) i++
        } else {
          fail("'NEWLINE', 'LBRACE'")
        }
        return true
      } else if (t <= C4Tokens.REL_INDEX) {
        if (t == C4Tokens.REL_INDEX && attrs.isNotEmpty()) attrs.removeAt(0)
        db.addRel(REL_TYPES[t - C4Tokens.REL], attrs)
      } else if (t == C4Tokens.UPDATE_EL_STYLE) {
        db.updateElStyle(attrs)
      } else if (t == C4Tokens.UPDATE_REL_STYLE) {
        db.updateRelStyle(attrs)
      } else {
        db.updateLayoutConfig(attrs)
      }
      return false
    }

    val header = types[i]
    if (header < C4Tokens.C4_CONTEXT || header > C4Tokens.C4_DEPLOYMENT) fail(HEADERS)
    i++
    expect(C4Tokens.NEWLINE)
    var depth = 0
    var state = P_ITEM
    while (true) {
      val t = types[i]
      if (state == P_AFTER_OTHER || state == P_AFTER_DIAGRAM) {
        if (t == C4Tokens.NEWLINE) {
          i++
          state = P_ITEM_OR_END
          continue
        }
        if (state == P_AFTER_OTHER && isDiagram(t)) {
          state = P_DIAGRAM
          continue
        }
      } else if (isDiagram(t)) {
        if (diagram(t)) {
          depth++
          state = P_DIAGRAM
        } else {
          state = P_AFTER_DIAGRAM
        }
        continue
      } else if (isOther(t) && state != P_DIAGRAM) {
        other(t)
        state = P_AFTER_OTHER
        continue
      } else if (state != P_ITEM_OR_END) {
        fail("'title', 'accDescription', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'PERSON', 'REL'")
      }
      if (depth > 0) {
        if (t != C4Tokens.RBRACE) fail("'NEWLINE', 'RBRACE'")
        i++
        db.popBoundaryParseStack()
        depth--
        state = P_AFTER_DIAGRAM
      } else {
        if (t != C4Tokens.EOF) fail("'NEWLINE', 'EOF'")
        i++
        expect(C4Tokens.END)
        db.c4Type = text(0)
        return
      }
    }
  }
}

private object C4LayoutEngine {
  private const val SHAPE_W = 216.0
  private const val SHAPE_MIN_H = 64.0
  private const val PAD_X = 14.0
  private const val PAD_Y = 12.0
  private const val GAP_X = C4Router.NARROW + C4Router.LABEL_PAD + 3.0 * ARROW
  private const val GAP_Y = 88.0
  const val GROUP_PAD = C4Router.LANE + 8.0
  private const val GROUP_GAP = 48.0
  const val HEAD_LEFT = 16.0
  const val HEAD_TOP = 10.0

  private val FORMS = mapOf(
    "person" to "person",
    "box" to "rect",
    "rounded" to "rect",
    "component" to "rect",
    "cylinder" to "cyl",
    "database" to "cyl",
    "db" to "cyl",
    "queue" to "h-cyl",
    "pipe" to "h-cyl",
  )

  class Node(
    val shape: C4Shape,
    val labels: List<Label>,
    val textH: Double,
  ) : C4Box()

  class Group(
    val boundary: C4Boundary,
    val kids: MutableList<Group> = ArrayList(),
    val nodes: MutableList<Node> = ArrayList(),
    val labels: List<Label>,
    val head: Double,
    val headW: Double,
    var headX: Double,
  ) : C4Box()

  class LayoutResult(
    val order: List<Group>,
    val boxes: IdentityHashMap<C4Element, C4Box>,
  )

  private fun formOf(shape: C4Shape): String {
    val explicit = FORMS[(shape.shape ?: "").lowercase()] ?: FORMS[(shape.sprite ?: "").lowercase()]
    if (explicit != null) return explicit
    val tags = shape.tags
    if (tags != null) {
      for (tag in tags.split(',')) {
        val form = FORMS[tag.trim().lowercase()]
        if (form != null) return form
      }
    }
    val kind = shape.kind
    return when {
      kind.endsWith("person") -> "person"
      kind.endsWith("_db") -> "cyl"
      kind.endsWith("_queue") -> "h-cyl"
      else -> "rect"
    }
  }

  private fun measure(shape: C4Shape, measurer: TextMeasurer, size: Double, small: Double, width: Double): Node {
    val form = formOf(shape)
    val capW = if (form == "h-cyl") 36.0 else 0.0
    val capH = if (form == "person") C4Router.HEAD else if (form == "cyl") 24.0 else 0.0
    val inner = width - 2.0 * PAD_X - capW
    val labels = listOf(
      layoutLabel("«${shape.kind.replace('_', ' ')}»", false, measurer, small - 1.0, inner),
      layoutLabel(shape.label, false, measurer, size, inner, TextStyle.BOLD),
      layoutLabel(if (!shape.techn.isNullOrEmpty()) "[${shape.techn}]" else null, false, measurer, small, inner),
      layoutLabel(shape.descr, false, measurer, small, inner),
    )
    var tw = 0.0
    var textH = if (labels[3].height > 0.0) 4.0 else 0.0
    for (label in labels) {
      tw = max(tw, label.width)
      textH += label.height
    }
    return Node(shape, labels, textH).apply {
      this.form = form
      this.w = max(width, tw + 2.0 * PAD_X + capW)
      this.h = max(SHAPE_MIN_H, textH + 2.0 * PAD_Y + capH)
    }
  }

  private fun rows(boxes: List<C4Box>, perRow: Int, gapX: Double, gapY: Double, stretch: Boolean): Pair<Double, Double> {
    var width = 0.0
    var y = 0.0
    var from = 0
    while (from < boxes.size) {
      val to = min(boxes.size, from + perRow)
      var x = 0.0
      var rowH = 0.0
      for (i in from until to) rowH = max(rowH, boxes[i].h)
      for (i in from until to) {
        val box = boxes[i]
        box.x = x
        box.y = y
        if (stretch) box.h = rowH
        x += box.w + gapX
      }
      width = max(width, x - gapX)
      y += rowH + gapY
      from += perRow
    }
    return Pair(width, if (boxes.isNotEmpty()) y - gapY else 0.0)
  }

  fun layoutC4(
    db: C4Db,
    measurer: TextMeasurer,
    size: Double,
    small: Double,
    room: Double?,
    gap: Double,
  ): LayoutResult {
    val groupPad = if (room == null) GROUP_PAD else 12.0
    val groups = IdentityHashMap<C4Boundary, Group>()
    for (boundary in db.boundaries) {
      val labelRoom = if (room == null) 4000.0 else max(80.0, room - 2.0 * HEAD_LEFT - 2.0 * GROUP_PAD * 2.0)
      val labels = if (boundary.parent != null) {
        listOf(
          layoutLabel(boundary.label, false, measurer, size, labelRoom, TextStyle.BOLD),
          layoutLabel(if (!boundary.typeName.isNullOrEmpty()) "[${boundary.typeName}]" else null, false, measurer, small, labelRoom),
          layoutLabel(boundary.descr, false, measurer, small, labelRoom),
        )
      } else {
        emptyList()
      }
      var head = 0.0
      var headW = 0.0
      for (label in labels) {
        head += label.height
        headW = max(headW, label.width)
      }
      groups[boundary] = Group(
        boundary = boundary,
        labels = labels,
        head = if (head > 0.0) head + HEAD_TOP + 6.0 + C4Router.LANE else groupPad,
        headW = headW,
        headX = HEAD_LEFT,
      )
    }

    val root = groups.getValue(db.boundaries[0])
    for (boundary in db.boundaries) {
      val group = groups.getValue(boundary)
      val parent = group.boundary.parent
      if (parent != null) groups[parent]?.kids?.add(group)
    }

    val order = ArrayList<Group>()
    order.add(root)
    val depths = IdentityHashMap<C4Boundary, Int>()
    depths[root.boundary] = 0
    var idx = 0
    while (idx < order.size) {
      val cur = order[idx++]
      val curDepth = depths.getValue(cur.boundary)
      for (kid in cur.kids) {
        depths[kid.boundary] = curDepth + 1
        order.add(kid)
      }
    }

    for (shape in db.shapes) {
      val parent = shape.parent ?: continue
      val depth = depths[parent] ?: 0
      val nodeWidth = if (room == null) SHAPE_W else max(100.0, min(SHAPE_W, room - 2.0 * depth * groupPad - 32.0))
      groups[parent]?.nodes?.add(measure(shape, measurer, size, small, nodeWidth))
    }

    val perRow = max(1, db.shapeInRow)
    val groupsPerRow = max(1, db.boundaryInRow)
    val kidsTop = IdentityHashMap<Group, Double>()
    for (i in order.size - 1 downTo 0) {
      val group = order[i]
      val gapX = if (room == null) GAP_X else gap
      fun count(boxes: List<C4Box>, limit: Int, g: Double): Int {
        if (room == null) return limit
        var widest = 1.0
        for (box in boxes) widest = max(widest, box.w)
        return max(1, min(limit, floor((room + g - 2.0 * groupPad) / (widest + g)).toInt()))
      }
      val (gridW, gridH) = rows(group.nodes, count(group.nodes, perRow, gapX), gapX, GAP_Y, true)
      val (kidsW, kidsH) = rows(group.kids, count(group.kids, groupsPerRow, GROUP_GAP), GROUP_GAP, GROUP_GAP, false)
      val between = if (gridH > 0.0 && kidsH > 0.0) GROUP_GAP else 0.0
      val frame = if (group === root) 0.0 else groupPad
      kidsTop[group] = gridH + between
      group.w = max(max(gridW, kidsW), group.headW + 2.0 * HEAD_LEFT - 2.0 * frame) + 2.0 * frame
      group.h = (if (frame != 0.0) group.head else 0.0) + gridH + between + kidsH + frame
    }

    val boxes = IdentityHashMap<C4Element, C4Box>()
    for (group in order) {
      val left = group.x + (if (group === root) 0.0 else groupPad)
      val top = group.y + (if (group === root) 0.0 else group.head)
      for (node in group.nodes) {
        node.x += left
        node.y += top
        boxes[node.shape] = node
      }
      val kTop = kidsTop.getValue(group)
      for (kid in group.kids) {
        kid.x += left
        kid.y += top + kTop
      }
      if (group !== root) boxes[group.boundary] = group
    }
    return LayoutResult(order, boxes)
  }
}

internal object C4Diagram : Diagram<C4Db> {
  override val type = DiagramType.C4

  private const val PAIR_SHIFT = 7.0
  private const val NARROW_GAP = 36.0
  private const val WIDEN = 24.0
  private const val MAX_OFFSET = 2000.0
  private const val EDGE = 8.0
  private val SLIDE = doubleArrayOf(0.5, 0.4, 0.6, 0.3, 0.7, 0.2, 0.8)
  private const val CARE_BUDGET = 2_000_000
  private val RE_ENTITY_HASH = Regex("\ufb02\u00b0\u00b0?")

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): C4Db {
    val db = C4Db()
    if (title != null) db.title = title
    C4Parser.parse(source, db)
    return db
  }

  override fun render(model: C4Db, config: Config, options: RenderOptions): Rendered {
    return tighten(options) { tight ->
      if (!tight) {
        draw(model, options, false).first
      } else {
        var best = draw(model, options, true, NARROW_GAP)
        var gap = NARROW_GAP + WIDEN
        while (best.second > 0 && gap <= NARROW_GAP + 3.0 * WIDEN) {
          val wider = draw(model, options, true, gap)
          if (wider.second < best.second) best = wider
          gap += WIDEN
        }
        best.first
      }
    }
  }

  private fun userStyle(fill: String?, stroke: String?, color: String?): ResolvedStyle {
    val decls = ArrayList<String>(3)
    if (!fill.isNullOrEmpty()) decls.add("fill:$fill")
    if (!stroke.isNullOrEmpty()) decls.add("stroke:$stroke")
    if (!color.isNullOrEmpty()) decls.add("color:$color")
    return resolveStyle(decls)
  }

  private fun link(
    body: String,
    url: String?,
    id: String,
    links: MutableList<LinkInfo>,
    options: RenderOptions,
  ): String {
    if (url.isNullOrEmpty()) return body
    val restored = if (url.contains("\u00b6\u00df")) {
      url.replace(RE_ENTITY_HASH, "#").replace("\u00b6\u00df", ";")
    } else {
      url
    }
    return linked(body, sanitizeUrl(restored), id, links, options)
  }

  private fun draw(
    db: C4Db,
    options: RenderOptions,
    tight: Boolean,
    gap: Double = NARROW_GAP,
  ): Pair<Rendered, Int> {
    val size = options.fontSize ?: 16.0
    val small = jsRoundLong(size * 0.8125).toInt()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val links = ArrayList<LinkInfo>()
    val layout = C4LayoutEngine.layoutC4(
      db = db,
      measurer = measurer,
      size = size,
      small = small.toDouble(),
      room = if (tight) max(80.0, (options.maxWidth ?: 320.0) - 2.0 * pad) else null,
      gap = gap,
    )
    val order = layout.order
    val boxes = layout.boxes
    val root = order[0]

    var minX = 0.0
    var minY = 0.0
    var maxX = root.w
    var maxY = root.h
    fun grow(x0: Double, y0: Double, x1: Double, y1: Double) {
      minX = min(minX, x0)
      minY = min(minY, y0)
      maxX = max(maxX, x1)
      maxY = max(maxY, y1)
    }

    val ends = ArrayList<C4Box>(db.rels.size * 2)
    val pairs = IdentityHashMap<C4Box, MutableSet<C4Box>>()
    for (rel in db.rels) {
      val from = if (rel.fromAttr != null) null else db.getC4Shape(rel.from)
      val to = if (rel.toAttr != null) null else db.getC4Shape(rel.to)
      val a = if (from != null) boxes[from] else null
      val b = if (to != null) boxes[to] else null
      if (a == null || b == null) {
        throw PeleError(
          "C4 rel \"${rel.from}\" -> \"${rel.to}\" references an unknown shape or boundary",
          PeleErrorCode.SEMANTIC,
          PeleErrorInfo(type = "c4"),
        )
      }
      ends.add(a)
      ends.add(b)
      val set = pairs[a] ?: HashSet<C4Box>().also { pairs[a] = it }
      set.add(b)
    }

    val nodes = ArrayList<C4Box>()
    val taken = ArrayList<Double>()
    for (group in order) {
      for (node in group.nodes) {
        nodes.add(node)
        taken.add(node.x + EDGE)
        taken.add(node.y + EDGE)
        taken.add(node.x + node.w - EDGE)
        taken.add(node.y + node.h - EDGE)
      }
    }
    val careful = db.rels.size * (nodes.size + order.size + 3 * db.rels.size) <= CARE_BUDGET

    fun covered(x0: Double, y0: Double, x1: Double, y1: Double): Double {
      var area = 0.0
      var i = 0
      while (i < taken.size) {
        val w = min(x1, taken[i + 2]) - max(x0, taken[i])
        if (w <= 0.0) {
          i += 4
          continue
        }
        val h = min(y1, taken[i + 3]) - max(y0, taken[i + 1])
        if (h > 0.0) area += w * h
        i += 4
      }
      return area
    }

    fun offset(value: Double?): Double {
      if (value == null || value.isNaN() || value == 0.0) return 0.0
      return max(-MAX_OFFSET, min(MAX_OFFSET, value))
    }

    val casings = StringBuilder()
    val edgesOut = StringBuilder()
    val trim = markerTrim("arrow_point")
    val fills = ArrayList<FillRegion>()
    for (group in order) {
      if (group === root) continue
      val shapeStyle = userStyle(group.boundary.bgColor, null, null).shape
      if (paints(shapeStyle)) {
        fills.add(FillRegion(doubleArrayOf(group.x, group.y, group.x + group.w, group.y + group.h), shapeStyle))
      }
    }
    val lanes = C4Router.Lanes()
    for (group in order) {
      if (group !== root) lanes.frame(group)
    }

    val routes = db.rels.mapIndexed { index, rel ->
      val a = ends[index * 2]
      val b = ends[index * 2 + 1]
      val style = userStyle(null, rel.lineColor, null)
      val startArrow = rel.type == "birel" || rel.type == "rel_b"
      val endArrow = rel.type != "rel_b"
      val reverse = a !== b && pairs[b]?.contains(a) == true
      val r = C4Router.route(
        a = a,
        b = b,
        shift = if (reverse) PAIR_SHIFT else 0.0,
        others = if (careful) nodes else null,
        lanes = lanes,
        startTrim = if (startArrow) trim else 0.0,
        endTrim = if (endArrow) trim else 0.0,
      )
      grow(min(r.x0, r.x1), min(r.y0, r.y1), max(r.x0, r.x1), max(r.y0, r.y1))
      if (startArrow && careful) {
        taken.add(r.sx - ARROW); taken.add(r.sy - ARROW); taken.add(r.sx + ARROW); taken.add(r.sy + ARROW)
      }
      if (endArrow && careful) {
        taken.add(r.ex - ARROW); taken.add(r.ey - ARROW); taken.add(r.ex + ARROW); taken.add(r.ey + ARROW)
      }
      val tips = doubleArrayOf(r.sx, r.sy, r.ex, r.ey)
      val crossed = booleanArrayOf(false)
      val fill = fillUnder(r.d, tips, fills, crossedOut = crossed)
      val over = if (crossed[0]) "" else if (fill != null) edgeInk(fill, style.line) else null
      val color = if (!over.isNullOrEmpty()) over else if (style.stroke != null) esc(style.stroke) else "var(--_l)"
      if (over == "") {
        val startMk = if (startArrow) marker("arrow_point", r.sx, r.sy, r.sdx, r.sdy, "var(--_bg)", "var(--_bg)") else ""
        val endMk = if (endArrow) marker("arrow_point", r.ex, r.ey, r.edx, r.edy, "var(--_bg)", "var(--_bg)") else ""
        casings.append(casing(r.d, startMk + endMk, style.line))
      }
      edgesOut.append(
        "<g class=\"pele-edge\" data-id=\"${escText("${rel.from}-${rel.to}")}\"${if (!over.isNullOrEmpty()) " stroke=\"$over\"" else ""}${style.line}><path d=\"${r.d}\"/>" +
          (if (startArrow) marker("arrow_point", r.sx, r.sy, r.sdx, r.sdy, color) else "") +
          (if (endArrow) marker("arrow_point", r.ex, r.ey, r.edx, r.edy, color) else "") +
          "</g>",
      )
      r
    }

    for (group in order) {
      if (!careful || group.headW == 0.0) continue
      val top = group.y + C4LayoutEngine.HEAD_TOP
      val bottom = group.y + group.head - C4Router.LANE
      var fewest = Int.MAX_VALUE
      val candidates = doubleArrayOf(
        C4LayoutEngine.HEAD_LEFT,
        (group.w - group.headW) / 2.0,
        group.w - C4LayoutEngine.HEAD_LEFT - group.headW,
      )
      for (x in candidates) {
        var count = 0
        for (r in routes) {
          if (C4Router.crosses(r.points, group.x + x - 4.0, top, group.x + x + group.headW + 4.0, bottom)) count++
        }
        if (count < fewest) {
          fewest = count
          group.headX = x
        }
        if (count == 0) break
      }
      taken.add(group.x + group.headX - 4.0)
      taken.add(top)
      taken.add(group.x + group.headX + group.headW + 4.0)
      taken.add(bottom)
    }

    val labelsOut = StringBuilder()
    db.rels.forEachIndexed { index, rel ->
      val r = routes[index]
      val id = "${rel.from}-${rel.to}"
      val style = userStyle(null, null, rel.textColor)
      val text = (if (db.c4Type == "C4Dynamic") "${index + 1}: " else "") + rel.label
      val label = layoutLabel(text, false, measurer, small.toDouble(), r.room)
      val techn = layoutLabel(if (!rel.techn.isNullOrEmpty()) "[${rel.techn}]" else null, false, measurer, small.toDouble(), r.room, TextStyle.ITALIC)
      val lw = max(label.width, techn.width) + C4Router.LABEL_PAD
      val lh = label.height + techn.height
      if (lh == 0.0) return@forEachIndexed

      val beside = abs(r.nx) * (lw / 2.0) + abs(r.ny) * (lh / 2.0) + 2.0
      val aside = if (r.lean != 0.0) max(0.0, min(r.lean, beside - 14.0)) else beside
      var dx = r.nx * aside + (if (tight) 0.0 else offset(rel.offsetX))
      var dy = r.ny * aside + (if (tight) 0.0 else offset(rel.offsetY))
      var at = 0.5
      if (careful) {
        var least = Double.POSITIVE_INFINITY
        val moved = dx != r.nx * aside || dy != r.ny * aside
        val passes = if (moved) 2 else 1
        var pass = 0
        while (pass < passes && least > 0.0) {
          val px = if (pass != 0) r.nx * aside else dx
          val py = if (pass != 0) r.ny * aside else dy
          for (t in SLIDE) {
            val cx = r.x0 + (r.x1 - r.x0) * t + px
            val cy = r.y0 + (r.y1 - r.y0) * t + py
            val area = covered(cx - lw / 2.0, cy - lh / 2.0, cx + lw / 2.0, cy + lh / 2.0)
            if (area < least) {
              least = area
              at = t
              dx = px
              dy = py
            }
            if (area == 0.0) break
          }
          pass++
        }
      }
      val cx = r.x0 + (r.x1 - r.x0) * at + dx
      val top = r.y0 + (r.y1 - r.y0) * at + dy - lh / 2.0
      if (careful) {
        taken.add(cx - lw / 2.0); taken.add(top); taken.add(cx + lw / 2.0); taken.add(top + lh)
      }
      grow(cx - lw / 2.0, top, cx + lw / 2.0, top + lh)
      labelsOut.append(
        "<g class=\"pele-edge-label\" data-id=\"${escText(id)}\">" +
          (if (!rel.descr.isNullOrEmpty()) "<title>${escText(rel.descr!!)}</title>" else "") +
          "<rect x=\"${num(cx - lw / 2.0)}\" y=\"${num(top)}\" width=\"${num(lw)}\" height=\"${num(lh)}\" rx=\"3\" fill=\"var(--_bg)\"/>" +
          link(
            labelSvg(label, cx, top + label.height / 2.0, style.text) +
              labelSvg(techn, cx, top + label.height + techn.height / 2.0, " class=\"pele-c4-techn\" fill=\"var(--_m)\"${style.text}"),
            rel.link,
            id,
            links,
            options,
          ) +
          "</g>",
      )
    }

    val clusters = StringBuilder()
    val nodesOut = StringBuilder()
    for (group in order) {
      if (group !== root) {
        val boundary = group.boundary
        val style = userStyle(boundary.bgColor, boundary.borderColor, boundary.fontColor)
        val x = group.x + group.headX
        var y = group.y + C4LayoutEngine.HEAD_TOP
        val color = inkFill(style) + style.text
        val muted = inkFill(style, "var(--_m)") + style.text
        var text = leftLabelSvg(group.labels[0], x, y, " class=\"pele-cluster-label\" font-weight=\"var(--_hw)\"$color")
        y += group.labels[0].height
        text += leftLabelSvg(group.labels[1], x, y, " class=\"pele-c4-type\" font-size=\"$small\"$muted")
        y += group.labels[1].height
        text += leftLabelSvg(group.labels[2], x, y, " class=\"pele-c4-descr\" font-size=\"$small\"$muted")
        clusters.append(
          "<g class=\"pele-cluster pele-c4-${if (boundary.nodeType != null) "node" else "boundary"}\" data-id=\"${escText(boundary.alias)}\">" +
            "<rect x=\"${num(group.x)}\" y=\"${num(group.y)}\" width=\"${num(group.w)}\" height=\"${num(group.h)}\" fill=\"none\" stroke=\"var(--_b)\"" +
            (if (boundary.nodeType != null) "" else " stroke-dasharray=\"6 4\"") +
            "${rounded(style.shape)}/>" +
            link(text, boundary.link, boundary.alias, links, options) +
            "</g>",
        )
      }
      for (node in group.nodes) {
        val shape = node.shape
        val external = shape.kind.startsWith("external")
        val style = userStyle(shape.bgColor, shape.borderColor, shape.fontColor)
        val stroke = " stroke=\"var(--_b)\"" + (if (external) " stroke-dasharray=\"4 3\"" else "")
        val w = node.w
        val h = node.h
        val form = node.form
        val labels = node.labels
        val dx = if (form == "h-cyl") -C4Router.queueRx(h) / 2.0 else 0.0
        val dy = if (form == "person") C4Router.HEAD / 2.0 else if (form == "cyl") C4Router.cylRy(w) / 2.0 else 0.0
        val color = inkFill(style) + style.text
        val muted = inkFill(style, "var(--_m)") + style.text
        var y = dy - node.textH / 2.0
        var text = labelSvg(labels[0], dx, y + labels[0].height / 2.0, " class=\"pele-c4-type\" font-size=\"${small - 1}\"$muted")
        y += labels[0].height
        text += labelSvg(labels[1], dx, y + labels[1].height / 2.0, " class=\"pele-label\" font-weight=\"var(--_hw)\"$color")
        y += labels[1].height
        text += labelSvg(labels[2], dx, y + labels[2].height / 2.0, " class=\"pele-c4-techn\" font-size=\"$small\"$muted")
        y += labels[2].height + 4.0
        text += labelSvg(labels[3], dx, y + labels[3].height / 2.0, " class=\"pele-c4-descr\" font-size=\"$small\"$color")
        nodesOut.append(
          "<g class=\"pele-node pele-shape-$form pele-c4-${shape.kind}${if (external) " pele-c4-external" else ""}\" data-id=\"${escText(shape.alias)}\" transform=\"translate(${num(node.x + w / 2.0)},${num(node.y + h / 2.0)})\">" +
            link(
              drawShape(form, w, h, " fill=\"var(${if (external) "--_bg" else "--_s"})\"$stroke${style.shape}", stroke + style.line) + text,
              shape.link,
              shape.alias,
              links,
              options,
            ) +
            "</g>",
        )
      }
    }

    val title = layoutLabel(db.title, false, measurer, size, if (tight) titleRoom(options) else 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(maxX - minX, title.width)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()
    val ox = pad - minX + (inner - (maxX - minX)) / 2.0
    val oy = pad + titleHeight - minY

    val svg = svgDocument(
      "c4",
      width,
      height,
      size,
      options,
      Accessible(db.accTitle, db.accDescr),
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        "<g transform=\"translate(${num(ox)},${num(oy)})\">" +
        (if (clusters.isNotEmpty()) "<g class=\"pele-clusters\">$clusters</g>" else "") +
        casingsSvg(casings.toString()) +
        (if (edgesOut.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edgesOut</g>" else "") +
        (if (nodesOut.isNotEmpty()) "<g class=\"pele-nodes\">$nodesOut</g>" else "") +
        (if (labelsOut.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$small\">$labelsOut</g>" else "") +
        "</g>",
    )
    return Pair(Rendered(svg, width, height, links), lanes.squeezed)
  }
}
