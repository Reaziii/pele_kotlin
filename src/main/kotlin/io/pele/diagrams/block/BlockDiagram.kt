package io.pele.diagrams.block

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth.tighten
import io.pele.diagrams.common.FitWidth.titleRoom
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.EdgePath
import io.pele.svg.Edges
import io.pele.svg.Edges.ARROW
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeCasing
import io.pele.svg.Edges.edgeLabelSvg
import io.pele.svg.Edges.marker
import io.pele.svg.Edges.markerTrim
import io.pele.svg.Edges.overFills
import io.pele.svg.FillRegion
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root.svgDocument
import io.pele.svg.Shapes.drawShape
import io.pele.svg.Shapes.shapeFilled
import io.pele.svg.Shapes.shapeInset
import io.pele.svg.Shapes.shapeSize
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.Theme.setsFill
import io.pele.svg.TitleSvg.titleLabel
import io.pele.text.Label
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.jsParseInt
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

internal class BlockNode(
  var id: String = "",
  var type: String? = null,
  var label: String? = null,
  var children: MutableList<BlockNode>? = null,
  var columns: Int? = null,
  var widthInColumns: Int? = null,
  var width: Int? = null,
  var directions: MutableList<String>? = null,
  var classes: MutableList<String>? = null,
  var styles: MutableList<String>? = null,
  var colorIndex: Int? = null,
  var start: String? = null,
  var end: String? = null,
  var arrowTypeStart: String? = null,
  var arrowTypeEnd: String? = null,
  var thickness: String? = null,
  var pattern: String? = null,
  var css: String? = null,
  var styleClass: String? = null,
  var stylesStr: String? = null,
)

internal sealed interface BlockStmt {
  class Single(val block: BlockNode) : BlockStmt
  class Chain(val list: MutableList<BlockNode>) : BlockStmt
}

internal class BlockClassDef(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)

internal object BlockTokens {
  const val END = 0
  const val ERROR = 1
  const val KEY = 2
  const val ID_BLOCK = 3
  const val COLUMNS = 4
  const val MD_STR = 5
  const val STR = 6
  const val SPACE_BLOCK = 7
  const val DEFAULT = 8
  const val LINKSTYLE = 9
  const val INTERPOLATE = 10
  const val CLASSDEF = 11
  const val DEFAULT_CLASSDEF_ID = 12
  const val CLASSDEF_ID = 13
  const val CLASSDEF_STYLEOPTS = 14
  const val CLASS = 15
  const val CLASSENTITY_IDS = 16
  const val STYLECLASS = 17
  const val STYLE = 18
  const val STYLE_ENTITY_IDS = 19
  const val STYLE_DEFINITION_DATA = 20
  const val acc_title = 21
  const val acc_title_value = 22
  const val acc_descr = 23
  const val acc_descr_value = 24
  const val acc_descr_multiline_value = 25
  const val end = 26
  const val NODE_DSTART = 27
  const val NODE_DEND = 28
  const val BLOCK_ARROW_START = 29
  const val BLOCK_ARROW_END = 30
  const val DIR = 31
  const val NODE_ID = 32
  const val LINK = 33
  const val START_LINK = 34
  const val LINK_LABEL = 35
  const val SIZE = 36
  const val EOF = 37

  val NAMES = arrayOf(
    "\$end", "INVALID", "BLOCK_DIAGRAM_KEY", "id-block", "COLUMNS", "MD_STR", "STR",
    "SPACE_BLOCK", "DEFAULT", "LINKSTYLE", "INTERPOLATE", "classDef",
    "DEFAULT_CLASSDEF_ID", "CLASSDEF_ID", "CLASSDEF_STYLEOPTS", "class",
    "CLASSENTITY_IDS", "STYLECLASS", "style", "STYLE_ENTITY_IDS", "STYLE_DEFINITION_DATA",
    "acc_title", "acc_title_value", "acc_descr", "acc_descr_value",
    "acc_descr_multiline_value", "end", "NODE_DSTART", "NODE_DEND",
    "BLOCK_ARROW_START", "BLOCK_ARROW_END", "DIR", "NODE_ID", "LINK", "START_LINK",
    "LINK_LABEL", "SIZE", "EOF",
  )
}

internal object BlockLexer {
  private const val S_INITIAL = 0
  private const val S_string = 1
  private const val S_md_string = 2
  private const val S_NODE = 3
  private const val S_BLOCK_ARROW = 4
  private const val S_ARROW_DIR = 5
  private const val S_LLABEL = 6
  private const val S_CLASSDEF = 7
  private const val S_CLASSDEFID = 8
  private const val S_CLASS = 9
  private const val S_CLASS_STYLE = 10
  private const val S_STYLE_STMNT = 11
  private const val S_STYLE_DEFINITION = 12
  private const val S_acc_title = 13
  private const val S_acc_descr = 14
  private const val S_acc_descr_multiline = 15

  private val DIRECTIONS = arrayOf("right", "left", "x", "y", "up", "down")
  private val ID_STOP = IntArray(128).apply {
    for (c in intArrayOf(9, 10, 11, 12, 13, 32, 40, 41, 45, 58, 60, 61, 62, 91, 123, 125)) {
      this[c] = 1
    }
  }

  class TokenStream(val types: IntArray, val texts: Array<String>, val starts: IntArray)

  fun tokenize(src: String): TokenStream {
    val n = src.length
    val types = ArrayList<Int>(64)
    val texts = ArrayList<String>(64)
    val starts = ArrayList<Int>(64)
    val stack = ArrayList<Int>(16)
    var state = S_INITIAL
    var p = 0

    fun put(type: Int, text: String, end: Int): Boolean {
      types.add(type)
      texts.add(text)
      starts.add(p)
      p = end
      return true
    }

    fun emit(type: Int, end: Int): Boolean = put(type, src.substring(p, end), end)

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun ws(start: Int): Int {
      var q = start
      while (q < n && isSpace(charCodeAt(src, q))) q++
      return q
    }

    fun digits(start: Int): Int {
      var q = start
      while (q < n) {
        val c = charCodeAt(src, q)
        if (c < 48 || c > 57) break
        q++
      }
      return q
    }

    fun word(start: Int): Int {
      var q = start
      while (q < n && isWord(charCodeAt(src, q))) q++
      return q
    }

    fun keyword(text: String): Boolean =
      src.startsWith(text, p) && !isWord(charCodeAt(src, p + text.length))

    fun quote(): Boolean {
      if (charCodeAt(src, p + 1) == 96) {
        push(S_md_string)
        p += 2
      } else {
        push(S_string)
        p++
      }
      return true
    }

    fun dotted(start: Int): Int {
      var q = start
      if (charCodeAt(src, q) != 46) return -1
      do q++ while (charCodeAt(src, q) == 46)
      if (charCodeAt(src, q) != 45) return -1
      val c = charCodeAt(src, q + 1)
      return if (c == 120 || c == 111 || c == 62) q + 2 else q + 1
    }

    fun linkEnd(start: Int): Int {
      var q = start
      val c = charCodeAt(src, q)
      if (c == 120 || c == 111 || c == 60) q++
      val line = charCodeAt(src, q)
      if (line == 46) return dotted(q)
      if (line != 45 && line != 61) return -1
      var k = q + 1
      while (charCodeAt(src, k) == line) k++
      if (k - q == 1) return if (line == 45) dotted(k) else -1
      val head = charCodeAt(src, k)
      if (head == 120 || head == 111 || head == 62) return k + 1
      return if (k - q >= 3) k else -1
    }

    fun link(): Boolean {
      val e = linkEnd(p)
      if (e >= 0) return emit(BlockTokens.LINK, ws(e))
      val q = if (charCodeAt(src, p) == 60) p + 1 else p
      val a = charCodeAt(src, q)
      val b = charCodeAt(src, q + 1)
      if ((a == 45 && (b == 45 || b == 46)) || (a == 61 && b == 61)) {
        push(S_LLABEL)
        return emit(BlockTokens.START_LINK, ws(q + 2))
      }
      return false
    }

    fun lineState(type: Int): Boolean {
      var e = src.indexOf('\n', p)
      if (e == -1) e = n
      pop()
      return emit(type, e)
    }

    fun idList(type: Int, next: Int): Boolean {
      var k = word(p)
      if (k == p) return false
      while (charCodeAt(src, k) == 44) {
        val from = ws(k + 1)
        val to = word(from)
        if (to == from) break
        k = to
      }
      state = next
      return emit(type, k)
    }

    fun initial(c: Int): Boolean {
      if (isSpace(c)) {
        p = ws(p + 1)
        return true
      }
      var q: Int
      when (c) {
        98 -> if (src.startsWith("block", p)) {
          if (keyword("block-beta")) return emit(BlockTokens.KEY, p + 10)
          if (charCodeAt(src, p + 5) == 58) return emit(BlockTokens.ID_BLOCK, p + 6)
          if (!isWord(charCodeAt(src, p + 5))) return emit(BlockTokens.KEY, p + 5)
        }
        99 -> if (src.startsWith("columns", p)) {
          q = ws(p + 7)
          if (q > p + 7) {
            if (src.startsWith("auto", q) && !isWord(charCodeAt(src, q + 4))) {
              return put(BlockTokens.COLUMNS, "-1", q + 4)
            }
            val e = digits(q)
            if (e > q) return put(BlockTokens.COLUMNS, src.substring(q, e), e)
          }
        } else if (src.startsWith("class", p)) {
          val def = src.startsWith("Def", p + 5)
          val from = if (def) p + 8 else p + 5
          q = ws(from)
          if (q > from) {
            push(if (def) S_CLASSDEF else S_CLASS)
            return emit(if (def) BlockTokens.CLASSDEF else BlockTokens.CLASS, q)
          }
        }
        34 -> return quote()
        115 -> if (src.startsWith("space", p)) {
          if (charCodeAt(src, p + 5) == 58) {
            val e = digits(p + 6)
            if (e > p + 6) return put(BlockTokens.SPACE_BLOCK, src.substring(p + 6, e), e)
          }
          if (!isWord(charCodeAt(src, p + 5))) return put(BlockTokens.SPACE_BLOCK, "1", p + 5)
        } else if (src.startsWith("style", p)) {
          q = ws(p + 5)
          if (q > p + 5) {
            push(S_STYLE_STMNT)
            return emit(BlockTokens.STYLE, q)
          }
        }
        100 -> if (keyword("default")) return emit(BlockTokens.DEFAULT, p + 7)
        108 -> if (keyword("linkStyle")) return emit(BlockTokens.LINKSTYLE, p + 9)
        105 -> if (keyword("interpolate")) return emit(BlockTokens.INTERPOLATE, p + 11)
        97 -> if (src.startsWith("accTitle", p)) {
          q = ws(p + 8)
          if (charCodeAt(src, q) == 58) {
            push(S_acc_title)
            return emit(BlockTokens.acc_title, ws(q + 1))
          }
        } else if (src.startsWith("accDescr", p)) {
          q = ws(p + 8)
          val d = charCodeAt(src, q)
          if (d == 58) {
            push(S_acc_descr)
            return emit(BlockTokens.acc_descr, ws(q + 1))
          }
          if (d == 123) {
            push(S_acc_descr_multiline)
            p = ws(q + 1)
            return true
          }
        }
        101 -> if (keyword("end")) return emit(BlockTokens.end, ws(p + 3))
        45 -> {
          if (charCodeAt(src, p + 1) == 41) {
            push(S_NODE)
            return emit(BlockTokens.NODE_DSTART, p + 2)
          }
          return link()
        }
        61 -> return link()
        60 -> {
          if (charCodeAt(src, p + 1) == 91) {
            push(S_BLOCK_ARROW)
            return emit(BlockTokens.BLOCK_ARROW_START, p + 2)
          }
          return link()
        }
        40 -> {
          val d = charCodeAt(src, p + 1)
          val len = if (d == 45 || d == 91) 2 else if (d == 40) (if (charCodeAt(src, p + 2) == 40) 3 else 2) else 1
          push(S_NODE)
          return emit(BlockTokens.NODE_DSTART, p + len)
        }
        41, 123 -> {
          push(S_NODE)
          return emit(BlockTokens.NODE_DSTART, if (charCodeAt(src, p + 1) == c) p + 2 else p + 1)
        }
        62 -> {
          push(S_NODE)
          return emit(BlockTokens.NODE_DSTART, p + 1)
        }
        91 -> {
          val d = charCodeAt(src, p + 1)
          push(S_NODE)
          val len = if (d == 91 || d == 124 || d == 40 || d == 92 || d == 47) 2 else 1
          return emit(BlockTokens.NODE_DSTART, p + len)
        }
        58 -> {
          val e = digits(p + 1)
          if (e > p + 1) return put(BlockTokens.SIZE, src.substring(p + 1, e), e)
          return false
        }
      }

      q = p
      while (q < n) {
        val ch = charCodeAt(src, q)
        if (if (ch in 0..127) ID_STOP[ch] == 1 else isSpace(ch)) break
        q++
      }
      return q > p && emit(BlockTokens.NODE_ID, q)
    }

    fun nodeEnd(c: Int): Boolean {
      val d = charCodeAt(src, p + 1)
      var len = 0
      when (c) {
        34 -> return quote()
        40 -> len = if (d == 45) 2 else if (d == 40) (if (charCodeAt(src, p + 2) == 40) 3 else 2) else 1
        41 -> len = if (d == 41) (if (charCodeAt(src, p + 2) == 41) 3 else 2) else if (d == 93) 2 else 1
        125 -> len = if (d == 125) 2 else 1
        45 -> len = if (d == 41) 2 else 0
        93 -> len = if (d == 93 || d == 41 || d == 62) 2 else 1
        92, 47 -> len = if (d == 93) 2 else 0
      }
      if (len == 0) return false
      pop()
      return emit(BlockTokens.NODE_DEND, p + len)
    }

    fun arrowDir(c: Int): Boolean {
      if (c == 41) {
        pop()
        pop()
        return put(BlockTokens.BLOCK_ARROW_END, "]>", ws(p + 1))
      }
      val from = ws(if (c == 44) p + 1 else p)
      for (dir in DIRECTIONS) {
        if (src.startsWith(dir, from)) {
          val e = ws(from + dir.length)
          return put(BlockTokens.DIR, src.substring(if (c == 44) from else p, e), e)
        }
      }
      return false
    }

    while (true) {
      if (p >= n) {
        val type = when (state) {
          S_INITIAL -> BlockTokens.EOF
          S_string -> BlockTokens.STR
          S_CLASSDEFID -> BlockTokens.CLASSDEF_STYLEOPTS
          S_CLASS_STYLE -> BlockTokens.STYLECLASS
          S_STYLE_DEFINITION -> BlockTokens.STYLE_DEFINITION_DATA
          S_acc_title -> BlockTokens.acc_title_value
          S_acc_descr -> BlockTokens.acc_descr_value
          S_acc_descr_multiline -> BlockTokens.acc_descr_multiline_value
          else -> -1
        }
        p = n
        if (type != -1) put(type, "", n)
        break
      }

      val c = charCodeAt(src, p)
      var ok = true

      when (state) {
        S_INITIAL -> ok = initial(c)
        S_string -> if (c == 34) {
          pop()
          p++
        } else {
          val e = src.indexOf('"', p)
          emit(BlockTokens.STR, if (e == -1) n else e)
        }
        S_md_string -> if (c == 96) {
          ok = charCodeAt(src, p + 1) == 34
          if (ok) {
            pop()
            p += 2
          }
        } else if (c == 34) {
          ok = false
        } else {
          var q = p + 1
          while (q < n) {
            val ch = charCodeAt(src, q)
            if (ch == 96 || ch == 34) break
            q++
          }
          emit(BlockTokens.MD_STR, q)
        }
        S_NODE -> ok = nodeEnd(c)
        S_BLOCK_ARROW -> if (c == 34) {
          quote()
        } else if (c == 93 && charCodeAt(src, p + 1) == 62) {
          val q = ws(p + 2)
          ok = charCodeAt(src, q) == 40
          if (ok) {
            push(S_ARROW_DIR)
            p = q + 1
          }
        } else {
          ok = false
        }
        S_ARROW_DIR -> ok = arrowDir(c)
        S_LLABEL -> if (c == 34) {
          if (charCodeAt(src, p + 1) == 96) {
            quote()
          } else {
            emit(BlockTokens.LINK_LABEL, p + 1)
            push(S_string)
          }
        } else {
          val e = linkEnd(ws(p))
          ok = e >= 0
          if (ok) {
            pop()
            emit(BlockTokens.LINK, ws(e))
          }
        }
        S_CLASSDEF -> {
          var type = BlockTokens.DEFAULT_CLASSDEF_ID
          var k = if (src.startsWith("DEFAULT", p)) p + 7 else p
          var q = ws(k)
          if (k == p || q == k) {
            type = BlockTokens.CLASSDEF_ID
            k = word(p)
            q = ws(k)
          }
          ok = k > p && q > k
          if (ok) {
            state = S_CLASSDEFID
            emit(type, q)
          }
        }
        S_CLASSDEFID -> lineState(BlockTokens.CLASSDEF_STYLEOPTS)
        S_CLASS -> ok = idList(BlockTokens.CLASSENTITY_IDS, S_CLASS_STYLE)
        S_CLASS_STYLE -> lineState(BlockTokens.STYLECLASS)
        S_STYLE_STMNT -> ok = idList(BlockTokens.STYLE_ENTITY_IDS, S_STYLE_DEFINITION)
        S_STYLE_DEFINITION -> lineState(BlockTokens.STYLE_DEFINITION_DATA)
        S_acc_title -> lineState(BlockTokens.acc_title_value)
        S_acc_descr -> lineState(BlockTokens.acc_descr_value)
        S_acc_descr_multiline -> if (c == 125) {
          pop()
          p++
        } else {
          val e = src.indexOf('}', p)
          emit(BlockTokens.acc_descr_multiline_value, if (e == -1) n else e)
        }
      }

      if (!ok) {
        types.add(BlockTokens.ERROR)
        texts.add("")
        starts.add(p)
        return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
      }
    }

    types.add(BlockTokens.END)
    texts.add("")
    starts.add(n)
    return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}

internal class BlockDb(private val warn: ((String) -> Unit)? = null) : DiagramModel {
  override val type = DiagramType.BLOCK
  var title: String? = null
  var accTitle: String? = null
  var accDescr: String? = null
  val root = BlockNode(id = "root", type = "composite", children = ArrayList(), columns = -1)
  var blocks: MutableList<BlockNode> = ArrayList()
  val edges = ArrayList<BlockNode>()
  val classes = LinkedHashMap<String, BlockClassDef>()
  val byId = LinkedHashMap<String, BlockNode>()

  private val pending = HashSet<String>()
  private val edgeCount = HashMap<String, Int>()
  private var ids = 0
  private var colors = 0
  private var spaces = 0

  fun typeStr2Type(typeStr: String?): String = when (typeStr) {
    "[]" -> "square"
    "()" -> "round"
    "(())" -> "circle"
    ">]" -> "rect_left_inv_arrow"
    "{}" -> "diamond"
    "{{}}" -> "hexagon"
    "([])" -> "stadium"
    "[[]]" -> "subroutine"
    "[()]" -> "cylinder"
    "((()))" -> "doublecircle"
    "[//]" -> "lean_right"
    "[\\\\]" -> "lean_left"
    "[/\\]" -> "trapezoid"
    "[\\/]" -> "inv_trapezoid"
    "<[]>" -> "block_arrow"
    else -> "na"
  }

  fun edgeStrToEdgeData(typeStr: String): String {
    val s = typeStr.trim()
    return when (if (s.isEmpty()) ' ' else s[s.length - 1]) {
      'x' -> "arrow_cross"
      'o' -> "arrow_circle"
      '>' -> "arrow_point"
      else -> ""
    }
  }

  fun edgeStrToEdgeStartData(typeStr: String): String {
    val s = typeStr.trim()
    return when (if (s.isEmpty()) ' ' else s[0]) {
      'x' -> "arrow_cross"
      'o' -> "arrow_circle"
      '<' -> "arrow_point"
      else -> "arrow_open"
    }
  }

  fun edgeStrToThickness(typeStr: String): String =
    if (typeStr.contains("==")) "thick" else "normal"

  fun edgeStrToPattern(typeStr: String): String =
    if (typeStr.contains(".-")) "dotted" else "solid"

  fun generateId(): String = "id-${++ids}"

  fun addStyleClass(id: String, styleAttributes: String = "") {
    val found = classes.getOrPut(id) { BlockClassDef(id) }
    for (attribute in styleAttributes.split(',')) {
      val semi = attribute.indexOf(';')
      val fixed = (if (semi == -1) attribute else attribute.substring(0, semi) + attribute.substring(semi + 1)).trim()
      if (attribute.contains("color")) {
        found.textStyles.add(fixed.replace("fill", "bgFill").replace("color", "fill"))
      }
      found.styles.add(fixed)
    }
  }

  fun addStyle2Node(id: String, styles: String = "") {
    named(id).styles = styles.split(',').toMutableList()
  }

  fun setCssClass(itemIds: String, cssClassName: String) {
    for (id in itemIds.split(',')) {
      val node = named(id.trim())
      val list = node.classes ?: ArrayList<String>().also { node.classes = it }
      list.add(cssClassName)
    }
  }

  private fun named(id: String): BlockNode {
    var block = byId[id]
    if (block == null) {
      block = BlockNode(id = id, type = "na", children = ArrayList())
      byId[id] = block
      pending.add(id)
    }
    return block
  }

  private class HierarchyFrame(
    val list: List<BlockNode>,
    val parent: BlockNode,
    val columns: Int,
  ) {
    var at = 0
    val children = ArrayList<BlockNode>()
  }

  private fun frame(statements: List<BlockStmt>, parent: BlockNode): HierarchyFrame {
    val list = ArrayList<BlockNode>(statements.size)
    for (s in statements) {
      when (s) {
        is BlockStmt.Single -> list.add(s.block)
        is BlockStmt.Chain -> list.addAll(s.list)
      }
    }
    var columns = -1
    for (block in list) {
      if (block.type == "column-setting") {
        columns = block.columns ?: -1
        break
      }
    }
    return HierarchyFrame(list, parent, columns)
  }

  fun setHierarchy(statements: List<BlockStmt>) {
    val stack = ArrayList<HierarchyFrame>()
    stack.add(frame(statements, root))
    while (stack.isNotEmpty()) {
      val f = stack[stack.size - 1]
      if (f.at == f.list.size) {
        f.parent.children = f.children
        stack.removeAt(stack.size - 1)
        continue
      }
      val block = f.list[f.at++]
      val wCols = block.widthInColumns
      if (f.columns > 0 && block.type != "column-setting" && wCols != null && wCols > f.columns) {
        warn?.invoke("Block ${block.id} width $wCols exceeds configured column width ${f.columns}")
      }
      when (block.type) {
        "classDef" -> {
          addStyleClass(block.id, block.css ?: "")
          continue
        }
        "applyClass" -> {
          setCssClass(block.id, block.styleClass ?: "")
          continue
        }
        "applyStyles" -> {
          block.stylesStr?.let { if (it.isNotEmpty()) addStyle2Node(block.id, it) }
          continue
        }
        "column-setting" -> {
          f.parent.columns = block.columns ?: -1
          continue
        }
        "edge" -> {
          val count = (edgeCount[block.id] ?: 0) + 1
          edgeCount[block.id] = count
          block.id = "$count-${block.id}"
          edges.add(block)
          continue
        }
      }

      if (block.id.isEmpty()) block.id = generateId()
      if (block.label.isNullOrEmpty()) block.label = if (block.type == "composite") "" else block.id
      val known = byId[block.id]
      val fresh = known == null || pending.remove(block.id)
      if (!fresh && known != null) {
        if (block.type != "na") known.type = block.type
        if (block.label != block.id) known.label = block.label
      } else {
        if (known != null) {
          block.classes = known.classes
          block.styles = known.styles
        }
        if (block.type == "composite") block.colorIndex = colors++
        byId[block.id] = block
      }

      val inner = block.children
      block.children = ArrayList()
      if (block.type == "space") {
        val width = block.width ?: 1
        if (!(width <= MAX_SPACES - spaces)) {
          throw PeleError(
            "A block diagram can hold at most $MAX_SPACES space blocks.",
            PeleErrorCode.LIMIT,
            PeleErrorInfo(type = "block"),
          )
        }
        spaces += max(width, 0)
        for (j in 0 until width) {
          val copy = BlockNode(
            id = "${block.id}-$j",
            type = block.type,
            label = block.label,
            children = ArrayList(),
            width = block.width,
            classes = block.classes,
            styles = block.styles,
          )
          byId[copy.id] = copy
          f.children.add(copy)
        }
      } else if (fresh) {
        f.children.add(block)
      }
      if (!inner.isNullOrEmpty()) {
        stack.add(frame(inner.map { BlockStmt.Single(it) }, block))
      }
    }
    blocks = root.children ?: ArrayList()
  }

  companion object {
    private const val MAX_SPACES = 100_000
  }
}

internal object BlockParser {
  private const val STATEMENT_START =
    "'NODE_ID', 'COLUMNS', 'SPACE_BLOCK', 'BLOCK_DIAGRAM_KEY', 'id-block', 'classDef', 'class', 'style'"

  private class NodeInfo(
    val id: String,
    val label: String? = null,
    val typeStr: String? = null,
    val directions: MutableList<String>? = null,
  )

  private class ParseFrame(val list: MutableList<BlockStmt>, val header: BlockStmt?)

  private fun closeDocument(list: MutableList<BlockStmt>): MutableList<BlockStmt> {
    if (list.isEmpty()) return list
    val last = list[list.size - 1]
    if (last !is BlockStmt.Chain) return list
    list.removeAt(list.size - 1)
    for (b in last.list) list.add(BlockStmt.Single(b))
    return list
  }

  fun parseBlock(src: String, db: BlockDb) {
    val tok = BlockLexer.tokenize(src)
    val types = tok.types
    val texts = tok.texts
    val starts = tok.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == BlockTokens.ERROR) throw syntaxError("block", src, starts[i], "", true)
      throw syntaxError("block", src, starts[i], "Expecting $expected, got '${BlockTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${BlockTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun node(): NodeInfo {
      val id = expect(BlockTokens.NODE_ID)
      if (types[i] == BlockTokens.NODE_DSTART) {
        val open = texts[i++]
        val label = expect(BlockTokens.STR)
        return NodeInfo(id, label, open + expect(BlockTokens.NODE_DEND))
      }
      if (types[i] == BlockTokens.BLOCK_ARROW_START) {
        val open = texts[i++]
        val label = expect(BlockTokens.STR)
        val directions = mutableListOf(expect(BlockTokens.DIR))
        while (types[i] == BlockTokens.DIR) directions.add(texts[i++])
        return NodeInfo(id, label, open + expect(BlockTokens.BLOCK_ARROW_END), directions)
      }
      return NodeInfo(id)
    }

    fun nodeStatement(): BlockStmt {
      val first = node()
      val size = if (types[i] == BlockTokens.SIZE) jsParseInt(texts[i++], 10).toInt() else 1
      var from = BlockNode(
        id = first.id,
        label = first.label,
        type = db.typeStr2Type(first.typeStr),
        directions = first.directions,
        widthInColumns = size,
      )
      var chain: MutableList<BlockNode>? = null
      while (types[i] == BlockTokens.LINK || types[i] == BlockTokens.START_LINK) {
        var label = ""
        if (types[i++] == BlockTokens.START_LINK) {
          expect(BlockTokens.LINK_LABEL)
          label = expect(BlockTokens.STR)
          expect(BlockTokens.LINK)
        }
        val link = texts[i - 1]
        val to = node()
        val arrowTypeEnd = db.edgeStrToEdgeData(link)
        val arrowTypeStart = db.edgeStrToEdgeStartData(link)
        val thickness = db.edgeStrToThickness(link)
        val pattern = db.edgeStrToPattern(link)
        val currentChain = chain ?: mutableListOf(
          BlockNode(
            id = from.id,
            label = from.label,
            type = from.type,
            directions = from.directions,
          ),
        ).also { chain = it }
        from = BlockNode(
          id = to.id,
          label = to.label,
          type = db.typeStr2Type(to.typeStr),
          directions = to.directions,
        )
        val prevId = currentChain[currentChain.size - 1].id
        currentChain.add(
          BlockNode(
            id = "$prevId-${to.id}",
            start = prevId,
            end = to.id,
            label = label,
            type = "edge",
            thickness = thickness,
            pattern = pattern,
            directions = to.directions,
            arrowTypeEnd = arrowTypeEnd,
            arrowTypeStart = arrowTypeStart,
          ),
        )
        currentChain.add(from)
      }
      return chain?.let { BlockStmt.Chain(it) } ?: BlockStmt.Single(from)
    }

    expect(BlockTokens.KEY)
    val open = ArrayList<ParseFrame>()
    var list: MutableList<BlockStmt> = ArrayList()
    while (true) {
      when (types[i]) {
        BlockTokens.NODE_ID -> list.add(nodeStatement())
        BlockTokens.COLUMNS -> list.add(
          BlockStmt.Single(BlockNode(type = "column-setting", columns = jsParseInt(texts[i++], 10).toInt())),
        )
        BlockTokens.SPACE_BLOCK -> {
          val width = jsParseInt(texts[i++], 10).toInt()
          list.add(BlockStmt.Single(BlockNode(id = db.generateId(), type = "space", label = "", width = width, children = ArrayList())))
        }
        BlockTokens.KEY -> {
          i++
          open.add(ParseFrame(list, null))
          list = ArrayList()
        }
        BlockTokens.ID_BLOCK -> {
          i++
          if (types[i] != BlockTokens.NODE_ID) fail("'NODE_ID'")
          open.add(ParseFrame(list, nodeStatement()))
          list = ArrayList()
        }
        BlockTokens.end -> {
          if (open.isEmpty() || list.isEmpty()) fail(STATEMENT_START)
          val frame = open.removeAt(open.size - 1)
          i++
          val id = db.generateId()
          val closed = closeDocument(list)
          val children = ArrayList<BlockNode>()
          for (s in closed) {
            when (s) {
              is BlockStmt.Single -> children.add(s.block)
              is BlockStmt.Chain -> children.addAll(s.list)
            }
          }
          list = frame.list
          val header = frame.header
          if (header == null) {
            list.add(BlockStmt.Single(BlockNode(id = id, type = "composite", label = "", children = children)))
          } else {
            // Mirror JS: { ...frame.header, type: 'composite', children }
            // Note: in TS, frame.header is Statement (either Block or Block[]).
            when (header) {
              is BlockStmt.Single -> {
                val h = header.block
                h.type = "composite"
                h.children = children
                list.add(BlockStmt.Single(h))
              }
              is BlockStmt.Chain -> {
                // Header was a link statement (array) without an id of its own; create composite with children.
                // Note db.setHierarchy checks block.id ??= generateId(); empty id triggers generateId.
                list.add(BlockStmt.Single(BlockNode(id = "", type = "composite", children = children)))
              }
            }
          }
        }
        BlockTokens.CLASSDEF -> {
          i++
          val id = expect(BlockTokens.CLASSDEF_ID).trim()
          list.add(BlockStmt.Single(BlockNode(id = id, type = "classDef", css = expect(BlockTokens.CLASSDEF_STYLEOPTS).trim())))
        }
        BlockTokens.CLASS -> {
          i++
          val id = expect(BlockTokens.CLASSENTITY_IDS).trim()
          list.add(BlockStmt.Single(BlockNode(id = id, type = "applyClass", styleClass = expect(BlockTokens.STYLECLASS).trim())))
        }
        BlockTokens.STYLE -> {
          i++
          val id = expect(BlockTokens.STYLE_ENTITY_IDS).trim()
          list.add(BlockStmt.Single(BlockNode(id = id, type = "applyStyles", stylesStr = expect(BlockTokens.STYLE_DEFINITION_DATA).trim())))
        }
        BlockTokens.EOF -> {
          if (open.isNotEmpty()) fail("$STATEMENT_START, 'end'")
          if (list.isEmpty()) fail(STATEMENT_START)
          db.setHierarchy(closeDocument(list))
          return
        }
        else -> fail(
          if (list.isEmpty()) STATEMENT_START
          else STATEMENT_START + (if (open.isNotEmpty()) ", 'end'" else ", 'EOF'"),
        )
      }
    }
  }
}

internal object BlockDiagram : Diagram<BlockDb> {
  override val type = DiagramType.BLOCK
  override val math = true

  private const val GAP = 12.0
  private const val WRAP = 200.0
  private const val CORNER = 8.0
  private const val SHAPE_ATTRS = " fill=\"var(--_s)\" stroke=\"var(--_b)\""
  private const val LINE_ATTRS = " stroke=\"var(--_b)\""
  private val NO_CLASSES = emptyList<String>()
  private val NO_BLOCKS = emptyList<BlockNode>()
  private val DEFAULT_CLASS = listOf("default")
  private const val OBSTACLE_BUDGET = 2_000_000
  private const val LABEL_GAP = 4.0

  private val SHAPES = hashMapOf(
    "square" to "rect",
    "round" to "rounded",
    "circle" to "circle",
    "doublecircle" to "dbl-circ",
    "diamond" to "diam",
    "hexagon" to "hex",
    "stadium" to "stadium",
    "subroutine" to "fr-rect",
    "cylinder" to "cyl",
    "rect_left_inv_arrow" to "odd",
    "lean_right" to "lean-r",
    "lean_left" to "lean-l",
    "trapezoid" to "trap-b",
    "inv_trapezoid" to "trap-t",
  )

  private val FIXED = hashSetOf("circle", "dbl-circ", "diam")
  private val WIDE = hashSetOf("stadium", "hex", "odd", "lean-r", "lean-l", "trap-b", "trap-t")

  private const val KIND_LEAF = 0
  private const val KIND_ARROW = 1
  private const val KIND_COMPOSITE = 2
  private const val KIND_SPACE = 3

  private class BlockView(
    val block: BlockNode,
    val kind: Int,
    val index: Int,
    val shape: String,
    val label: Label,
    val style: ResolvedStyle,
    val mask: Int,
    val dx: Double,
    var dy: Double,
    var bw: Double = 0.0,
    var bh: Double = 0.0,
    columns: Int,
    span: Int,
    space: Boolean,
    head: Double,
    nw: Double,
    nh: Double,
  ) : BlockCell(
    columns = columns,
    span = span,
    space = space,
    head = head,
    nw = nw,
    nh = nh,
  )

  private open class BoxBounds(
    var xBox: Double,
    var yBox: Double,
    var bwBox: Double,
    var bhBox: Double,
  )

  private class Route(
    val edge: BlockNode,
    val points: MutableList<Double>,
    val loop: Int,
    val label: Label,
    var lx: Double,
    var ly: Double,
  )

  private val SQRT1_2 = sqrt(0.5)
  private val SPOTS = doubleArrayOf(0.5, 0.3, 0.7, 0.15, 0.85)

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): BlockDb {
    val db = BlockDb()
    db.title = title
    BlockParser.parseBlock(source, db)
    return db
  }

  override fun render(model: BlockDb, config: Config, options: RenderOptions): Rendered {
    return tighten(options) { tight -> draw(model, config, options, tight) }
  }

  private fun isRound(v: BlockView): Boolean =
    v.kind == KIND_LEAF && (v.shape == "circle" || v.shape == "dbl-circ")

  private fun edgeY(v: BlockView, x: Double, sign: Double): Double {
    val hw = v.bw / 2.0
    val hh = v.bh / 2.0
    val dx = abs(x - v.x)
    var reach = hh
    if (isRound(v)) {
      reach = sqrt(max(hw * hw - dx * dx, 0.0))
    } else if (v.kind == KIND_LEAF && v.shape == "diam") {
      reach = hh * max(1.0 - dx / hw, 0.0)
    } else if (v.kind == KIND_LEAF) {
      reach = hh - shapeInset(v.shape, v.bw, v.bh, if (sign > 0.0) 2 else 0)
    } else if (v.kind == KIND_ARROW && BlockArrows.arrowAxis(v.mask) == "x") {
      reach = hh - BlockArrows.OVERHANG
    }
    return v.y + sign * reach
  }

  private fun edgeX(v: BlockView, y: Double, sign: Double): Double {
    val hw = v.bw / 2.0
    val hh = v.bh / 2.0
    val dy = abs(y - v.y)
    var reach = hw
    if (isRound(v)) {
      reach = sqrt(max(hh * hh - dy * dy, 0.0))
    } else if (v.kind == KIND_LEAF && v.shape == "diam") {
      reach = hw * max(1.0 - dy / hh, 0.0)
    } else if (v.kind == KIND_LEAF) {
      reach = hw - shapeInset(v.shape, v.bw, v.bh, if (sign > 0.0) 1 else 3)
    } else if (v.kind == KIND_ARROW && BlockArrows.arrowAxis(v.mask) == "y") {
      reach = hw - BlockArrows.OVERHANG
    }
    return v.x + sign * reach
  }

  private fun border(v: BlockView, tx: Double, ty: Double, out: MutableList<Double>) {
    val dx = tx - v.x
    val dy = ty - v.y
    val hw = v.bw / 2.0
    val hh = v.bh / 2.0
    var k: Double
    if (isRound(v)) {
      val len = hypot(dx, dy)
      k = hw / (if (len == 0.0) 1.0 else len)
    } else if (v.kind == KIND_LEAF && v.shape == "diam") {
      val den = abs(dx) / hw + abs(dy) / hh
      k = 1.0 / (if (den == 0.0) 1.0 else den)
    } else {
      val kx = if (dx == 0.0) Double.POSITIVE_INFINITY else hw / abs(dx)
      val ky = if (dy == 0.0) Double.POSITIVE_INFINITY else hh / abs(dy)
      k = min(kx, ky)
    }
    if (k == Double.POSITIVE_INFINITY) k = 0.0
    out.add(v.x + dx * k)
    out.add(v.y + dy * k)
  }

  private fun crossesBox(x1: Double, y1: Double, x2: Double, y2: Double, v: BlockView): Boolean {
    val l = v.x - v.bw / 2.0 + 1.0
    val r = v.x + v.bw / 2.0 - 1.0
    val t = v.y - v.bh / 2.0 + 1.0
    val b = v.y + v.bh / 2.0 - 1.0
    if ((x1 < l && x2 < l) || (x1 > r && x2 > r) || (y1 < t && y2 < t) || (y1 > b && y2 > b)) return false
    if (x1 == x2 || y1 == y2) return true
    val dx = x2 - x1
    val dy = y2 - y1
    fun side(x: Double, y: Double): Double = sign(dx * (y - y1) - dy * (x - x1))
    val first = side(l, t)
    return first == 0.0 || side(r, t) != first || side(r, b) != first || side(l, b) != first
  }

  private fun hits(points: List<Double>, s: BlockView, t: BlockView, obstacles: List<BlockView>): Int {
    var count = 0
    for (v in obstacles) {
      if (v === s || v === t) continue
      var i = 0
      while (i + 3 < points.size) {
        if (crossesBox(points[i], points[i + 1], points[i + 2], points[i + 3], v)) {
          count++
          break
        }
        i += 2
      }
    }
    return count
  }

  private fun routeEdge(s: BlockView, t: BlockView, shift: Double, obstacles: List<BlockView>?): MutableList<Double> {
    val sl = s.x - s.bw / 2.0
    val sr = s.x + s.bw / 2.0
    val st = s.y - s.bh / 2.0
    val sb = s.y + s.bh / 2.0
    val tl = t.x - t.bw / 2.0
    val tr = t.x + t.bw / 2.0
    val tt = t.y - t.bh / 2.0
    val tb = t.y + t.bh / 2.0
    val x1 = max(sl, tl)
    val x2 = min(sr, tr)
    val y1 = max(st, tt)
    val y2 = min(sb, tb)
    val overX = x2 - x1 > 6.0
    val overY = y2 - y1 > 6.0

    if (overX && overY) {
      val inner = if (s.bw * s.bh <= t.bw * t.bh) s else t
      val outer = if (inner === s) t else s
      val up = inner.y - inner.bh / 2.0 - (outer.y - outer.bh / 2.0)
      val down = outer.y + outer.bh / 2.0 - (inner.y + inner.bh / 2.0)
      val left = inner.x - inner.bw / 2.0 - (outer.x - outer.bw / 2.0)
      val right = outer.x + outer.bw / 2.0 - (inner.x + inner.bw / 2.0)
      val least = min(min(up, down), min(left, right))
      val points = when (least) {
        down -> mutableListOf(inner.x, edgeY(inner, inner.x, 1.0), inner.x, outer.y + outer.bh / 2.0)
        up -> mutableListOf(inner.x, edgeY(inner, inner.x, -1.0), inner.x, outer.y - outer.bh / 2.0)
        right -> mutableListOf(edgeX(inner, inner.y, 1.0), inner.y, outer.x + outer.bw / 2.0, inner.y)
        else -> mutableListOf(edgeX(inner, inner.y, -1.0), inner.y, outer.x - outer.bw / 2.0, inner.y)
      }
      return if (inner === s) points else mutableListOf(points[2], points[3], points[0], points[1])
    }
    if (overX) {
      val margin = min(6.0, (x2 - x1) / 2.0)
      val x = min(max((x1 + x2) / 2.0 + shift, x1 + margin), x2 - margin)
      val down = if (t.y > s.y) 1.0 else -1.0
      return mutableListOf(x, edgeY(s, x, down), x, edgeY(t, x, -down))
    }
    if (overY) {
      val margin = min(6.0, (y2 - y1) / 2.0)
      val y = min(max((y1 + y2) / 2.0 + shift, y1 + margin), y2 - margin)
      val right = if (t.x > s.x) 1.0 else -1.0
      return mutableListOf(edgeX(s, y, right), y, edgeX(t, y, -right), y)
    }

    val right = if (t.x > s.x) 1.0 else -1.0
    val down = if (t.y > s.y) 1.0 else -1.0
    val across = mutableListOf(edgeX(s, s.y, right), s.y, t.x, s.y, t.x, edgeY(t, t.x, -down))
    val along = mutableListOf(s.x, edgeY(s, s.x, down), s.x, t.y, edgeX(t, t.y, -right), t.y)
    val wide = abs(t.x - s.x) >= abs(t.y - s.y)
    var best = if (wide) across else along
    if (obstacles == null) return best
    var least = hits(best, s, t, obstacles)
    if (least == 0) return best
    val other = if (wide) along else across
    val count = hits(other, s, t, obstacles)
    if (count < least) {
      best = other
      least = count
    }
    if (least == 0) return best
    val direct = ArrayList<Double>(4)
    border(s, t.x, t.y, direct)
    border(t, s.x, s.y, direct)
    return if (hits(direct, s, t, obstacles) < least) direct else best
  }

  private fun trace(p: List<Double>, startTrimIn: Double, endTrimIn: Double): EdgePath {
    var startTrim = startTrimIn
    var endTrim = endTrimIn
    val n = p.size
    val sx = p[0]
    val sy = p[1]
    val ex = p[n - 2]
    val ey = p[n - 1]
    var ax = p[2] - sx
    var ay = p[3] - sy
    val first = hypot(ax, ay)
    ax /= if (first == 0.0) 1.0 else first
    ay /= if (first == 0.0) 1.0 else first
    var bx = ex - p[n - 4]
    var by = ey - p[n - 3]
    val last = hypot(bx, by)
    bx /= if (last == 0.0) 1.0 else last
    by /= if (last == 0.0) 1.0 else last
    if (n == 4 && startTrim + endTrim > first) {
      val scale = first / (startTrim + endTrim)
      startTrim *= scale
      endTrim *= scale
    }
    startTrim = min(startTrim, first)
    endTrim = min(endTrim, last)
    val d = StringBuilder("M${num(sx + ax * startTrim)},${num(sy + ay * startTrim)}")
    if (n == 6) {
      val r = max(0.0, min(CORNER, min(first - startTrim, last - endTrim)))
      d.append("L${num(p[2] - ax * r)},${num(p[3] - ay * r)}Q${num(p[2])},${num(p[3])} ${num(p[2] + bx * r)},${num(p[3] + by * r)}")
    }
    d.append("L${num(ex - bx * endTrim)},${num(ey - by * endTrim)}")
    return EdgePath(
      d = d.toString(),
      sx = sx,
      sy = sy,
      sdx = -ax,
      sdy = -ay,
      ex = ex,
      ey = ey,
      edx = bx,
      edy = by,
    )
  }

  private data class LoopArc(val px: Double, val py: Double, val r: Double, val a1: Double, val a2: Double)

  private fun loopArc(v: BlockView, k: Int): LoopArc {
    val hw = v.bw / 2.0
    val hh = v.bh / 2.0
    val r = max(1.0, min(10.0 + 5.0 * (k - 1), min(hw, hh)))
    if (isRound(v)) {
      val px = v.x + hw * SQRT1_2
      val py = v.y - hw * SQRT1_2
      val half = 2.0 * asin(min(1.0, r / (2.0 * hw)))
      fun angle(at: Double): Double = atan2(v.y - hw * sin(at) - py, v.x + hw * cos(at) - px)
      return LoopArc(px, py, r, angle(PI / 4.0 + half), angle(PI / 4.0 - half))
    }
    if (v.kind == KIND_LEAF && v.shape == "diam") {
      val slope = atan2(hh, hw)
      return LoopArc(v.x + hw / 2.0, v.y - hh / 2.0, r, slope + PI, slope)
    }
    return LoopArc(v.x + hw, v.y - hh, r, PI, PI / 2.0)
  }

  private fun loopPath(v: BlockView, k: Int, startTrim: Double, endTrim: Double): EdgePath {
    val (px, py, r, a1, a2) = loopArc(v, k)
    val from = a1 + startTrim / r
    val to = a2 - endTrim / r
    var sweep = (to - from) % (2.0 * PI)
    if (sweep <= 0.0) sweep += 2.0 * PI
    val x1 = px + r * cos(from)
    val y1 = py + r * sin(from)
    val x2 = px + r * cos(to)
    val y2 = py + r * sin(to)
    val sx = px + r * cos(a1)
    val sy = py + r * sin(a1)
    val ex = px + r * cos(a2)
    val ey = py + r * sin(a2)
    val sl = hypot(sx - x1, sy - y1)
    val el = hypot(ex - x2, ey - y2)
    return EdgePath(
      d = "M${num(x1)},${num(y1)}A${num(r)},${num(r)} 0 ${if (sweep > PI) 1 else 0} 1 ${num(x2)},${num(y2)}",
      sx = sx,
      sy = sy,
      sdx = if (sl > 0.0) (sx - x1) / sl else sin(a1),
      sdy = if (sl > 0.0) (sy - y1) / sl else -cos(a1),
      ex = ex,
      ey = ey,
      edx = if (el > 0.0) (ex - x2) / el else -sin(a2),
      edy = if (el > 0.0) (ey - y2) / el else cos(a2),
    )
  }

  private fun labelSpot(
    p: List<Double>,
    at: Int,
    w: Double,
    h: Double,
    s: BlockView,
    t: BlockView,
    obstacles: List<BoxBounds>?,
  ): Double {
    if (obstacles == null) return 0.5
    for (spot in SPOTS) {
      val x = p[at] + (p[at + 2] - p[at]) * spot
      val y = p[at + 1] + (p[at + 3] - p[at + 1]) * spot
      if (!covers(x, y, w, h, s, t, obstacles)) return spot
    }
    return 0.5
  }

  private fun stackLabels(
    stack: List<Int>,
    routes: List<Route>,
    legs: Array<DoubleArray?>,
    s: BlockView,
    t: BlockView,
    obstacles: List<BoxBounds>?,
  ): Double {
    val firstLeg = legs[stack[0]]!!
    val vertical = firstLeg[0] == firstLeg[2]
    var lo = Double.NEGATIVE_INFINITY
    var hi = Double.POSITIVE_INFINITY
    var need = -LABEL_GAP
    var crowded = false
    for (a in stack.indices) {
      val leg = legs[stack[a]]!!
      if (if (vertical) leg[0] != leg[2] else leg[1] != leg[3]) return 0.0
      lo = max(lo, if (vertical) min(leg[1], leg[3]) else min(leg[0], leg[2]))
      hi = min(hi, if (vertical) max(leg[1], leg[3]) else max(leg[0], leg[2]))
      val p = routes[stack[a]]
      need += (if (vertical) p.label.height else p.label.width + 8.0) + LABEL_GAP
      for (b in 0 until a) {
        val q = routes[stack[b]]
        if (abs(p.lx - q.lx) < (p.label.width + q.label.width) / 2.0 + 8.0 &&
          abs(p.ly - q.ly) < (p.label.height + q.label.height) / 2.0
        ) {
          crowded = true
        }
      }
    }
    if (!crowded) return 0.0
    if (need > hi - lo - 2.0 * ARROW) return need - (hi - lo - 2.0 * ARROW)
    val along = ArrayList<Double>(stack.size)
    var next = (lo + hi - need) / 2.0
    for (idx in stack) {
      val r = routes[idx]
      val size = if (vertical) r.label.height else r.label.width + 8.0
      val at = next + size / 2.0
      if (covers(if (vertical) r.lx else at, if (vertical) at else r.ly, r.label.width + 8.0, r.label.height, s, t, obstacles)) {
        return 0.0
      }
      along.add(at)
      next += size + LABEL_GAP
    }
    for (k in stack.indices) {
      val i = stack[k]
      if (vertical) routes[i].ly = along[k] else routes[i].lx = along[k]
    }
    return 0.0
  }

  private fun widen(
    parents: Array<BlockView?>,
    s: BlockView,
    t: BlockView,
    vertical: Boolean,
    short: Int,
    base: IdentityHashMap<MutableList<Double>, List<Double>>,
  ): Boolean {
    val chain = HashSet<BlockView>()
    var v: BlockView? = s
    while (v != null) {
      chain.add(v)
      v = parents[v.index]
    }
    var tb: BlockView? = null
    var box: BlockView? = t
    while (box != null && box !in chain) {
      tb = box
      box = parents[box.index]
    }
    if (box == null || tb == null || box === s) return false
    var sb = s
    while (parents[sb.index] !== box) sb = parents[sb.index]!!
    val at: Int
    if (vertical) {
      if (sb.row == tb.row) return false
      at = max(sb.row, tb.row) - 1
      if (box.rowGaps === BlockCell.NO_GAPS) box.rowGaps = ArrayList()
    } else {
      val l = if (sb.col < tb.col) sb else tb
      val r = if (sb.col < tb.col) tb else sb
      if (r.col < l.col + l.span) return false
      at = r.col - 1
      if (box.colGaps === BlockCell.NO_GAPS) box.colGaps = ArrayList()
    }
    val gaps = if (vertical) box.rowGaps else box.colGaps
    val orig = base.getOrPut(gaps) { gaps.toList() }
    while (gaps.size <= at) gaps.add(0.0)
    gaps[at] = max(gaps[at], orig.getOrElse(at) { 0.0 } + short)
    return true
  }

  private fun draw(model: BlockDb, config: Config, options: RenderOptions, tight: Boolean): Rendered {
    val size = options.fontSize ?: 16.0
    val edgeSize = kotlin.math.round(size * 0.875).toInt()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons
    val blockConfig = config["block"] as? Map<*, *>
    val configured = blockConfig?.get("padding")
    val gapFromConfig = if (configured is Number && configured.toDouble() >= 0.0) {
      min(configured.toDouble(), 200.0)
    } else {
      GAP
    }
    val gap = min(gapFromConfig, if (tight) 6.0 else Double.POSITIVE_INFINITY)
    val wrap = if (tight) 80.0 else WRAP

    fun styleOf(block: BlockNode): ResolvedStyle {
      val declarations = ArrayList<String>()
      fun add(styles: List<String>) {
        for (style in styles) {
          for (part in style.split(';')) declarations.add(part)
        }
      }
      val cls = block.classes
      for (name in if (!cls.isNullOrEmpty()) cls else DEFAULT_CLASS) {
        val def = model.classes[name]
        if (def != null) add(def.styles)
      }
      block.styles?.let { add(it) }
      return resolveStyle(declarations)
    }

    fun view(block: BlockNode, index: Int): BlockView {
      val type = block.type
      val style = if (type == "space") resolveStyle(NO_CLASSES) else styleOf(block)
      val textStyle = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val fontSize = style.fontSize ?: size
      var kind = KIND_LEAF
      var shape = ""
      val label: Label
      var nw = 0.0
      var nh = 0.0
      var head = 0.0
      var mask = 0
      var dx = 0.0
      var dy = 0.0
      when (type) {
        "space" -> {
          kind = KIND_SPACE
          label = layoutLabel(null, false, measurer, fontSize, wrap)
        }
        "composite" -> {
          kind = KIND_COMPOSITE
          label = layoutLabel(block.label, false, measurer, fontSize, if (tight) titleRoom(options) else 4000.0, textStyle)
          head = if (label.height > 0.0) label.height + 4.0 else 0.0
          nw = label.width + 2.0 * gap
          nh = head + 2.0 * gap
        }
        "block_arrow" -> {
          kind = KIND_ARROW
          label = layoutLabel(block.label, false, measurer, fontSize, wrap, textStyle)
          var blank = true
          for (line in label.lines) {
            for (part in line) {
              if (part.icon != null || part.text.trim().isNotEmpty()) {
                blank = false
                break
              }
            }
            if (!blank) break
          }
          mask = BlockArrows.arrowMask(block.directions)
          val s = if (blank) BlockArrows.arrowSize(mask, 0.0, 0.0) else BlockArrows.arrowSize(mask, label.width, label.height)
          nw = s.w
          nh = s.h
          dx = s.dx
          dy = s.dy
        }
        else -> {
          shape = SHAPES[type ?: ""] ?: "rect"
          label = layoutLabel(block.label, false, measurer, fontSize, wrap, textStyle)
          val s = shapeSize(shape, label.width, label.height)
          nw = s.w
          nh = if (shape == "cyl") max(s.h, label.height + 40.0) else s.h
          dy = s.dy
        }
      }
      return BlockView(
        block = block,
        kind = kind,
        index = index,
        shape = shape,
        label = label,
        style = style,
        mask = mask,
        dx = dx,
        dy = dy,
        columns = if (kind == KIND_COMPOSITE) (block.columns ?: -1) else -1,
        span = if (kind == KIND_SPACE) 1 else (block.widthInColumns ?: 1),
        space = kind == KIND_SPACE,
        head = head,
        nw = nw,
        nh = nh,
      )
    }

    val root = view(model.root, 0)
    root.nw = 0.0
    root.nh = 0.0
    val order = ArrayList<BlockView>()
    order.add(root)
    val parentsList = ArrayList<BlockView?>()
    parentsList.add(null)
    val byId = HashMap<String, BlockView>()
    var oi = 0
    while (oi < order.size) {
      val parent = order[oi++]
      if (parent.kind != KIND_COMPOSITE) continue
      for (child in parent.block.children ?: NO_BLOCKS) {
        val v = view(child, order.size)
        parent.children.add(v)
        parentsList.add(parent)
        order.add(v)
        if (v.kind != KIND_SPACE) byId[child.id] = v
      }
    }
    val parents = parentsList.toTypedArray()

    val obstacles = ArrayList<BlockView>()
    val titles = ArrayList<BoxBounds>()
    val widths = DoubleArray(order.size) { idx -> order[idx].nw }
    fun place(): BlockSize {
      for (v in order) v.nw = widths[v.index]
      val content = BlockGridLayout.layout(root, gap)
      obstacles.clear()
      titles.clear()
      for (v in order) {
        if (v.kind == KIND_LEAF && v.shape in FIXED) {
          v.bw = v.nw
          v.bh = v.nh
        } else if (v.kind == KIND_ARROW) {
          v.bw = if (v.span > 1) v.w else v.nw
          v.bh = v.nh
        } else {
          v.bw = v.w
          v.bh = if (v.kind == KIND_LEAF && v.shape in WIDE) v.nh else v.h
        }
        if (v.kind == KIND_LEAF && v.shape == "cyl") {
          v.dy = min(12.0, max(6.0, v.bw / 14.0)) / 2.0
        }
        if (v.kind == KIND_LEAF || v.kind == KIND_ARROW) {
          obstacles.add(v)
        } else if (v.head > 0.0) {
          titles.add(BoxBounds(v.x, v.y - v.h / 2.0 + (v.head + gap) / 2.0 + 2.0, v.label.width, v.label.height))
        }
      }
      return content
    }
    var content = place()

    val pairs = HashMap<Int, Int>()
    val labelled = HashSet<Int>()
    val ends = ArrayList<Pair<BlockView, BlockView>>()
    val drawn = ArrayList<BlockNode>()
    for (edge in model.edges) {
      val s = byId[edge.start ?: ""] ?: continue
      val t = byId[edge.end ?: ""] ?: continue
      val key = min(s.index, t.index) * order.size + max(s.index, t.index)
      pairs[key] = (pairs[key] ?: 0) + 1
      if (!edge.label.isNullOrEmpty()) labelled.add(key)
      ends.add(Pair(s, t))
      drawn.add(edge)
    }

    val check = if (drawn.size * obstacles.size <= OBSTACLE_BUDGET) obstacles else null
    val routes = ArrayList<Route>()
    val stacks = LinkedHashMap<Int, MutableList<Int>>()
    val legs = arrayOfNulls<DoubleArray>(drawn.size)

    fun route() {
      val seen = HashMap<Int, Int>()
      routes.clear()
      stacks.clear()
      val checkBoxes = check?.let { list -> list.map { BlockViewBox(it) } }
      for (i in drawn.indices) {
        val (s, t) = ends[i]
        val key = min(s.index, t.index) * order.size + max(s.index, t.index)
        val total = pairs[key] ?: 1
        val k = seen[key] ?: 0
        seen[key] = k + 1
        val label = layoutLabel(drawn[i].label, false, measurer, edgeSize.toDouble(), WRAP)
        val points: MutableList<Double>
        val lx: Double
        val ly: Double
        if (s === t) {
          val arc = loopArc(s, k + 1)
          points = ArrayList()
          lx = arc.px + arc.r + 6.0 + label.width / 2.0
          ly = arc.py - arc.r / 2.0
        } else {
          val step = if (key in labelled) kotlin.math.round(edgeSize * 1.5) + 2.0 else 14.0
          points = routeEdge(s, t, (k - (total - 1) / 2.0) * step, check)
          val n = points.size
          val firstLeg = abs(points[2] - points[0]) + abs(points[3] - points[1])
          val lastLeg = abs(points[n - 2] - points[n - 4]) + abs(points[n - 1] - points[n - 3])
          val at = if (n == 6 && lastLeg > firstLeg) 2 else 0
          val spot = if (label.width > 0.0) labelSpot(points, at, label.width + 8.0, label.height, s, t, checkBoxes) else 0.5
          lx = points[at] + (points[at + 2] - points[at]) * spot
          ly = points[at + 1] + (points[at + 3] - points[at + 1]) * spot
          if (label.width > 0.0 && total > 1) {
            legs[i] = doubleArrayOf(points[at], points[at + 1], points[at + 2], points[at + 3])
            stacks.getOrPut(key) { ArrayList() }.add(i)
          }
        }
        routes.add(Route(drawn[i], points, if (s === t) k + 1 else 0, label, lx, ly))
      }
    }

    fun settle(grow: Boolean): Boolean {
      route()
      val blocked = check?.let { list ->
        ArrayList<BoxBounds>(list.size + titles.size).apply {
          for (v in list) add(BlockViewBox(v))
          addAll(titles)
        }
      }
      val base = IdentityHashMap<MutableList<Double>, List<Double>>()
      var grown = false
      for (stack in stacks.values) {
        if (stack.size < 2) continue
        val (s, t) = ends[stack[0]]
        val short = stackLabels(stack, routes, legs, s, t, blocked)
        val firstLeg = legs[stack[0]]!!
        val vertical = firstLeg[0] == firstLeg[2]
        if (grow && short > 0.0 && (vertical || !tight) && widen(parents, s, t, vertical, ceil(short).toInt(), base)) {
          grown = true
        }
      }
      return grown
    }

    fun overlap(): Double {
      var area = 0.0
      for (i in routes.indices) {
        val p = routes[i]
        for (j in i + 1 until routes.size) {
          val q = routes[j]
          val pw = (p.label.width + 8.0) / 2.0
          val qw = (q.label.width + 8.0) / 2.0
          val w = min(p.lx + pw, q.lx + qw) - max(p.lx - pw, q.lx - qw)
          val h = min(p.ly + p.label.height / 2.0, q.ly + q.label.height / 2.0) -
            max(p.ly - p.label.height / 2.0, q.ly - q.label.height / 2.0)
          if (p.label.width > 0.0 && q.label.width > 0.0 && w > 0.0 && h > 0.0) area += w * h
        }
      }
      return area
    }

    var minX = 0.0
    var minY = 0.0
    var maxX = 0.0
    var maxY = 0.0
    fun growBounds(x: Double, y: Double, w: Double, h: Double) {
      if (x - w / 2.0 < minX) minX = x - w / 2.0
      if (x + w / 2.0 > maxX) maxX = x + w / 2.0
      if (y - h / 2.0 < minY) minY = y - h / 2.0
      if (y + h / 2.0 > maxY) maxY = y + h / 2.0
    }

    fun bound(): Double {
      minX = 0.0
      minY = 0.0
      maxX = content.width
      maxY = content.height
      for (i in routes.indices) {
        val r = routes[i]
        if (r.loop > 0) {
          val arc = loopArc(ends[i].first, r.loop)
          growBounds(arc.px, arc.py, 2.0 * arc.r + 2.0, 2.0 * arc.r + 2.0)
        }
        if (r.label.width > 0.0) growBounds(r.lx, r.ly, r.label.width + 8.0, r.label.height)
      }
      return maxX - minX
    }

    if (settle(drawn.size * drawn.size <= OBSTACLE_BUDGET)) {
      val before = overlap()
      val narrow = bound()
      var grown = true
      var round = 0
      while (round < 3 && grown) {
        content = place()
        grown = settle(round < 2)
        round++
      }
      val wide = bound()
      val maxW = options.maxWidth
      val room = if (maxW != null && maxW > 0.0) maxW else Double.POSITIVE_INFINITY
      if (overlap() > before - 1.0 || (wide > narrow && ceil(wide + 2.0 * pad) > room)) {
        for (v in order) {
          v.rowGaps = BlockCell.NO_GAPS
          v.colGaps = BlockCell.NO_GAPS
        }
        content = place()
        settle(false)
      }
    }

    bound()

    val title = titleLabel(model.title, measurer, size, if (tight) titleRoom(options) else 4000.0)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(maxX - minX, title.width)
    val ox = pad - minX + (inner - (maxX - minX)) / 2.0
    val oy = pad + titleHeight - minY
    for (v in order) {
      v.x += ox
      v.y += oy
    }
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(maxY - minY + titleHeight + 2.0 * pad).toInt()

    val clusters = StringBuilder()
    val nodes = StringBuilder()
    val fills = ArrayList<FillRegion>()
    for (i in 1 until order.size) {
      val v = order[i]
      if (v.kind == KIND_SPACE) continue
      val classes = classNames((v.block.classes ?: NO_CLASSES).joinToString(" "))
      val id = escText(v.block.id)
      if (v.kind == KIND_COMPOSITE) {
        val top = v.y - v.h / 2.0
        if (paints(v.style.shape)) {
          fills.add(FillRegion(doubleArrayOf(v.x - v.w / 2.0, top, v.x + v.w / 2.0, top + v.h), v.style.shape))
        }
        clusters.append("<g class=\"pele-cluster$classes\" data-id=\"$id\">")
          .append("<rect x=\"${num(v.x - v.w / 2.0)}\" y=\"${num(top)}\" width=\"${num(v.w)}\" height=\"${num(v.h)}\" fill=\"var(--_a)\"${if (setsFill(v.style.shape)) "" else " fill-opacity=\"0.5\""} stroke=\"var(--_b)\"${rounded(v.style.shape)}/>")
          .append(labelSvg(v.label, v.x, top + (v.head + gap) / 2.0 + 2.0, " class=\"pele-cluster-label\"${inkFill(v.style, "var(--_m)")}${v.style.text}", icons))
          .append("</g>")
        continue
      }
      val arrow = v.kind == KIND_ARROW
      var label = v.label
      if (v.span > 1 && v.label.width > 0.0 && v.label.lines.size > 1 && v.bw > v.nw && (arrow || v.shape !in FIXED)) {
        val textStyle = (if (v.style.bold) TextStyle.BOLD else 0) or (if (v.style.italic) TextStyle.ITALIC else 0)
        val room = v.label.width + (v.bw - v.nw)
        label = layoutLabel(v.block.label, false, measurer, v.label.size, room, textStyle)
      }
      nodes.append("<g class=\"pele-node pele-shape-${if (arrow) "block-arrow" else v.shape}$classes\" data-id=\"$id\" transform=\"translate(${num(v.x)},${num(v.y)})\">")
        .append(
          if (arrow) BlockArrows.drawArrow(v.mask, v.bw, v.bh, SHAPE_ATTRS + v.style.shape)
          else drawShape(v.shape, v.bw, v.bh, SHAPE_ATTRS + v.style.shape, LINE_ATTRS + v.style.line),
        )
        .append(labelSvg(label, v.dx, v.dy, " class=\"pele-label\"${if (arrow || shapeFilled(v.shape)) inkFill(v.style) else ""}${v.style.text}", icons))
        .append("</g>")
    }

    val casings = StringBuilder()
    val edges = StringBuilder()
    val labels = StringBuilder()
    for (i in routes.indices) {
      val r = routes[i]
      val startType = r.edge.arrowTypeStart ?: ""
      val endType = r.edge.arrowTypeEnd ?: ""
      val path: EdgePath
      if (r.loop > 0) {
        path = loopPath(ends[i].first, r.loop, markerTrim(startType), markerTrim(endType))
      } else {
        var k = 0
        while (k < r.points.size) {
          r.points[k] += ox
          r.points[k + 1] += oy
          k += 2
        }
        path = trace(r.points, markerTrim(startType), markerTrim(endType))
      }
      val over = overFills(path.d, doubleArrayOf(path.sx, path.sy, path.ex, path.ey), fills)
      if (over == "") casings.append(edgeCasing(path, startType, endType, "", r.edge.thickness == "thick"))
      val id = escText(r.edge.id)
      val edgeStroke = if (!over.isNullOrEmpty()) " stroke=\"$over\"" else ""
      val markerFill = if (!over.isNullOrEmpty()) over else "var(--_l)"
      edges.append("<g class=\"pele-edge\" data-id=\"$id\"$edgeStroke>")
        .append("<path d=\"${path.d}\"${if (r.edge.thickness == "thick") " stroke-width=\"2.5\"" else ""}${if (r.edge.pattern == "dotted") " stroke-dasharray=\"3 4\"" else ""}/>")
        .append(marker(startType, path.sx, path.sy, path.sdx, path.sdy, markerFill))
        .append(marker(endType, path.ex, path.ey, path.edx, path.edy, markerFill))
        .append("</g>")
      if (r.label.width > 0.0) {
        val lx = r.lx + ox
        val ly = r.ly + oy
        labels.append(edgeLabelSvg(r.edge.id, r.label, lx, ly, "", icons))
      }
    }

    val svg = svgDocument(
      "block",
      width,
      height,
      size,
      options,
      Accessible(model.accTitle, model.accDescr),
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (clusters.isNotEmpty()) "<g class=\"pele-clusters\">$clusters</g>" else "") +
        casingsSvg(casings.toString()) +
        (if (edges.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edges</g>" else "") +
        "<g class=\"pele-nodes\">$nodes</g>" +
        (if (labels.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$edgeSize\">$labels</g>" else ""),
    )

    return Rendered(svg, width, height, mutableListOf())
  }

  private class BlockViewBox(val view: BlockView) : BoxBounds(view.x, view.y, view.bw, view.bh)

  private fun covers(
    x: Double,
    y: Double,
    w: Double,
    h: Double,
    s: BlockView,
    t: BlockView,
    obstacles: List<BoxBounds>?,
  ): Boolean {
    if (obstacles == null) return false
    for (v in obstacles) {
      if (v is BlockViewBox && (v.view === s || v.view === t)) continue
      if (abs(x - v.xBox) < (w + v.bwBox) / 2.0 && abs(y - v.yBox) < (h + v.bhBox) / 2.0) return true
    }
    return false
  }
}
