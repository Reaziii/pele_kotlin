package io.pele.diagrams.er

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth.runsAcross
import io.pele.diagrams.common.FitWidth.turnToFit
import io.pele.diagrams.common.Generics.parseGenericTypes
import io.pele.errors.syntaxError
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout.compoundLayout
import io.pele.layout.CompoundLayout.shiftLayout
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.ClusterSvg.clusterTitleX
import io.pele.svg.ClusterSvg.markCrossings
import io.pele.svg.Crossings
import io.pele.svg.Edges.casing
import io.pele.svg.Edges.casingsSvg
import io.pele.svg.Edges.edgeInk
import io.pele.svg.Edges.edgeLabelSvg
import io.pele.svg.Edges.fillUnder
import io.pele.svg.Edges.hollowOn
import io.pele.svg.Edges.routePath
import io.pele.svg.FillRegion
import io.pele.svg.Ink.ON_DARK
import io.pele.svg.Ink.ON_LIGHT
import io.pele.svg.Ink.ink
import io.pele.svg.Ink.inkFill
import io.pele.svg.Ink.paints
import io.pele.svg.ResolvedStyle
import io.pele.svg.Root.svgDocument
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.SvgBuilder.sharedStyle
import io.pele.svg.SvgBuilder.spanStyle
import io.pele.svg.SvgBuilder.textStyle
import io.pele.svg.Theme.ROUNDED
import io.pele.svg.Theme.classNames
import io.pele.svg.Theme.resolveStyle
import io.pele.svg.Theme.rounded
import io.pele.svg.Theme.setsFill
import io.pele.svg.TitleSvg.titleLabel
import io.pele.text.Entities.decodeEntities
import io.pele.text.Label
import io.pele.text.LabelLayout.hasMath
import io.pele.text.LabelLayout.labelLine
import io.pele.text.LabelLayout.layoutLabel
import io.pele.text.LabelLayout.lineMiddle
import io.pele.text.PeleMetricsMeasurer
import io.pele.text.TextStyle
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.DiagramModel
import io.pele.types.IconResolver
import io.pele.types.LinkInfo
import io.pele.types.MonospacePart
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered
import io.pele.util.Chars.isDigit
import io.pele.util.Chars.isSpace
import io.pele.util.Chars.isWord
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.jsRound
import io.pele.util.JsHelpers.jsRoundLong
import io.pele.util.JsHelpers.matchStickyEnd
import io.pele.util.UrlSanitizer.internalLink
import io.pele.util.UrlSanitizer.relAttr
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal enum class ErCardinality {
  ZERO_OR_ONE,
  ZERO_OR_MORE,
  ONE_OR_MORE,
  ONLY_ONE,
  MD_PARENT,
}

internal enum class ErIdentification {
  NON_IDENTIFYING,
  IDENTIFYING,
}

internal data class ErAttribute(
  val type: String,
  val name: String,
  val keys: List<String>,
  val comment: String,
)

internal class ErParsedAttribute(
  val type: String,
  val name: String,
  var keys: List<String>? = null,
  var comment: String? = null,
)

internal class ErEntity(
  val id: String,
  val label: String,
  var alias: String,
  val attributes: MutableList<ErAttribute> = ArrayList(),
  var cssClasses: String = "default",
  val cssStyles: MutableList<String> = ArrayList(),
)

internal data class ErRelSpec(
  val cardA: ErCardinality,
  val relType: ErIdentification,
  val cardB: ErCardinality,
)

internal data class ErRelationship(
  val entityA: String,
  val roleA: String,
  val entityB: String,
  val relSpec: ErRelSpec,
)

internal class ErClassDef(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)

internal class ErSubgraph(
  val id: String,
  val nodes: List<String>,
  val title: String,
  val classes: MutableList<String> = ArrayList(),
  val cssStyles: MutableList<String> = ArrayList(),
  val dir: String? = null,
  val labelType: String = "markdown",
)

internal sealed interface ErDocItem {
  data class Entity(val name: String) : ErDocItem
  data class Dir(val value: String) : ErDocItem
}

internal class ErDb : DiagramModel {
  override val type = DiagramType.ER
  var direction = "TB"
  val entities = LinkedHashMap<String, ErEntity>()
  val relationships = ArrayList<ErRelationship>()
  val classes = LinkedHashMap<String, ErClassDef>()
  val subgraphs = ArrayList<ErSubgraph>()
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set

  private val subgraphLookup = HashMap<String, ErSubgraph>()
  private val claimed = HashSet<String>()

  private fun labelType(type: String?): String =
    if (type == "markdown" || type == "string" || type == "text") type else "markdown"

  fun addEntity(name: String, alias: String = ""): ErEntity {
    var entity = entities[name]
    if (entity == null) {
      entity = ErEntity(
        id = "entity-$name-${entities.size}",
        label = name,
        alias = alias,
      )
      entities[name] = entity
    } else if (entity.alias.isEmpty() && alias.isNotEmpty()) {
      entity.alias = alias
    }
    return entity
  }

  fun addAttributes(name: String, attributes: List<ErParsedAttribute>) {
    val entity = addEntity(name)
    for (i in attributes.size - 1 downTo 0) {
      val attr = attributes[i]
      entity.attributes.add(
        ErAttribute(
          type = attr.type,
          name = attr.name,
          keys = attr.keys ?: emptyList(),
          comment = attr.comment ?: "",
        ),
      )
    }
  }

  fun addRelationship(entA: String, roleA: String, entB: String, relSpec: ErRelSpec) {
    val entityA = if (subgraphLookup.containsKey(entA)) entA else addEntity(entA).id
    val entityB = if (subgraphLookup.containsKey(entB)) entB else addEntity(entB).id
    relationships.add(ErRelationship(entityA, roleA, entityB, relSpec))
  }

  fun addCssStyles(ids: List<String>, styles: List<String>?) {
    if (styles == null) return
    for (id in ids) {
      entities[id]?.cssStyles?.addAll(styles)
      subgraphLookup[id]?.cssStyles?.addAll(styles)
    }
  }

  fun addClass(ids: List<String>, styles: List<String>?) {
    for (id in ids) {
      var def = classes[id]
      if (def == null) {
        def = ErClassDef(id)
        classes[id] = def
      }
      if (styles == null) continue
      for (style in styles) {
        if (style.contains("color")) def.textStyles.add(style.replace("fill", "bgFill"))
        def.styles.add(style)
      }
    }
  }

  fun setClass(ids: List<String>, classNames: List<String>) {
    for (id in ids) {
      val entity = entities[id]
      if (entity != null) {
        for (name in classNames) entity.cssClasses += " $name"
      }
      val subgraph = subgraphLookup[id]
      if (subgraph != null) {
        subgraph.classes.addAll(classNames)
      }
    }
  }

  fun addSubGraph(idText: String, list: List<ErDocItem>, titleText: String, titleType: String? = null): String {
    val id = idText.trim()
    val seen = HashSet<String>()
    val nodes = ArrayList<String>()
    var dir: String? = null
    for (item in list) {
      if (item is ErDocItem.Dir) {
        dir = item.value
        continue
      }
      val s = (item as ErDocItem.Entity).name
      val trimmed = s.trim()
      if (trimmed.isEmpty() || !seen.add(trimmed)) continue
      if (!claimed.contains(s)) nodes.add(s)
    }
    claimed.addAll(nodes)
    val subgraph = ErSubgraph(
      id = id,
      nodes = nodes,
      title = titleText.trim(),
      dir = dir,
      labelType = labelType(titleType),
    )
    subgraphs.add(subgraph)
    subgraphLookup[id] = subgraph
    return id
  }

  fun setAccTitle(text: String) {
    accTitle = text.replace(RE_LEADING_WS, "")
  }

  fun setAccDescription(text: String) {
    accDescr = text.replace(RE_NL_WS, "\n")
  }

  companion object {
    private val RE_LEADING_WS = Regex("^\\s+")
    private val RE_NL_WS = Regex("\\n\\s+")
  }
}

private object ErTokens {
  const val END = 0
  const val ERROR = 1
  const val ER_DIAGRAM = 2
  const val EOF = 3
  const val NEWLINE = 4
  const val COLON = 5
  const val STYLE_SEPARATOR = 6
  const val BLOCK_START = 7
  const val BLOCK_STOP = 8
  const val SQS = 9
  const val SQE = 10
  const val ACC_TITLE = 11
  const val ACC_TITLE_VALUE = 12
  const val ACC_DESCR = 13
  const val ACC_DESCR_VALUE = 14
  const val ACC_DESCR_MULTILINE_VALUE = 15
  const val END_KW = 16
  const val SUBGRAPH = 17
  const val DIRECTION_TB = 18
  const val DIRECTION_BT = 19
  const val DIRECTION_RL = 20
  const val DIRECTION_LR = 21
  const val CLASSDEF = 22
  const val UNICODE_TEXT = 23
  const val STYLE_TEXT = 24
  const val COMMA = 25
  const val CLASS = 26
  const val STYLE = 27
  const val SEMI = 28
  const val NUM = 29
  const val BRKT = 30
  const val ENTITY_NAME = 31
  const val DECIMAL_NUM = 32
  const val ENTITY_ONE = 33
  const val ATTRIBUTE_WORD = 34
  const val ATTRIBUTE_KEY = 35
  const val COMMENT = 36
  const val ZERO_OR_ONE = 37
  const val ZERO_OR_MORE = 38
  const val ONE_OR_MORE = 39
  const val ONLY_ONE = 40
  const val MD_PARENT = 41
  const val NON_IDENTIFYING = 42
  const val IDENTIFYING = 43
  const val WORD = 44
  const val CHAR = 45

  val NAMES = arrayOf(
    "\$end",
    "INVALID",
    "ER_DIAGRAM",
    "EOF",
    "NEWLINE",
    "COLON",
    "STYLE_SEPARATOR",
    "BLOCK_START",
    "BLOCK_STOP",
    "SQS",
    "SQE",
    "acc_title",
    "acc_title_value",
    "acc_descr",
    "acc_descr_value",
    "acc_descr_multiline_value",
    "END",
    "SUBGRAPH",
    "direction_tb",
    "direction_bt",
    "direction_rl",
    "direction_lr",
    "CLASSDEF",
    "UNICODE_TEXT",
    "STYLE_TEXT",
    "COMMA",
    "CLASS",
    "STYLE",
    "SEMI",
    "NUM",
    "BRKT",
    "ENTITY_NAME",
    "DECIMAL_NUM",
    "ENTITY_ONE",
    "ATTRIBUTE_WORD",
    "ATTRIBUTE_KEY",
    "COMMENT",
    "ZERO_OR_ONE",
    "ZERO_OR_MORE",
    "ONE_OR_MORE",
    "ONLY_ONE",
    "MD_PARENT",
    "NON_IDENTIFYING",
    "IDENTIFYING",
    "WORD",
    "CHAR",
  )
}

private object ErLexer {
  private const val S_INITIAL = 0
  private const val S_BLOCK = 1
  private const val S_BLOCK_BQ = 2
  private const val S_ACC_TITLE = 3
  private const val S_ACC_DESCR = 4
  private const val S_ACC_DESCR_MULTILINE = 5
  private const val S_STYLE = 6

  private const val TEXT = 1
  private const val STYLE_TEXT = 2
  private const val ATTR_START = 4
  private const val ATTR_REST = 8

  private val CHAR_CLASS = IntArray(128).apply {
    for (c in 0 until 128) {
      val word = c in 48..57 || c in 65..90 || c in 97..122 || c == 95
      val letter = word && (c < 48 || c > 57)
      if (word) this[c] = this[c] or (TEXT or STYLE_TEXT or ATTR_REST)
      if (letter) this[c] = this[c] or ATTR_START
    }
    for (ch in "-*") this[ch.code] = this[ch.code] or (TEXT or STYLE_TEXT or ATTR_REST)
    this[46] = this[46] or (TEXT or ATTR_REST)
    this[42] = this[42] or ATTR_START
    for (ch in "[](),") this[ch.code] = this[ch.code] or ATTR_REST
  }

  private const val JS_WS = "[ \\t\\n\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"
  private val RE_ACC_TITLE = Pattern.compile("accTitle$JS_WS*:$JS_WS*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR = Pattern.compile("accDescr$JS_WS*:$JS_WS*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR_ML = Pattern.compile("accDescr$JS_WS*\\{$JS_WS*", Pattern.CASE_INSENSITIVE)
  private val RE_DIRECTION = arrayOf(
    Pattern.compile(".*direction$JS_WS+TB[^\\n]*", Pattern.CASE_INSENSITIVE),
    Pattern.compile(".*direction$JS_WS+BT[^\\n]*", Pattern.CASE_INSENSITIVE),
    Pattern.compile(".*direction$JS_WS+RL[^\\n]*", Pattern.CASE_INSENSITIVE),
    Pattern.compile(".*direction$JS_WS+LR[^\\n]*", Pattern.CASE_INSENSITIVE),
  )
  private val RE_DIR_WORD = Pattern.compile("direction", Pattern.CASE_INSENSITIVE)
  private val RE_LINE_END = Pattern.compile("[\\n\\r\\u2028\\u2029]")

  private fun isAttr(c: Int, kind: Int): Boolean {
    if (c < 0) return false
    return if (c < 128) (CHAR_CLASS[c] and kind) != 0 else c >= 0xc0 || c == 0xb5
  }

  class TokenStream(
    val types: IntArray,
    val texts: Array<String>,
    val starts: IntArray,
  )

  fun tokenize(src: String): TokenStream {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    var state = S_INITIAL
    var p = 0
    var dirNext = -2
    var dirFailed = 0
    var lineEnd = -1
    var tildeNext = -2
    var tildeLine = -1
    var tildeLast = -1
    var wsNext = -1

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun kw(word: String): Boolean {
      for (i in word.indices) {
        val k = word[i].code
        val c = charCodeAt(src, p + i)
        if (c != k && (k < 97 || k > 122 || c < 0 || (c or 32) != k)) return false
      }
      return true
    }

    fun kwb(word: String): Boolean = kw(word) && !isWord(charCodeAt(src, p + word.length))

    fun lower(q: Int): Int {
      val c = charCodeAt(src, q)
      return if (c in 65..90) c + 32 else c
    }

    fun nextLineEnd(q: Int): Int {
      val m = RE_LINE_END.matcher(src)
      return if (m.find(q)) m.start() else n
    }

    fun digits(qStart: Int): Int {
      var q = qStart
      while (isDigit(charCodeAt(src, q))) q++
      return q
    }

    fun direction(): Boolean {
      if (dirNext == -1) return false
      if (dirNext < p) {
        val m = RE_DIR_WORD.matcher(src)
        dirNext = if (m.find(p)) m.start() else -1
        if (dirNext == -1) return false
      }
      if (p < dirFailed) return false
      if (lineEnd < p) lineEnd = nextLineEnd(p)
      if (dirNext >= lineEnd) return false
      for (i in 0 until 4) {
        val e = matchStickyEnd(RE_DIRECTION[i], src, p)
        if (e >= 0) {
          emit(ErTokens.DIRECTION_TB + i, p, e)
          return true
        }
      }
      dirFailed = lineEnd
      return false
    }

    fun quoted() {
      val e = src.indexOf('"', p + 1)
      if (e == -1) {
        emit(ErTokens.CHAR, p, p + 1)
        return
      }
      var name = e > p + 1
      var q = p + 1
      while (name && q < e) {
        val c = charCodeAt(src, q)
        if (c == 37 || c == 92 || c == 13 || c == 10 || c == 11 || c == 8) name = false
        q++
      }
      emit(if (name) ErTokens.ENTITY_NAME else ErTokens.WORD, p, e + 1)
    }

    fun number(c: Int) {
      val d = charCodeAt(src, p + 1)
      if (d == 43 && (c == 49 || c == 48)) {
        emit(if (c == 49) ErTokens.ONE_OR_MORE else ErTokens.ZERO_OR_MORE, p, p + 2)
        return
      }
      val q = digits(p + 1)
      if (charCodeAt(src, q) == 46 && isDigit(charCodeAt(src, q + 1))) {
        emit(ErTokens.DECIMAL_NUM, p, digits(q + 2))
        return
      }
      if (c == 49) {
        if (isSpace(d)) {
          var r = p + 2
          while (isSpace(charCodeAt(src, r))) r++
          val f = charCodeAt(src, r)
          if (isWord(f) || f == 34 || f == 39) {
            emit(ErTokens.ONLY_ONE, p, p + 1)
            return
          }
        } else if (d == 45 || d == 46) {
          val f = charCodeAt(src, p + 2)
          if (f == 45 || f == 46) {
            emit(ErTokens.ONLY_ONE, p, p + 1)
            return
          }
        }
        if (!isWord(d)) {
          emit(ErTokens.ENTITY_ONE, p, p + 1)
          return
        }
      }
      emit(ErTokens.NUM, p, q)
    }

    fun keyword(lc: Int): Boolean {
      val d = charCodeAt(src, p + 1)
      when (lc) {
        101 -> {
          if (kwb("erdiagram")) emit(ErTokens.ER_DIAGRAM, p, p + 9)
          else if (kwb("end")) {
            var e = p + 3
            while (isSpace(charCodeAt(src, e))) e++
            emit(ErTokens.END_KW, p, e)
          } else return false
          return true
        }
        115 -> {
          if (kwb("style")) {
            state = S_STYLE
            emit(ErTokens.STYLE, p, p + 5)
          } else if (kwb("subgraph")) {
            emit(ErTokens.SUBGRAPH, p, p + 8)
          } else return false
          return true
        }
        99 -> {
          if (kwb("classdef")) {
            state = S_STYLE
            emit(ErTokens.CLASSDEF, p, p + 8)
          } else if (kwb("class")) {
            emit(ErTokens.CLASS, p, p + 5)
          } else return false
          return true
        }
        111 -> {
          if (kwb("one or zero")) emit(ErTokens.ZERO_OR_ONE, p, p + 11)
          else if (kwb("one or more") || kwb("one or many")) emit(ErTokens.ONE_OR_MORE, p, p + 11)
          else if (kwb("one")) emit(ErTokens.ONLY_ONE, p, p + 3)
          else if (kwb("only one")) emit(ErTokens.ONLY_ONE, p, p + 8)
          else if (d == 124) emit(ErTokens.ZERO_OR_ONE, p, p + 2)
          else if (d == 123) emit(ErTokens.ZERO_OR_MORE, p, p + 2)
          else if (kwb("optionally to")) emit(ErTokens.NON_IDENTIFYING, p, p + 13)
          else return false
          return true
        }
        122 -> {
          if (kwb("zero or one")) emit(ErTokens.ZERO_OR_ONE, p, p + 11)
          else if (kwb("zero or more") || kwb("zero or many")) emit(ErTokens.ZERO_OR_MORE, p, p + 12)
          else return false
          return true
        }
        109 -> {
          if (kw("many(0)")) emit(ErTokens.ZERO_OR_MORE, p, p + 7)
          else if (kw("many(1)")) emit(ErTokens.ONE_OR_MORE, p, p + 7)
          else if (kwb("many")) emit(ErTokens.ZERO_OR_MORE, p, p + 4)
          else return false
          return true
        }
        116 -> {
          if (!kwb("to")) return false
          emit(ErTokens.IDENTIFYING, p, p + 2)
          return true
        }
        117 -> {
          if (d != 46 && d != 45 && d != 124) return false
          emit(ErTokens.MD_PARENT, p, p + 1)
          return true
        }
        124 -> {
          if (lower(p + 1) == 111 && !isWord(charCodeAt(src, p + 2))) emit(ErTokens.ZERO_OR_ONE, p, p + 2)
          else if (d == 124) emit(ErTokens.ONLY_ONE, p, p + 2)
          else if (d == 123) emit(ErTokens.ONE_OR_MORE, p, p + 2)
          else return false
          return true
        }
        125 -> {
          if (lower(p + 1) == 111 && !isWord(charCodeAt(src, p + 2))) emit(ErTokens.ZERO_OR_MORE, p, p + 2)
          else if (d == 124) emit(ErTokens.ONE_OR_MORE, p, p + 2)
          else return false
          return true
        }
        46 -> {
          if (d != 46 && d != 45) return false
          emit(ErTokens.NON_IDENTIFYING, p, p + 2)
          return true
        }
        45 -> {
          if (d == 45) emit(ErTokens.IDENTIFYING, p, p + 2)
          else if (d == 46) emit(ErTokens.NON_IDENTIFYING, p, p + 2)
          else return false
          return true
        }
      }
      return false
    }

    fun initial(c: Int) {
      var e: Int
      if ((c == 97 || c == 65) && kw("acc")) {
        e = matchStickyEnd(RE_ACC_TITLE, src, p)
        if (e >= 0) {
          state = S_ACC_TITLE
          emit(ErTokens.ACC_TITLE, p, e)
          return
        }
        e = matchStickyEnd(RE_ACC_DESCR, src, p)
        if (e >= 0) {
          state = S_ACC_DESCR
          emit(ErTokens.ACC_DESCR, p, e)
          return
        }
        e = matchStickyEnd(RE_ACC_DESCR_ML, src, p)
        if (e >= 0) {
          state = S_ACC_DESCR_MULTILINE
          p = e
          return
        }
      }
      if (direction()) return
      when (c) {
        32, 9, 13 -> {
          e = p + 1
          var d = charCodeAt(src, e)
          while (d == 32 || d == 9 || d == 13) {
            e++
            d = charCodeAt(src, e)
          }
          p = e
          return
        }
        10 -> {
          e = p + 1
          while (charCodeAt(src, e) == 10) e++
          emit(ErTokens.NEWLINE, p, e)
          return
        }
        34 -> {
          quoted()
          return
        }
        123 -> {
          state = S_BLOCK
          emit(ErTokens.BLOCK_START, p, p + 1)
          return
        }
        35 -> {
          emit(ErTokens.BRKT, p, p + 1)
          return
        }
        44 -> {
          emit(ErTokens.COMMA, p, p + 1)
          return
        }
        58 -> {
          if (charCodeAt(src, p + 1) == 58 && charCodeAt(src, p + 2) == 58) emit(ErTokens.STYLE_SEPARATOR, p, p + 3)
          else emit(ErTokens.COLON, p, p + 1)
          return
        }
        91 -> {
          emit(ErTokens.SQS, p, p + 1)
          return
        }
        93 -> {
          emit(ErTokens.SQE, p, p + 1)
          return
        }
      }
      if (isDigit(c)) {
        number(c)
        return
      }
      if (keyword(if (c in 65..90) c + 32 else c)) return
      if (c >= 128 || (CHAR_CLASS[c] and TEXT) != 0) {
        e = p + 1
        var d = charCodeAt(src, e)
        while (d >= 0 && (d >= 128 || (CHAR_CLASS[d] and TEXT) != 0)) {
          e++
          d = charCodeAt(src, e)
        }
        emit(ErTokens.UNICODE_TEXT, p, e)
        return
      }
      emit(ErTokens.CHAR, p, p + 1)
    }

    fun generic(): Boolean {
      if (tildeNext == -1) return false
      if (tildeNext < p) {
        tildeNext = src.indexOf('~', p)
        if (tildeNext == -1) return false
      }
      if (wsNext < p) {
        var q = p
        while (q < n && !isSpace(charCodeAt(src, q))) q++
        wsNext = q
      }
      if (tildeNext >= wsNext) return false
      if (tildeLine < p) {
        tildeLine = nextLineEnd(p)
        tildeLast = if (tildeLine > 0) src.lastIndexOf('~', tildeLine - 1) else -1
      }
      if (tildeLast <= tildeNext) return false
      var e = tildeLast + 1
      while (e < n && !isSpace(charCodeAt(src, e))) e++
      emit(ErTokens.ATTRIBUTE_WORD, p, e)
      return true
    }

    fun block(c: Int) {
      if (isSpace(c)) {
        p++
        while (isSpace(charCodeAt(src, p))) p++
        return
      }
      val lc = c or 32
      if ((lc == 112 || lc == 102 || lc == 117) && (charCodeAt(src, p + 1).let { it >= 0 && (it or 32) == 107 }) && !isWord(charCodeAt(src, p + 2))) {
        emit(ErTokens.ATTRIBUTE_KEY, p, p + 2)
        return
      }
      if (generic()) return
      if (isAttr(c, ATTR_START)) {
        var e = p + 1
        while (e < n && isAttr(charCodeAt(src, e), ATTR_REST)) e++
        emit(ErTokens.ATTRIBUTE_WORD, p, e)
        return
      }
      if (c == 96) {
        state = S_BLOCK_BQ
        p++
        return
      }
      if (c == 34) {
        val e = src.indexOf('"', p + 1)
        if (e != -1) {
          emit(ErTokens.COMMENT, p, e + 1)
          return
        }
      } else if (c == 125) {
        state = S_INITIAL
        emit(ErTokens.BLOCK_STOP, p, p + 1)
        return
      }
      emit(ErTokens.CHAR, p, p + 1)
    }

    while (p < n) {
      val c = charCodeAt(src, p)
      when (state) {
        S_INITIAL -> initial(c)
        S_BLOCK -> block(c)
        S_BLOCK_BQ -> {
          if (c == 96) {
            state = S_BLOCK
            p++
          } else {
            val e = src.indexOf('`', p)
            emit(ErTokens.ATTRIBUTE_WORD, p, if (e == -1) n else e)
          }
        }
        S_ACC_TITLE, S_ACC_DESCR -> {
          val e = src.indexOf('\n', p)
          emit(
            if (state == S_ACC_TITLE) ErTokens.ACC_TITLE_VALUE else ErTokens.ACC_DESCR_VALUE,
            p,
            if (e == -1) n else e,
          )
          state = S_INITIAL
        }
        S_ACC_DESCR_MULTILINE -> {
          if (c == 125) {
            state = S_INITIAL
            p++
          } else {
            val e = src.indexOf('}', p)
            emit(ErTokens.ACC_DESCR_MULTILINE_VALUE, p, if (e == -1) n else e)
          }
        }
        S_STYLE -> {
          if (c == 10) {
            var e = p + 1
            while (charCodeAt(src, e) == 10) e++
            state = S_INITIAL
            emit(ErTokens.NEWLINE, p, e)
          } else if (isSpace(c)) {
            p++
            while (isSpace(charCodeAt(src, p))) p++
          } else if (c == 58) emit(ErTokens.COLON, p, p + 1)
          else if (c == 44) emit(ErTokens.COMMA, p, p + 1)
          else if (c == 35) emit(ErTokens.BRKT, p, p + 1)
          else if (c == 59) emit(ErTokens.SEMI, p, p + 1)
          else if (c >= 128 || (CHAR_CLASS[c] and STYLE_TEXT) != 0) {
            var e = p + 1
            var d = charCodeAt(src, e)
            while (d >= 0 && (d >= 128 || (CHAR_CLASS[d] and STYLE_TEXT) != 0)) {
              e++
              d = charCodeAt(src, e)
            }
            emit(ErTokens.STYLE_TEXT, p, e)
          } else {
            types.add(ErTokens.ERROR)
            texts.add("")
            starts.add(p)
            return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
          }
        }
      }
    }

    val last = when (state) {
      S_INITIAL -> ErTokens.EOF
      S_ACC_TITLE -> ErTokens.ACC_TITLE_VALUE
      S_ACC_DESCR -> ErTokens.ACC_DESCR_VALUE
      S_ACC_DESCR_MULTILINE -> ErTokens.ACC_DESCR_MULTILINE_VALUE
      else -> -1
    }
    if (last != -1) {
      types.add(last)
      texts.add("")
      starts.add(n)
    }
    types.add(ErTokens.END)
    texts.add("")
    starts.add(n)
    return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}

private object ErParser {
  private val CARDINALITY = mapOf(
    ErTokens.ZERO_OR_ONE to ErCardinality.ZERO_OR_ONE,
    ErTokens.ZERO_OR_MORE to ErCardinality.ZERO_OR_MORE,
    ErTokens.ONE_OR_MORE to ErCardinality.ONE_OR_MORE,
    ErTokens.ONLY_ONE to ErCardinality.ONLY_ONE,
    ErTokens.MD_PARENT to ErCardinality.MD_PARENT,
  )
  private val DIRECTIONS = arrayOf("TB", "BT", "RL", "LR")
  private const val NAME = "'UNICODE_TEXT', 'NUM', 'ENTITY_NAME', 'DECIMAL_NUM', 'ENTITY_ONE'"
  private const val CARDS = "'ZERO_OR_ONE', 'ZERO_OR_MORE', 'ONE_OR_MORE', 'ONLY_ONE', 'MD_PARENT'"
  private const val LINE =
    "'EOF', 'NEWLINE', 'title', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'SUBGRAPH', 'direction_tb', " +
      "'direction_bt', 'direction_rl', 'direction_lr', 'CLASSDEF', 'CLASS', 'STYLE', " +
      NAME

  private class Frame(val id: String, val title: String, val list: MutableList<ErDocItem> = ArrayList())

  fun parse(src: String, db: ErDb) {
    val tokens = ErLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == ErTokens.ERROR) throw syntaxError("er", src, starts[i], "", true)
      val got = if (t == ErTokens.CHAR) texts[i] else ErTokens.NAMES[t]
      throw syntaxError("er", src, starts[i], "Expecting $expected, got '$got'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${ErTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun separator() {
      val t = types[i]
      if (t != ErTokens.NEWLINE && t != ErTokens.SEMI && t != ErTokens.EOF) fail("'EOF', 'NEWLINE', 'SEMI'")
      i++
    }

    fun isName(t: Int): Boolean =
      t == ErTokens.UNICODE_TEXT || t == ErTokens.ENTITY_NAME || t == ErTokens.NUM || t == ErTokens.DECIMAL_NUM || t == ErTokens.ENTITY_ONE

    fun entityName(): String {
      val t = types[i]
      if (!isName(t)) fail(NAME)
      val text = texts[i++]
      return if (t == ErTokens.ENTITY_NAME) text.substring(1, text.length - 1) else text
    }

    fun idList(): List<String> {
      val ids = ArrayList<String>()
      while (true) {
        val t = types[i]
        if (t != ErTokens.UNICODE_TEXT && t != ErTokens.STYLE_TEXT) fail("'UNICODE_TEXT', 'STYLE_TEXT'")
        ids.add(texts[i++])
        if (types[i] != ErTokens.COMMA) return ids
        i++
      }
    }

    fun isStyleComponent(t: Int): Boolean =
      t == ErTokens.STYLE_TEXT || t == ErTokens.NUM || t == ErTokens.COLON || t == ErTokens.BRKT

    fun stylesOpt(): List<String> {
      val styles = ArrayList<String>()
      while (true) {
        if (!isStyleComponent(types[i])) fail("'STYLE_TEXT', 'COLON', 'NUM', 'BRKT'")
        val sb = StringBuilder(texts[i++])
        while (isStyleComponent(types[i])) sb.append(texts[i++])
        styles.add(sb.toString())
        if (types[i] != ErTokens.COMMA) return styles
        i++
      }
    }

    fun relSpec(): ErRelSpec {
      val cardB = CARDINALITY.getValue(types[i++])
      val r = types[i]
      if (r != ErTokens.IDENTIFYING && r != ErTokens.NON_IDENTIFYING) fail("'NON_IDENTIFYING', 'IDENTIFYING'")
      val relType = if (r == ErTokens.IDENTIFYING) ErIdentification.IDENTIFYING else ErIdentification.NON_IDENTIFYING
      i++
      val cardA = CARDINALITY[types[i]] ?: fail(CARDS)
      i++
      return ErRelSpec(cardA, relType, cardB)
    }

    fun role(): String {
      val t = types[i]
      if (t != ErTokens.WORD && t != ErTokens.ENTITY_NAME && t != ErTokens.UNICODE_TEXT) {
        fail("'UNICODE_TEXT', 'ENTITY_NAME', 'WORD'")
      }
      val text = texts[i++]
      return if (t == ErTokens.UNICODE_TEXT) text else text.substring(1, text.length - 1)
    }

    fun isChar(ch: String): Boolean = types[i] == ErTokens.CHAR && texts[i] == ch

    fun attributes(): List<ErParsedAttribute> {
      val list = ArrayList<ErParsedAttribute>()
      do {
        var type = expect(ErTokens.ATTRIBUTE_WORD)
        if (isChar("?")) type += texts[i++]
        if (types[i] != ErTokens.ATTRIBUTE_WORD) {
          fail(if (type.endsWith("?")) "'ATTRIBUTE_WORD'" else "'ATTRIBUTE_WORD', '?'")
        }
        val attribute = ErParsedAttribute(type, texts[i++])
        if (types[i] == ErTokens.ATTRIBUTE_KEY) {
          val keys = ArrayList<String>()
          keys.add(texts[i++])
          while (isChar(",")) {
            i++
            keys.add(expect(ErTokens.ATTRIBUTE_KEY))
          }
          attribute.keys = keys
        }
        if (types[i] == ErTokens.COMMENT) {
          val rawComment = texts[i++]
          attribute.comment = rawComment.substring(1, rawComment.length - 1)
        }
        list.add(attribute)
      } while (types[i] != ErTokens.BLOCK_STOP)
      list.reverse()
      return list
    }

    fun block(): List<ErParsedAttribute>? {
      if (types[i] != ErTokens.BLOCK_START) return null
      i++
      if (types[i] == ErTokens.BLOCK_STOP) {
        i++
        return null
      }
      val list = attributes()
      i++
      return list
    }

    fun entityStatement(): List<String> {
      val a = entityName()
      var t = types[i]
      if (t == ErTokens.SQS) {
        i++
        val alias = entityName()
        expect(ErTokens.SQE)
        var classes: List<String>? = null
        if (types[i] == ErTokens.STYLE_SEPARATOR) {
          i++
          classes = idList()
        }
        val attrs = block()
        db.addEntity(a, alias)
        if (attrs != null) db.addAttributes(a, attrs)
        if (classes != null) db.setClass(listOf(a), classes)
        return listOf(a)
      }
      var classes: List<String>? = null
      if (t == ErTokens.STYLE_SEPARATOR) {
        i++
        classes = idList()
        t = types[i]
      }
      if (CARDINALITY.containsKey(t)) {
        val spec = relSpec()
        val b = entityName()
        var classesB: List<String>? = null
        if (types[i] == ErTokens.STYLE_SEPARATOR) {
          i++
          classesB = idList()
        }
        expect(ErTokens.COLON)
        val label = role()
        db.addEntity(a)
        db.addEntity(b)
        db.addRelationship(a, label, b, spec)
        if (classes != null) db.setClass(listOf(a), classes)
        if (classesB != null) db.setClass(listOf(b), classesB)
        return listOf(a, b)
      }
      val attrs = block()
      db.addEntity(a)
      if (attrs != null) db.addAttributes(a, attrs)
      if (classes != null) db.setClass(listOf(a), classes)
      return listOf(a)
    }

    expect(ErTokens.ER_DIAGRAM)
    val frames = ArrayList<Frame>()
    var frame = Frame("", "")
    frames.add(frame)
    var nested = false

    while (true) {
      when (val t = types[i]) {
        ErTokens.NEWLINE -> i++
        ErTokens.EOF -> {
          i++
          if (nested) fail("'END', $LINE")
          return
        }
        ErTokens.END_KW -> {
          if (!nested) fail(LINE)
          i++
          val id = db.addSubGraph(frame.id, frame.list, frame.title)
          frames.removeAt(frames.size - 1)
          frame = frames[frames.size - 1]
          nested = frames.size > 1
          if (nested) frame.list.add(ErDocItem.Entity(id))
        }
        ErTokens.SUBGRAPH -> {
          i++
          val id = entityName()
          var title = id
          if (types[i] == ErTokens.SQS) {
            i++
            title = entityName()
            while (isName(types[i])) title += " " + entityName()
            expect(ErTokens.SQE)
          }
          separator()
          frame = Frame(id, title)
          frames.add(frame)
          nested = true
        }
        ErTokens.ACC_TITLE -> {
          i++
          val value = expect(ErTokens.ACC_TITLE_VALUE).trim()
          db.setAccTitle(value)
          if (nested) frame.list.add(ErDocItem.Entity(value))
        }
        ErTokens.ACC_DESCR -> {
          i++
          val value = expect(ErTokens.ACC_DESCR_VALUE).trim()
          db.setAccDescription(value)
          if (nested) frame.list.add(ErDocItem.Entity(value))
        }
        ErTokens.ACC_DESCR_MULTILINE_VALUE -> {
          val value = texts[i++].trim()
          db.setAccDescription(value)
          if (nested) frame.list.add(ErDocItem.Entity(value))
        }
        ErTokens.DIRECTION_TB, ErTokens.DIRECTION_BT, ErTokens.DIRECTION_RL, ErTokens.DIRECTION_LR -> {
          i++
          val value = DIRECTIONS[t - ErTokens.DIRECTION_TB]
          if (nested) frame.list.add(ErDocItem.Dir(value)) else db.direction = value
        }
        ErTokens.CLASSDEF -> {
          val keyword = texts[i++]
          val ids = idList()
          val styles = stylesOpt()
          separator()
          db.addClass(ids, styles)
          if (nested) frame.list.add(ErDocItem.Entity(keyword))
        }
        ErTokens.CLASS -> {
          val keyword = texts[i++]
          val ids = idList()
          db.setClass(ids, idList())
          if (nested) frame.list.add(ErDocItem.Entity(keyword))
        }
        ErTokens.STYLE -> {
          val keyword = texts[i++]
          val ids = idList()
          val styles = stylesOpt()
          separator()
          db.addCssStyles(ids, styles)
          if (nested) frame.list.add(ErDocItem.Entity(keyword))
        }
        else -> {
          if (!isName(t)) fail(if (nested) "'END', $LINE" else LINE)
          val names = entityStatement()
          if (nested) {
            for (name in names) frame.list.add(ErDocItem.Entity(name))
          }
        }
      }
    }
  }
}

private class ErGraphNode(
  val id: String,
  val label: String,
  val alias: String,
  val attributes: List<ErAttribute>,
  val isGroup: Boolean,
  val parentId: String?,
  val cssStyles: List<String>,
  val cssCompiledStyles: List<String>,
  val cssClasses: String,
  val dir: String?,
  val labelType: String,
)

private class ErGraphEdge(
  val id: String,
  val start: String,
  val end: String,
  val label: String,
  val arrowTypeStart: String,
  val arrowTypeEnd: String,
  val dashed: Boolean,
)

private fun buildErGraph(model: ErDb): Pair<List<ErGraphNode>, List<ErGraphEdge>> {
  val nodes = ArrayList<ErGraphNode>()
  val edges = ArrayList<ErGraphEdge>()
  val subgraphs = model.subgraphs

  fun compiled(classNames: List<String>): List<String> {
    val out = ArrayList<String>()
    for (name in classNames) {
      val def = model.classes[name] ?: continue
      for (style in def.styles) out.add(style.trim())
      for (style in def.textStyles) out.add(style.trim())
    }
    return out
  }

  val parentOf = HashMap<String, String>()
  val subgraphIds = HashSet<String>()
  for (i in subgraphs.size - 1 downTo 0) {
    val subgraph = subgraphs[i]
    subgraphIds.add(subgraph.id)
    for (id in subgraph.nodes) parentOf[id] = subgraph.id
  }

  for (i in subgraphs.size - 1 downTo 0) {
    val subgraph = subgraphs[i]
    nodes.add(
      ErGraphNode(
        id = subgraph.id,
        label = subgraph.title,
        alias = "",
        attributes = emptyList(),
        isGroup = true,
        parentId = parentOf[subgraph.id],
        cssStyles = subgraph.cssStyles,
        cssCompiledStyles = compiled(subgraph.classes),
        cssClasses = subgraph.classes.joinToString(" "),
        dir = subgraph.dir,
        labelType = subgraph.labelType,
      ),
    )
  }

  val moved = HashMap<String, String>()
  for ((name, entity) in model.entities) {
    if (subgraphIds.contains(name)) {
      moved[entity.id] = name
      continue
    }
    nodes.add(
      ErGraphNode(
        id = entity.id,
        label = entity.label,
        alias = entity.alias,
        attributes = entity.attributes,
        isGroup = false,
        parentId = parentOf[name],
        cssStyles = entity.cssStyles,
        cssCompiledStyles = compiled(entity.cssClasses.split(' ')),
        cssClasses = entity.cssClasses,
        dir = null,
        labelType = "markdown",
      ),
    )
  }

  model.relationships.forEachIndexed { index, relationship ->
    edges.add(
      ErGraphEdge(
        id = "id_${relationship.entityA}_${relationship.entityB}_$index",
        start = moved[relationship.entityA] ?: relationship.entityA,
        end = moved[relationship.entityB] ?: relationship.entityB,
        label = relationship.roleA,
        arrowTypeStart = relationship.relSpec.cardB.name.lowercase(),
        arrowTypeEnd = relationship.relSpec.cardA.name.lowercase(),
        dashed = relationship.relSpec.relType != ErIdentification.IDENTIFYING,
      ),
    )
  }
  return Pair(nodes, edges)
}

internal object ErDiagram : Diagram<ErDb> {
  override val type = DiagramType.ER
  override val math = true

  private const val MARKER_LENGTH = 18.0
  private const val BAR = 5.0
  private const val FOOT = 6.0
  private const val FOOT_LENGTH = 10.0
  private const val RING = 3.5

  private const val NODE_SEP = 48.0
  private const val EDGE_SEP = 20.0
  private const val RANK_SEP = 64.0
  private const val GROUP_PAD = 20.0
  private const val LOOP = 28.0
  private const val LOOP_BAND = 38.0
  private const val MIN_WIDTH = 96.0
  private const val BOX_PAD_X = 18.0
  private const val BOX_PAD_Y = 12.0
  private const val HEAD_PAD_Y = 9.0
  private const val CELL_PAD_X = 12.0
  private const val CELL_GAP = 16.0
  private const val ROW_PAD = 9.0
  private const val COMMENT_WRAP = 260.0
  private const val NO_WRAP = 1e6
  private const val PORT_GAP = 18.0
  private const val PORT_MARGIN = 14.0
  private const val BOX_ATTRS = " fill=\"var(--_s)\" stroke=\"var(--_b)\""

  private val RE_FONT_FAMILY = Pattern.compile("[\";]font-family:")
  private val RE_DEFAULT_PREFIX = Pattern.compile("^default\\s?")
  private val RE_INTERNAL_LINK_CLASS = Pattern.compile(" internal-link(?: |$)")

  private class Row(val cells: Array<Label>, val h: Double)

  private class Loop(val label: Label, var band: Double = 0.0, var at: Double = 0.0)

  private class NodeView(
    val node: ErGraphNode,
    val style: ResolvedStyle,
    val label: Label,
    var w: Double = 0.0,
    var h: Double = 0.0,
    var headH: Double = 0.0,
    val rows: MutableList<Row> = ArrayList(),
    val cols: MutableList<Double> = ArrayList(),
    val rowSize: Int,
    val keySize: Int,
    val mono: Int,
    val below: Boolean,
  )

  private class End(val route: MutableList<Double>, val at: Int, val toward: Double)

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): ErDb {
    val db = ErDb()
    if (title != null) db.title = title
    ErParser.parse(source, db)
    return db
  }

  override fun render(model: ErDb, config: Config, options: RenderOptions): Rendered {
    return if (!runsAcross(model.direction)) {
      draw(model, config, options, false)
    } else {
      turnToFit(options) { down -> draw(model, config, options, down) }
    }
  }

  private fun erMarker(type: String, x: Double, y: Double, dx: Double, dy: Double): String {
    fun at(back: Double, side: Double): String =
      "${num(x - dx * back - dy * side)},${num(y - dy * back + dx * side)}"
    fun bar(back: Double): String = "M${at(back, -BAR)}L${at(back, BAR)}"
    val foot = "M${at(0.0, -FOOT)}L${at(FOOT_LENGTH, 0.0)}L${at(0.0, FOOT)}"
    fun ring(back: Double): String =
      "<circle class=\"pele-marker\" cx=\"${num(x - dx * back)}\" cy=\"${num(y - dy * back)}\" r=\"3.5\" fill=\"var(--_bg)\"/>"
    fun path(d: String): String = "<path class=\"pele-marker\" d=\"$d\"/>"
    return when (type) {
      "only_one" -> path(bar(6.0) + bar(10.0))
      "zero_or_one" -> path(bar(6.0)) + ring(13.5)
      "one_or_more" -> path(foot + bar(FOOT_LENGTH + 3.5))
      "zero_or_more" -> path(foot) + ring(FOOT_LENGTH + RING + 0.5)
      "md_parent" -> "<path class=\"pele-marker\" d=\"M${at(0.0, 0.0)}L${at(6.0, 4.0)}L${at(12.0, 0.0)}L${at(6.0, -4.0)}Z\" fill=\"var(--_bg)\"/>"
      else -> ""
    }
  }

  private fun numberOption(config: Config, key: String, fallback: Double): Double {
    val section = config["er"] as? Map<*, *> ?: return fallback
    val value = section[key] as? Number ?: return fallback
    val d = value.toDouble()
    return if (d > 0.0) min(d, 2000.0) else fallback
  }

  private fun cellText(raw: String): String {
    val converted = parseGenericTypes(raw)
    return if (converted == raw) raw else converted.replace("<", "&lt;").replace(">", "&gt;")
  }

  private fun textLeft(
    label: Label,
    x: Double,
    yIn: Double,
    attrs: String,
    icons: IconResolver?,
    mono: Int = 0,
  ): String {
    var y = yIn
    val lines = label.lines
    if (lines.isEmpty()) return ""
    val only = if (lines.size == 1 && lines[0].size == 1) lines[0][0] else null
    if (only != null && only.icon == null && only.math == null && only.style == mono && !(mono != 0 && only.text.contains("  "))) {
      return "<text${textStyle(attrs, mono)} x=\"${num(x)}\" y=\"${num(y)}\">${esc(only.text)}</text>"
    }
    val shared = sharedStyle(label)
    val shift = label.size * 0.35
    val top = y - shift - label.lineHeight / 2.0
    val body = StringBuilder()
    val extra = StringBuilder()
    for (i in lines.indices) {
      val line = lines[i]
      val middle = top + lineMiddle(label, i)
      if (hasMath(line)) {
        extra.append(labelSvg(labelLine(label, i), x + label.widths[i] / 2.0, middle, attrs, icons))
        continue
      }
      y = middle + shift
      val hasIcon = line.any { it.icon != null }
      var sx = x
      var placed = false
      for (span in line) {
        if (span.icon != null) {
          val side = label.size * 1.1
          extra.append(
            "<svg class=\"pele-icon\" data-icon=\"${escText(span.icon)}\" x=\"${num(sx)}\" y=\"${num(y - label.size * 0.35 - side / 2.0)}\" width=\"${num(side)}\" height=\"${num(side)}\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">${icons?.resolve(span.icon) ?: ""}</svg>",
          )
        } else if (span.text.isNotEmpty()) {
          val pos = if (hasIcon || !placed) " x=\"${num(sx)}\" y=\"${num(y)}\"" else ""
          body.append("<tspan$pos${spanStyle(span.style and shared.inv())}>${esc(span.text)}</tspan>")
          placed = true
        }
        sx += span.width
      }
    }
    return "<text${textStyle(attrs, shared)} xml:space=\"preserve\">$body</text>$extra"
  }

  private fun spreadEnds(cedges: List<CEdge>, cnodes: List<CNode>, views: List<NodeView>) {
    val sides = LinkedHashMap<Int, MutableList<End>>()
    fun add(node: Int, route: MutableList<Double>, at: Int, next: Int) {
      val c = cnodes[node]
      val dx = route[at] - c.x
      val dy = route[at + 1] - c.y
      val side = when {
        abs(abs(dy) - c.h / 2.0) < 0.5 -> if (dy < 0.0) 0 else 2
        abs(abs(dx) - c.w / 2.0) < 0.5 -> if (dx < 0.0) 3 else 1
        else -> return
      }
      val key = node * 4 + side
      val end = End(route, at, route[next + (if ((side and 1) != 0) 1 else 0)])
      sides.getOrPut(key) { ArrayList() }.add(end)
    }
    for (e in cedges) {
      val last = e.route.size - 3
      if (e.src == e.dst || last < 3) continue
      add(e.src, e.route, 0, 3)
      add(e.dst, e.route, last, last - 3)
    }
    for ((key, ends) in sides) {
      if (ends.size < 2) continue
      val node = key shr 2
      val vertical = (key and 1) == 1
      val boxW = if (cnodes[node].isGroup) cnodes[node].w else views[node].w
      val boxH = if (cnodes[node].isGroup) cnodes[node].h else views[node].h
      val length = if (vertical) boxH else boxW
      val step = max(min(PORT_GAP, (length - 2.0 * PORT_MARGIN) / (ends.size - 1)), 0.0)
      val center = if (vertical) cnodes[node].y else cnodes[node].x
      ends.sortWith { a, b -> a.toward.compareTo(b.toward) }
      for (i in ends.indices) {
        ends[i].route[ends[i].at + (if (vertical) 1 else 0)] = center + (i - (ends.size - 1) / 2.0) * step
      }
    }
  }

  private fun inset(route: MutableList<Double>, at: Int, view: NodeView, c: CNode) {
    if (c.isGroup) return
    val dx = route[at] - c.x
    val dy = route[at + 1] - c.y
    if (c.w != view.w && abs(abs(dx) - c.w / 2.0) < 0.5) route[at] -= (sign(dx) * (c.w - view.w)) / 2.0
    if (c.h != view.h && abs(abs(dy) - c.h / 2.0) < 0.5) route[at + 1] -= (sign(dy) * (c.h - view.h)) / 2.0
  }

  private fun straighten(route: List<Double>): MutableList<Double> {
    val out = ArrayList<Double>()
    if (route.size >= 3) {
      out.add(route[0])
      out.add(route[1])
      out.add(route[2])
    }
    var k = 3
    while (k < route.size) {
      val prev = out.size - 3
      fun flat(axis: Int): Boolean =
        abs(out[prev + axis] - route[k + axis]) < 0.01 && abs(route[k + axis] - route[k + 3 + axis]) < 0.01
      if (k + 3 < route.size && (flat(0) || flat(1))) {
        k += 3
        continue
      }
      out.add(route[k])
      out.add(route[k + 1])
      out.add(route[k + 2])
      k += 3
    }
    return out
  }

  private fun draw(db: ErDb, config: Config, options: RenderOptions, turned: Boolean): Rendered {
    val (graphNodes, graphEdges) = buildErGraph(db)
    val monospaced = options.monospace?.contains(MonospacePart.ATTRIBUTES) == true
    val size = options.fontSize ?: 16.0
    val smallSize = jsRoundLong(size * 0.875).toInt()
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val icons = options.icons

    val index = HashMap<String, Int>(graphNodes.size)
    val views = ArrayList<NodeView>(graphNodes.size)
    val cnodes = ArrayList<CNode>(graphNodes.size)
    graphNodes.forEachIndexed { i, node -> index[node.id] = i }

    val cedges = ArrayList<CEdge>()
    val edgeLabels = ArrayList<Label>()
    val drawn = ArrayList<ErGraphEdge>()
    val loops = LinkedHashMap<Int, MutableList<Loop>>()
    val loopOf = ArrayList<Loop?>()

    for (edge in graphEdges) {
      val src = index[edge.start] ?: continue
      val dst = index[edge.end] ?: continue
      val label = layoutLabel(edge.label, true, measurer, smallSize.toDouble(), 200.0)
      var loop: Loop? = null
      if (src == dst) {
        loop = Loop(label)
        loops.getOrPut(src) { ArrayList() }.add(loop)
      }
      loopOf.add(loop)
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(
        CEdge(
          src = src,
          dst = dst,
          minlen = 1,
          labelW = if (label.width > 0.0) label.width + 12.0 else 0.0,
          labelH = if (label.height > 0.0) label.height + 4.0 else 0.0,
        ),
      )
    }

    fun horizontal(startIndex: Int): Boolean {
      var at = startIndex
      for (steps in graphNodes.indices) {
        val parent = graphNodes[at].parentId ?: break
        val up = index[parent] ?: break
        val dir = graphNodes[up].dir
        if (dir != null) return dir == "LR" || dir == "RL"
        at = up
      }
      return db.direction == "LR" || db.direction == "RL"
    }

    for (i in graphNodes.indices) {
      val node = graphNodes[i]
      val style = resolveStyle(if (node.cssStyles.isNotEmpty()) node.cssCompiledStyles + node.cssStyles else node.cssCompiledStyles)
      val base = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val mono = if (monospaced && !RE_FONT_FAMILY.matcher(style.text).find()) TextStyle.MONO else 0
      val nameSize = style.fontSize ?: size
      val rowSize = jsRoundLong(style.fontSize ?: smallSize.toDouble()).toInt()
      val keySize = jsRoundLong(style.fontSize ?: jsRound(size * 0.75)).toInt()
      val label = if (node.isGroup) {
        layoutLabel(node.label, true, measurer, nameSize, 4000.0, base)
      } else {
        layoutLabel(node.alias.ifEmpty { node.label }, true, measurer, nameSize, 240.0, base)
      }
      val own: List<Loop> = loops[i] ?: emptyList()
      val below = own.isNotEmpty() && !node.isGroup && horizontal(i)
      val view = NodeView(node = node, style = style, label = label, rowSize = rowSize, keySize = keySize, mono = mono, below = below)
      var reach = 0.0
      var bands = 0.0
      for (loop in own) {
        loop.band = max(LOOP_BAND, if (below) loop.label.width + 12.0 else loop.label.height + 6.0)
        bands += loop.band
        reach = max(reach, if (below) loop.label.height else loop.label.width)
      }
      val minW = max(MIN_WIDTH, if (below) bands + 8.0 else 0.0)
      val c: CNode
      if (node.isGroup) {
        c = cnode(0.0, 0.0)
        c.isGroup = true
        c.dir = if (node.dir != null) direction(node.dir) else null
        c.padX = GROUP_PAD
        c.padTop = if (view.label.height > 0.0) view.label.height + 16.0 else GROUP_PAD
        c.padBottom = GROUP_PAD
        c.minW = max(view.label.width + 2.0 * GROUP_PAD - 12.0, MIN_WIDTH)
      } else {
        val nameH = max(label.height, jsRound(nameSize * 1.5))
        if (node.attributes.isEmpty()) {
          view.w = max(label.width + 2.0 * BOX_PAD_X, minW)
          view.h = max(nameH + 2.0 * BOX_PAD_Y, if (below) 0.0 else bands + 8.0)
        } else {
          val rowLine = jsRound(rowSize * 1.5)
          val widths = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
          for (attribute in node.attributes) {
            val cells = arrayOf(
              layoutLabel(cellText(attribute.type), true, measurer, rowSize.toDouble(), NO_WRAP, base or mono),
              layoutLabel(cellText(attribute.name), true, measurer, rowSize.toDouble(), NO_WRAP, base or mono),
              layoutLabel(attribute.keys.joinToString(", "), false, measurer, keySize.toDouble(), NO_WRAP, base or mono),
              layoutLabel(cellText(attribute.comment), true, measurer, rowSize.toDouble(), COMMENT_WRAP, base),
            )
            var h = rowLine
            for (k in 0 until 4) {
              if (cells[k].width > widths[k]) widths[k] = cells[k].width
              if (cells[k].height > h) h = cells[k].height
            }
            view.rows.add(Row(cells, h + ROW_PAD))
            view.h += h + ROW_PAD
          }
          var columns = 0
          var inner = 0.0
          for (w in widths) {
            if (w == 0.0) continue
            inner += w + (if (columns > 0) CELL_GAP else 0.0)
            columns++
          }
          view.w = max(max(inner + 2.0 * CELL_PAD_X, label.width + 2.0 * BOX_PAD_X), minW)
          val spare = if (columns > 0) (view.w - inner - 2.0 * CELL_PAD_X) / columns else 0.0
          var x = CELL_PAD_X
          for (w in widths) {
            view.cols.add(x)
            if (w > 0.0) x += w + spare + CELL_GAP
          }
          view.headH = nameH + 2.0 * HEAD_PAD_Y
          view.h += view.headH
        }
        val room = if (own.isNotEmpty()) 2.0 * (MARKER_LENGTH + LOOP * 0.75 + 10.0 + reach) else 0.0
        c = if (below) cnode(view.w, view.h + room) else cnode(view.w + room, view.h)
      }
      c.seq = views.size.toDouble()
      views.add(view)
      cnodes.add(c)
    }

    graphNodes.forEachIndexed { i, node ->
      cnodes[i].parent = if (node.parentId != null) (index[node.parentId] ?: -1) else -1
    }

    val layout = compoundLayout(
      cnodes,
      cedges,
      if (turned) io.pele.layout.Dir.TB else direction(db.direction),
      io.pele.layout.LayeredOptions(
        nodeSep = numberOption(config, "nodeSpacing", NODE_SEP),
        edgeSep = EDGE_SEP,
        rankSep = numberOption(config, "rankSpacing", RANK_SEP),
        portSep = 24.0,
      ),
    )
    spreadEnds(cedges, cnodes, views)

    var layoutWidth = layout.width
    for ((i, own) in loops) {
      val c = cnodes[i]
      if (!c.isGroup) continue
      var reach = 0.0
      for (loop in own) reach = max(reach, loop.label.width)
      layoutWidth = max(layoutWidth, c.x + c.w / 2.0 + MARKER_LENGTH + LOOP * 0.75 + 10.0 + reach)
    }

    val title = titleLabel(db.title, measurer, size, 4000.0)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(layoutWidth, title.width)
    val ox = pad + (inner - layoutWidth) / 2.0
    val oy = pad + titleHeight
    shiftLayout(cnodes, cedges, ox, oy)
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(layout.height + titleHeight + 2.0 * pad).toInt()

    val links = ArrayList<LinkInfo>()
    val crossings: Crossings = LinkedHashMap()
    if (cnodes.any { it.isGroup }) {
      for (e in cedges) markCrossings(crossings, e.route)
    }

    val clusters = StringBuilder()
    val fills = ArrayList<FillRegion>()
    val nodesOut = StringBuilder()

    for (i in views.indices) {
      val view = views[i]
      val c = cnodes[i]
      val node = view.node
      val classes = classNames(RE_DEFAULT_PREFIX.matcher(node.cssClasses).replaceFirst(""))
      if (c.isGroup) {
        view.w = c.w
        view.h = c.h
        val x = c.x - c.w / 2.0
        val y = c.y - c.h / 2.0
        val titleX = clusterTitleX(c, view.label.width, crossings, GROUP_PAD)
        if (paints(view.style.shape)) fills.add(FillRegion(doubleArrayOf(x, y, x + c.w, y + c.h), view.style.shape))
        clusters.append(
          "<g class=\"pele-cluster$classes\" data-id=\"${escText(node.id)}\">" +
            "<rect x=\"${num(x)}\" y=\"${num(y)}\" width=\"${num(c.w)}\" height=\"${num(c.h)}\" fill=\"var(--_a)\"${if (setsFill(view.style.shape)) "" else " fill-opacity=\"0.5\""} stroke=\"var(--_b)\"${rounded(view.style.shape)}/>" +
            labelSvg(view.label, titleX, y + 8.0 + view.label.height / 2.0, " class=\"pele-cluster-label\"${inkFill(view.style, "var(--_m)")}${view.style.text}", icons) +
            "</g>",
        )
        continue
      }

      val w = view.w
      val h = view.h
      val x0 = -w / 2.0
      val y0 = -h / 2.0
      val text = view.style.text
      val color = inkFill(view.style)
      val muted = color.ifEmpty { " fill=\"var(--_m)\"" }
      val shape = "x=\"${num(x0)}\" y=\"${num(y0)}\" width=\"${num(w)}\" height=\"${num(h)}\""
      var name = labelSvg(view.label, 0.0, if (view.rows.isNotEmpty()) y0 + view.headH / 2.0 else 0.0, " class=\"pele-label\"$color$text", icons)
      val display = decodeEntities(node.alias.ifEmpty { node.label })
      if (RE_INTERNAL_LINK_CLASS.matcher("$classes ").find() && name.isNotEmpty() && options.links != false) {
        val safe = internalLink(display, options)
        val target = esc(display)
        name = "<a class=\"internal-link\"${if (safe) " href=\"$target\"${relAttr(options)}" else ""} data-href=\"$target\">$name</a>"
        links.add(LinkInfo(node.label, display, true))
      }

      val body: String = if (view.rows.isEmpty()) {
        "<rect $shape${rounded(BOX_ATTRS + view.style.shape)}/>$name"
      } else {
        val rowLine = jsRound(view.rowSize * 1.5)
        val lineColor = if (view.style.stroke != null) esc(view.style.stroke) else "var(--_b)"
        val stripes = StringBuilder()
        val cells = StringBuilder()
        var y = y0 + view.headH
        for (r in view.rows.indices) {
          val row = view.rows[r]
          if (r % 2 == 0) {
            val span = "x=\"${num(x0)}\" width=\"${num(w)}\""
            if (r == view.rows.size - 1) {
              stripes.append(
                "<rect $span y=\"${num(y)}\" height=\"${num(row.h)}\"$ROUNDED/>" +
                  "<rect $span y=\"${num(y)}\" height=\"${num(row.h / 2.0)}\"/>",
              )
            } else {
              stripes.append("<rect $span y=\"${num(y)}\" height=\"${num(row.h)}\"/>")
            }
          }
          val baseline = y + ROW_PAD / 2.0 + rowLine / 2.0 + view.rowSize * 0.35
          val typeLabel = row.cells[0]
          val attrLabel = row.cells[1]
          val keysLabel = row.cells[2]
          val commentLabel = row.cells[3]
          cells.append(textLeft(typeLabel, x0 + view.cols[0], baseline, " class=\"pele-er-type\"$muted$text", icons, view.mono))
          cells.append(textLeft(attrLabel, x0 + view.cols[1], baseline, " class=\"pele-er-name\"$color$text", icons, view.mono))
          cells.append(textLeft(keysLabel, x0 + view.cols[2], baseline, " class=\"pele-er-keys\" font-size=\"${view.keySize}\"$muted$text", icons, view.mono))
          cells.append(textLeft(commentLabel, x0 + view.cols[3], baseline, " class=\"pele-er-comment\"$muted$text", icons))
          y += row.h
        }
        val dividerY = num(y0 + view.headH)
        val tone = ink(view.style.shape)
        val shade = if (tone == ON_LIGHT) ON_DARK else if (tone == ON_DARK) ON_LIGHT else "var(--_bg)"
        "<rect $shape${rounded(BOX_ATTRS + view.style.shape)}/>" +
          "<g class=\"pele-er-stripes\" fill=\"$shade\"${if (view.style.shape.contains("fill:")) " opacity=\"0.6\"" else ""}>$stripes</g>" +
          "<path class=\"pele-er-divider\" d=\"M${num(x0)},${dividerY}H${num(x0 + w)}\" stroke=\"$lineColor\"/>" +
          "<rect $shape fill=\"none\" stroke=\"var(--_b)\"${rounded(view.style.line)}/>" +
          name +
          "<g class=\"pele-er-attributes\" font-size=\"${view.rowSize}\">$cells</g>"
      }
      nodesOut.append("<g class=\"pele-node pele-entity$classes\" data-id=\"${escText(node.label)}\" transform=\"translate(${num(c.x)},${num(c.y)})\">$body</g>")
    }

    for ((i, own) in loops) {
      val view = views[i]
      var total = 0.0
      for (loop in own) total += loop.band
      val scale = min(1.0, max((if (view.below) view.w else view.h) - 8.0, 0.0) / total)
      var at = (-total * scale) / 2.0
      for (loop in own) {
        loop.band *= scale
        loop.at = at + loop.band / 2.0
        at += loop.band
      }
    }

    val edgesOut = StringBuilder()
    val casings = StringBuilder()
    val labelsOut = StringBuilder()
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val d: String
      var start: String
      var end: String
      val loop = loopOf[i]
      if (loop != null) {
        val c = cnodes[ce.src]
        val view = views[ce.src]
        val spread = max(min(loop.band / 2.0 - 6.0, 13.0), 1.0)
        val far = MARKER_LENGTH + LOOP * 0.75 + 6.0
        if (view.below) {
          val x = c.x + loop.at
          val y = c.y + view.h / 2.0
          val turn = num(y + MARKER_LENGTH)
          val out = num(y + MARKER_LENGTH + LOOP)
          d = "M${num(x - spread)},${num(y)}V${turn}C${num(x - spread)},$out ${num(x + spread)},$out ${num(x + spread)},${turn}V${num(y)}"
          start = erMarker(edge.arrowTypeStart, x - spread, y, 0.0, -1.0)
          end = erMarker(edge.arrowTypeEnd, x + spread, y, 0.0, -1.0)
          ce.labelX = x
          ce.labelY = y + far + label.height / 2.0
        } else {
          val x = c.x + view.w / 2.0
          val y = c.y + loop.at
          val turn = num(x + MARKER_LENGTH)
          val out = num(x + MARKER_LENGTH + LOOP)
          d = "M${num(x)},${num(y - spread)}H${turn}C$out,${num(y - spread)} $out,${num(y + spread)} $turn,${num(y + spread)}H${num(x)}"
          start = erMarker(edge.arrowTypeStart, x, y - spread, -1.0, 0.0)
          end = erMarker(edge.arrowTypeEnd, x, y + spread, -1.0, 0.0)
          ce.labelX = x + far + label.width / 2.0
          ce.labelY = y
        }
      } else {
        val route = straighten(ce.route)
        if (route.size < 6) continue
        inset(route, 0, views[ce.src], cnodes[ce.src])
        inset(route, route.size - 3, views[ce.dst], cnodes[ce.dst])
        val dx = abs(route[route.size - 3] - route[0])
        val dy = abs(route[route.size - 2] - route[1])
        val direct = route.size == 6 && (dx < 0.01 || dy < 0.01 || hypot(dx, dy) <= 3.0 * MARKER_LENGTH)
        val stub = if (direct) 0.0 else MARKER_LENGTH
        val path = routePath(route, null, stub, stub)
        d = if (stub > 0.0) "M${num(path.sx)},${num(path.sy)}L${path.d.substring(1)}L${num(path.ex)},${num(path.ey)}" else path.d
        start = erMarker(edge.arrowTypeStart, path.sx, path.sy, path.sdx, path.sdy)
        end = erMarker(edge.arrowTypeEnd, path.ex, path.ey, path.edx, path.edy)
      }
      val crossed = booleanArrayOf(false)
      val under = fillUnder(d, DoubleArray(0), fills, crossedOut = crossed)
      val over = if (crossed[0]) "" else if (under != null) edgeInk(under) else null
      if (over == "") casings.append(casing(d, start + end))
      if (under != null && !over.isNullOrEmpty()) {
        start = hollowOn(start, under)
        end = hollowOn(end, under)
      }
      val dashed = edge.dashed
      edgesOut.append(
        "<g class=\"pele-edge pele-er-${if (dashed) "non-identifying" else "identifying"}\" data-id=\"${escText(edge.id)}\"${if (!over.isNullOrEmpty()) " stroke=\"$over\"" else ""}>" +
          "<path d=\"$d\"${if (dashed) " stroke-dasharray=\"4 3\"" else ""}/>" +
          start +
          end +
          "</g>",
      )
      if (label.width > 0.0) {
        labelsOut.append(edgeLabelSvg(edge.id, label, ce.labelX, ce.labelY, "", icons))
      }
    }

    val svg = svgDocument(
      "er",
      width,
      height,
      size,
      options,
      Accessible(db.accTitle, db.accDescr),
      labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
        (if (clusters.isNotEmpty()) "<g class=\"pele-clusters\">$clusters</g>" else "") +
        casingsSvg(casings.toString()) +
        (if (edgesOut.isNotEmpty()) "<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edgesOut</g>" else "") +
        (if (labelsOut.isNotEmpty()) "<g class=\"pele-edge-labels\" font-size=\"$smallSize\">$labelsOut</g>" else "") +
        "<g class=\"pele-nodes\">$nodesOut</g>",
    )
    return Rendered(svg, width, height, links)
  }
}
