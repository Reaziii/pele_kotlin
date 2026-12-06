package io.pele.diagrams.requirement

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth
import io.pele.diagrams.common.JS_WS_CLASS
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.layout.CEdge
import io.pele.layout.CNode
import io.pele.layout.CompoundLayout
import io.pele.layout.LayeredOptions
import io.pele.layout.cnode
import io.pele.layout.direction
import io.pele.svg.Accessible
import io.pele.svg.EdgePath
import io.pele.svg.Edges
import io.pele.svg.Ink
import io.pele.svg.Root
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.SvgBuilder.sharedStyle
import io.pele.svg.SvgBuilder.spanStyle
import io.pele.svg.SvgBuilder.textStyle
import io.pele.svg.Theme
import io.pele.svg.TitleSvg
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private object RequirementTok {
  const val END = 0
  const val ERROR = 1
  const val TITLE = 2
  const val ACC_TITLE = 3
  const val ACC_TITLE_VALUE = 4
  const val ACC_DESCR = 5
  const val ACC_DESCR_VALUE = 6
  const val ACC_DESCR_MULTILINE_VALUE = 7
  const val DIRECTION_TB = 8
  const val DIRECTION_BT = 9
  const val DIRECTION_RL = 10
  const val DIRECTION_LR = 11
  const val NEWLINE = 12
  const val EOF = 13
  const val RD = 14
  const val STRUCT_START = 15
  const val STRUCT_STOP = 16
  const val STYLE_SEPARATOR = 17
  const val COLONSEP = 18
  const val ID = 19
  const val TEXT = 20
  const val RISK = 21
  const val VERIFYMTHD = 22
  const val REQUIREMENT = 23
  const val FUNCTIONAL_REQUIREMENT = 24
  const val INTERFACE_REQUIREMENT = 25
  const val PERFORMANCE_REQUIREMENT = 26
  const val PHYSICAL_REQUIREMENT = 27
  const val DESIGN_CONSTRAINT = 28
  const val LOW_RISK = 29
  const val MED_RISK = 30
  const val HIGH_RISK = 31
  const val VERIFY_ANALYSIS = 32
  const val VERIFY_DEMONSTRATION = 33
  const val VERIFY_INSPECTION = 34
  const val VERIFY_TEST = 35
  const val ELEMENT = 36
  const val CONTAINS = 37
  const val COPIES = 38
  const val DERIVES = 39
  const val SATISFIES = 40
  const val VERIFIES = 41
  const val REFINES = 42
  const val TRACES = 43
  const val TYPE = 44
  const val DOCREF = 45
  const val STYLE = 46
  const val CLASSDEF = 47
  const val CLASS = 48
  const val ALPHA = 49
  const val COLON = 50
  const val SEMICOLON = 51
  const val PERCENT = 52
  const val MINUS = 53
  const val BRKT = 54
  const val END_ARROW_L = 55
  const val END_ARROW_R = 56
  const val LINE = 57
  const val QSTRING = 58
  const val UNQSTRING = 59
  const val COMMA = 60

  val NAMES = arrayOf(
    "\$end", "INVALID", "title", "acc_title", "acc_title_value", "acc_descr",
    "acc_descr_value", "acc_descr_multiline_value", "direction_tb", "direction_bt",
    "direction_rl", "direction_lr", "NEWLINE", "EOF", "RD", "STRUCT_START",
    "STRUCT_STOP", "STYLE_SEPARATOR", "COLONSEP", "ID", "TEXT", "RISK",
    "VERIFYMTHD", "REQUIREMENT", "FUNCTIONAL_REQUIREMENT", "INTERFACE_REQUIREMENT",
    "PERFORMANCE_REQUIREMENT", "PHYSICAL_REQUIREMENT", "DESIGN_CONSTRAINT",
    "LOW_RISK", "MED_RISK", "HIGH_RISK", "VERIFY_ANALYSIS",
    "VERIFY_DEMONSTRATION", "VERIFY_INSPECTION", "VERIFY_TEST", "ELEMENT",
    "CONTAINS", "COPIES", "DERIVES", "SATISFIES", "VERIFIES", "REFINES",
    "TRACES", "TYPE", "DOCREF", "STYLE", "CLASSDEF", "CLASS", "ALPHA",
    "COLON", "SEMICOLON", "PERCENT", "MINUS", "BRKT", "END_ARROW_L",
    "END_ARROW_R", "LINE", "qString", "unqString", "COMMA",
  )

  val KEYWORDS = mapOf(
    "requirementdiagram" to RD,
    "id" to ID,
    "text" to TEXT,
    "risk" to RISK,
    "verifymethod" to VERIFYMTHD,
    "requirement" to REQUIREMENT,
    "functionalrequirement" to FUNCTIONAL_REQUIREMENT,
    "interfacerequirement" to INTERFACE_REQUIREMENT,
    "performancerequirement" to PERFORMANCE_REQUIREMENT,
    "physicalrequirement" to PHYSICAL_REQUIREMENT,
    "designconstraint" to DESIGN_CONSTRAINT,
    "low" to LOW_RISK,
    "medium" to MED_RISK,
    "high" to HIGH_RISK,
    "analysis" to VERIFY_ANALYSIS,
    "demonstration" to VERIFY_DEMONSTRATION,
    "inspection" to VERIFY_INSPECTION,
    "test" to VERIFY_TEST,
    "element" to ELEMENT,
    "contains" to CONTAINS,
    "copies" to COPIES,
    "derives" to DERIVES,
    "satisfies" to SATISFIES,
    "verifies" to VERIFIES,
    "refines" to REFINES,
    "traces" to TRACES,
    "type" to TYPE,
    "docref" to DOCREF,
    "style" to STYLE,
    "classdef" to CLASSDEF,
    "class" to CLASS,
  )

  val VALUES = arrayOf(
    "Requirement",
    "Functional Requirement",
    "Interface Requirement",
    "Performance Requirement",
    "Physical Requirement",
    "Design Constraint",
    "Low",
    "Medium",
    "High",
    "Analysis",
    "Demonstration",
    "Inspection",
    "Test",
    "",
    "contains",
    "copies",
    "derives",
    "satisfies",
    "verifies",
    "refines",
    "traces",
  )
}

internal class RequirementItem(
  val name: String,
  val type: String,
  val requirementId: String,
  val text: String,
  val risk: String,
  val verifyMethod: String,
  val cssStyles: MutableList<String> = ArrayList(),
  val classes: MutableList<String> = mutableListOf("default"),
)

internal class RequirementElement(
  val name: String,
  val type: String,
  val docRef: String,
  val cssStyles: MutableList<String> = ArrayList(),
  val classes: MutableList<String> = mutableListOf("default"),
)

internal class RequirementRelation(
  val type: String,
  val src: String,
  val dst: String,
)

internal class RequirementClass(
  val id: String,
  val styles: MutableList<String> = ArrayList(),
  val textStyles: MutableList<String> = ArrayList(),
)

internal class RequirementDb {
  var direction = "TB"
  val requirements = LinkedHashMap<String, RequirementItem>()
  val elements = LinkedHashMap<String, RequirementElement>()
  val relations = ArrayList<RequirementRelation>()
  val classes = LinkedHashMap<String, RequirementClass>()
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null

  private var newId = ""
  private var newText = ""
  private var newRisk = ""
  private var newVerifyMethod = ""
  private var newElementType = ""
  private var newDocRef = ""
  private var styleCopies = 0

  private fun copy(target: MutableList<String>, styles: List<String>) {
    styleCopies += styles.size
    if (styleCopies > MAX_STYLE_COPIES) {
      throw PeleError(
        "Requirement diagram applies too many style declarations.",
        PeleErrorCode.LIMIT,
        PeleErrorInfo(type = "requirement"),
      )
    }
    target.addAll(styles)
  }

  fun addRequirement(name: String, type: String): RequirementItem {
    var requirement = requirements[name]
    if (requirement == null) {
      requirement = RequirementItem(
        name = name,
        type = type,
        requirementId = newId,
        text = newText,
        risk = newRisk,
        verifyMethod = newVerifyMethod,
      )
      requirements[name] = requirement
    }
    newId = ""
    newText = ""
    newRisk = ""
    newVerifyMethod = ""
    return requirement
  }

  fun setNewReqId(id: String) {
    newId = id
  }

  fun setNewReqText(text: String) {
    newText = text
  }

  fun setNewReqRisk(risk: String) {
    newRisk = risk
  }

  fun setNewReqVerifyMethod(verifyMethod: String) {
    newVerifyMethod = verifyMethod
  }

  fun addElement(name: String): RequirementElement {
    var element = elements[name]
    if (element == null) {
      element = RequirementElement(
        name = name,
        type = newElementType,
        docRef = newDocRef,
      )
      elements[name] = element
    }
    newElementType = ""
    newDocRef = ""
    return element
  }

  fun setNewElementType(type: String) {
    newElementType = type
  }

  fun setNewElementDocRef(docRef: String) {
    newDocRef = docRef
  }

  fun addRelationship(type: String, src: String, dst: String) {
    relations.add(RequirementRelation(type, src, dst))
  }

  private fun nodeStyles(id: String): Pair<MutableList<String>, MutableList<String>>? {
    requirements[id]?.let { return it.cssStyles to it.classes }
    elements[id]?.let { return it.cssStyles to it.classes }
    return null
  }

  fun setCssStyle(ids: List<String>, styles: List<String>) {
    for (id in ids) {
      val node = nodeStyles(id) ?: return
      for (s in styles) {
        copy(node.first, if (s.contains(',')) s.split(',') else listOf(s))
      }
    }
  }

  fun setClass(ids: List<String>, classNames: List<String>) {
    for (id in ids) {
      val node = nodeStyles(id) ?: continue
      for (name in classNames) {
        node.second.add(name)
        val styles = classes[name]?.styles
        if (styles != null) copy(node.first, styles)
      }
    }
  }

  fun defineClass(ids: List<String>, style: List<String>) {
    for (id in ids) {
      val styleClass = classes.getOrPut(id) { RequirementClass(id) }
      for (s in style) {
        if (s.contains("color")) styleClass.textStyles.add(s.replace("fill", "bgFill"))
        styleClass.styles.add(s)
      }
      val split = style.flatMap { it.split(',') }
      for (req in requirements.values) {
        if (id in req.classes) copy(req.cssStyles, split)
      }
      for (elem in elements.values) {
        if (id in elem.classes) copy(elem.cssStyles, split)
      }
    }
  }

  fun setAccTitle(text: String) {
    accTitle = RE_LEAD_WS.matcher(text).replaceAll("")
  }

  fun setAccDescription(text: String) {
    accDescr = RE_NL_WS.matcher(text).replaceAll("\n")
  }

  companion object {
    private const val MAX_STYLE_COPIES = 1_000_000
    private val RE_LEAD_WS = Pattern.compile("^$JS_WS_CLASS+")
    private val RE_NL_WS = Pattern.compile("\\n$JS_WS_CLASS+")
  }
}

internal object RequirementDiagram : Diagram<RequirementDb> {
  override val type = DiagramType.REQUIREMENT
  override val math = true

  private const val NODE_SEP = 40.0
  private const val EDGE_SEP = 16.0
  private const val RANK_SEP = 56.0
  private const val PAD_X = 14.0
  private const val PAD_Y = 10.0
  private const val ROW_GAP = 2.0
  private const val COLUMN_GAP = 12.0
  private const val MIN_WIDTH = 120.0
  private const val NAME_WRAP = 280.0
  private const val VALUE_WRAP = 240.0
  private const val LOOP = 26.0
  private const val CONTAINS_RADIUS = 6.0
  private const val ARROW_LENGTH = 9.0
  private const val ARROW_HALF = 4.5
  private const val END_STEP = 28.0
  private const val END_MARGIN = 14.0

  private const val STATE_INITIAL = 0
  private const val STATE_STRING = 1
  private const val STATE_STYLE = 2
  private const val STATE_ACC_TITLE = 3
  private const val STATE_ACC_DESCR = 4
  private const val STATE_ACC_DESCR_ML = 5

  private val RE_ACC_TITLE = Pattern.compile("accTitle$JS_WS_CLASS*:$JS_WS_CLASS*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR = Pattern.compile("accDescr$JS_WS_CLASS*:$JS_WS_CLASS*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR_ML = Pattern.compile("accDescr$JS_WS_CLASS*\\{$JS_WS_CLASS*", Pattern.CASE_INSENSITIVE)
  private val RE_DIRECTION = Pattern.compile("direction$JS_WS_CLASS+(?:(TB)|(BT)|(RL)|LR)", Pattern.CASE_INSENSITIVE)
  private val RE_LINE_END = Pattern.compile("[\\n\\r\\u2028\\u2029]")
  private const val LONGEST_KEYWORD = 22

  private val STOP = BooleanArray(128).apply {
    for (ch in ":,\r\n{<>-=") this[ch.code] = true
  }

  private class ReqTokens(
    val types: IntArray,
    val texts: List<String>,
    val starts: IntArray,
  )

  private fun tokenize(src: String): ReqTokens {
    val n = src.length
    val types = ArrayList<Int>()
    val texts = ArrayList<String>()
    val starts = ArrayList<Int>()
    val stack = ArrayList<Int>()
    var state = STATE_INITIAL
    var p = 0

    val dirStarts = Array(4) { ArrayList<Int>() }
    val dirEnds = Array(4) { ArrayList<Int>() }
    val dirSeen = IntArray(4)
    var anyDir = false
    var lineEnd = -1
    val dm = RE_DIRECTION.matcher(src)
    while (dm.find()) {
      val kind = when {
        dm.group(1) != null -> 0
        dm.group(2) != null -> 1
        dm.group(3) != null -> 2
        else -> 3
      }
      dirStarts[kind].add(dm.start())
      dirEnds[kind].add(dm.end())
      anyDir = true
    }

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun push(s: Int) {
      stack.add(state)
      state = s
    }

    fun pop() {
      if (stack.isNotEmpty()) state = stack.removeAt(stack.size - 1)
    }

    fun lineBreak(q: Int): Int {
      val e = src.indexOf('\n', q)
      return if (e == -1) n else e
    }

    fun directionMatch(): Boolean {
      if (lineEnd < p) {
        val lm = RE_LINE_END.matcher(src)
        lineEnd = if (lm.find(p)) lm.end() - 1 else n
        for (k in 0 until 4) {
          val list = dirStarts[k]
          var j = dirSeen[k]
          while (j < list.size && list[j] <= lineEnd) j++
          dirSeen[k] = j
        }
      }
      for (k in 0 until 4) {
        val j = dirSeen[k] - 1
        if (j >= 0 && dirStarts[k][j] >= p) {
          emit(RequirementTok.DIRECTION_TB + k, p, lineBreak(dirEnds[k][j]))
          return true
        }
      }
      return false
    }

    fun initial(c: Int): Boolean {
      val lower = c or 32
      if (lower == 116 &&
        JsHelpers.slice(src, p + 1, p + 5).equals("itle", ignoreCase = true) &&
        Chars.isSpace(JsHelpers.charCodeAt(src, p + 5))
      ) {
        var q = p + 6
        while (q < n) {
          val d = src[q].code
          if (d == 35 || d == 10 || d == 59) break
          q++
        }
        if (q > p + 6) {
          emit(RequirementTok.TITLE, p, q)
          return true
        }
      }
      if (lower == 97 &&
        (JsHelpers.charCodeAt(src, p + 1) or 32) == 99 &&
        (JsHelpers.charCodeAt(src, p + 2) or 32) == 99
      ) {
        var e = JsHelpers.matchStickyEnd(RE_ACC_TITLE, src, p)
        if (e >= 0) {
          push(STATE_ACC_TITLE)
          emit(RequirementTok.ACC_TITLE, p, e)
          return true
        }
        e = JsHelpers.matchStickyEnd(RE_ACC_DESCR, src, p)
        if (e >= 0) {
          push(STATE_ACC_DESCR)
          emit(RequirementTok.ACC_DESCR, p, e)
          return true
        }
        e = JsHelpers.matchStickyEnd(RE_ACC_DESCR_ML, src, p)
        if (e >= 0) {
          push(STATE_ACC_DESCR_ML)
          p = e
          return true
        }
      }
      if (anyDir && !Chars.isLineEnd(c) && directionMatch()) return true
      if (c == 10 || (c == 13 && JsHelpers.charCodeAt(src, p + 1) == 10)) {
        var q = p
        while (q < n) {
          val d = src[q].code
          if (d == 10) {
            q++
          } else if (d == 13 && JsHelpers.charCodeAt(src, q + 1) == 10) {
            q += 2
          } else {
            break
          }
        }
        emit(RequirementTok.NEWLINE, p, q)
        return true
      }
      if (Chars.isSpace(c)) {
        p++
        while (p < n && Chars.isSpace(src[p].code)) p++
        return true
      }
      if (c == 35 || c == 37) {
        p = lineBreak(p)
        return true
      }
      if (Chars.isWord(c)) {
        var q = p + 1
        while (q < n && Chars.isWord(src[q].code)) q++
        if (q - p <= LONGEST_KEYWORD) {
          val keyword = RequirementTok.KEYWORDS[src.substring(p, q).lowercase()]
          if (keyword != null) {
            if (keyword == RequirementTok.STYLE || keyword == RequirementTok.CLASSDEF || keyword == RequirementTok.CLASS) {
              push(STATE_STYLE)
            }
            emit(keyword, p, q)
            return true
          }
        }
        while (q < n) {
          val d = src[q].code
          if (d < 128 && STOP[d]) break
          q++
        }
        types.add(RequirementTok.UNQSTRING)
        texts.add(JsHelpers.jsTrim(src.substring(p, q)))
        starts.add(p)
        p = q
        return true
      }
      when (c) {
        123 -> {
          emit(RequirementTok.STRUCT_START, p, p + 1)
          return true
        }
        125 -> {
          emit(RequirementTok.STRUCT_STOP, p, p + 1)
          return true
        }
        58 -> {
          if (JsHelpers.charCodeAt(src, p + 1) == 58 && JsHelpers.charCodeAt(src, p + 2) == 58) {
            emit(RequirementTok.STYLE_SEPARATOR, p, p + 3)
          } else {
            emit(RequirementTok.COLONSEP, p, p + 1)
          }
          return true
        }
        60 -> {
          if (JsHelpers.charCodeAt(src, p + 1) != 45) return false
          emit(RequirementTok.END_ARROW_L, p, p + 2)
          return true
        }
        45 -> {
          if (JsHelpers.charCodeAt(src, p + 1) == 62) {
            emit(RequirementTok.END_ARROW_R, p, p + 2)
          } else {
            emit(RequirementTok.LINE, p, p + 1)
          }
          return true
        }
        34 -> {
          push(STATE_STRING)
          p++
          return true
        }
        44 -> {
          emit(RequirementTok.COMMA, p, p + 1)
          return true
        }
      }
      return false
    }

    fun styleMode(c: Int): Boolean {
      if (Chars.isWord(c)) {
        var q = p + 1
        while (q < n && Chars.isWord(src[q].code)) q++
        emit(RequirementTok.ALPHA, p, q)
        return true
      }
      when (c) {
        58 -> { emit(RequirementTok.COLON, p, p + 1); return true }
        59 -> { emit(RequirementTok.SEMICOLON, p, p + 1); return true }
        37 -> { emit(RequirementTok.PERCENT, p, p + 1); return true }
        45 -> { emit(RequirementTok.MINUS, p, p + 1); return true }
        35 -> { emit(RequirementTok.BRKT, p, p + 1); return true }
        32 -> { p++; return true }
        34 -> { push(STATE_STRING); p++; return true }
        10 -> { pop(); p++; return true }
        44 -> { emit(RequirementTok.COMMA, p, p + 1); return true }
      }
      return false
    }

    while (p < n) {
      val c = src[p].code
      var ok = true
      when (state) {
        STATE_INITIAL -> ok = initial(c)
        STATE_STYLE -> ok = styleMode(c)
        STATE_STRING -> {
          if (c == 34) {
            pop()
            p++
          } else {
            val e = src.indexOf('"', p)
            emit(RequirementTok.QSTRING, p, if (e == -1) n else e)
          }
        }
        STATE_ACC_TITLE -> {
          pop()
          emit(RequirementTok.ACC_TITLE_VALUE, p, lineBreak(p))
        }
        STATE_ACC_DESCR -> {
          pop()
          emit(RequirementTok.ACC_DESCR_VALUE, p, lineBreak(p))
        }
        STATE_ACC_DESCR_ML -> {
          if (c == 125) {
            pop()
            p++
          } else {
            val e = src.indexOf('}', p)
            emit(RequirementTok.ACC_DESCR_MULTILINE_VALUE, p, if (e == -1) n else e)
          }
        }
      }
      if (!ok) {
        types.add(RequirementTok.ERROR)
        texts.add("")
        starts.add(p)
        return ReqTokens(types.toIntArray(), texts, starts.toIntArray())
      }
    }
    val last = when (state) {
      STATE_INITIAL -> RequirementTok.EOF
      STATE_STRING -> RequirementTok.QSTRING
      STATE_ACC_TITLE -> RequirementTok.ACC_TITLE_VALUE
      STATE_ACC_DESCR -> RequirementTok.ACC_DESCR_VALUE
      STATE_ACC_DESCR_ML -> RequirementTok.ACC_DESCR_MULTILINE_VALUE
      else -> -1
    }
    if (last != -1) emit(last, n, n)
    emit(RequirementTok.END, n, n)
    return ReqTokens(types.toIntArray(), texts, starts.toIntArray())
  }

  private fun isStylePart(t: Int): Boolean =
    t == RequirementTok.ALPHA ||
      t == RequirementTok.COLON ||
      t == RequirementTok.BRKT ||
      t == RequirementTok.MINUS ||
      t == RequirementTok.SEMICOLON

  private fun parseRequirement(src: String, db: RequirementDb) {
    val tokens = tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0
    val fields = ArrayList<Int>()
    val values = ArrayList<String>()

    fun fail(from: Int, to: Int = from, vararg others: Int): Nothing {
      val t = types[i]
      if (t == RequirementTok.ERROR) throw syntaxError("requirement", src, starts[i], "", lexical = true)
      val expectedList = ArrayList<Int>((to - from + 1) + others.size)
      for (k in from..to) expectedList.add(k)
      for (o in others) expectedList.add(o)
      val expected = expectedList.joinToString(", ") { "'${RequirementTok.NAMES[it]}'" }
      throw syntaxError(
        "requirement",
        src,
        starts[i],
        "Expecting $expected, got '${RequirementTok.NAMES[t]}'",
      )
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail(type)
      return texts[i++]
    }

    fun keyword(from: Int, to: Int): String {
      val t = types[i]
      if (t < from || t > to) fail(from, to)
      i++
      return RequirementTok.VALUES[t - RequirementTok.REQUIREMENT]
    }

    fun strToken(): String {
      val t = types[i]
      if (t != RequirementTok.UNQSTRING && t != RequirementTok.QSTRING) {
        fail(RequirementTok.QSTRING, RequirementTok.UNQSTRING)
      }
      return texts[i++]
    }

    fun directive(): Boolean {
      when (types[i]) {
        RequirementTok.ACC_TITLE -> {
          i++
          db.setAccTitle(JsHelpers.jsTrim(expect(RequirementTok.ACC_TITLE_VALUE)))
          return true
        }
        RequirementTok.ACC_DESCR -> {
          i++
          db.setAccDescription(JsHelpers.jsTrim(expect(RequirementTok.ACC_DESCR_VALUE)))
          return true
        }
        RequirementTok.ACC_DESCR_MULTILINE_VALUE -> {
          db.setAccDescription(JsHelpers.jsTrim(texts[i++]))
          return true
        }
        else -> return false
      }
    }

    fun idList(): List<String> {
      val list = ArrayList<String>()
      while (true) {
        val t = types[i]
        if (t != RequirementTok.ALPHA && t != RequirementTok.UNQSTRING && t != RequirementTok.QSTRING) {
          fail(RequirementTok.QSTRING, RequirementTok.UNQSTRING, RequirementTok.ALPHA)
        }
        list.add(texts[i++])
        if (types[i] != RequirementTok.COMMA) return list
        i++
      }
    }

    fun stylesOpt(): List<String> {
      val styles = ArrayList<String>()
      while (true) {
        if (!isStylePart(types[i])) {
          fail(RequirementTok.ALPHA, RequirementTok.ALPHA, RequirementTok.SEMICOLON, RequirementTok.MINUS, RequirementTok.BRKT)
        }
        val sb = StringBuilder(texts[i++])
        while (isStylePart(types[i])) sb.append(texts[i++])
        styles.add(sb.toString())
        if (types[i] != RequirementTok.COMMA) return styles
        i++
      }
    }

    fun classList(): List<String>? {
      val classes: List<String>?
      if (types[i] == RequirementTok.STYLE_SEPARATOR) {
        i++
        classes = idList()
        expect(RequirementTok.STRUCT_START)
      } else if (types[i] == RequirementTok.STRUCT_START) {
        i++
        classes = null
      } else {
        fail(RequirementTok.STRUCT_START, RequirementTok.STRUCT_START, RequirementTok.STYLE_SEPARATOR)
      }
      expect(RequirementTok.NEWLINE)
      return classes
    }

    fun body(requirement: Boolean) {
      fields.clear()
      values.clear()
      while (true) {
        val t = types[i]
        if (t == RequirementTok.STRUCT_STOP) {
          i++
          break
        }
        if (t == RequirementTok.NEWLINE) {
          i++
          continue
        }
        if (if (requirement) (t < RequirementTok.ID || t > RequirementTok.VERIFYMTHD) else (t != RequirementTok.TYPE && t != RequirementTok.DOCREF)) {
          if (requirement) {
            fail(RequirementTok.ID, RequirementTok.VERIFYMTHD, RequirementTok.NEWLINE, RequirementTok.STRUCT_STOP)
          }
          fail(RequirementTok.TYPE, RequirementTok.DOCREF, RequirementTok.NEWLINE, RequirementTok.STRUCT_STOP)
        }
        i++
        expect(RequirementTok.COLONSEP)
        val v = when (t) {
          RequirementTok.RISK -> keyword(RequirementTok.LOW_RISK, RequirementTok.HIGH_RISK)
          RequirementTok.VERIFYMTHD -> keyword(RequirementTok.VERIFY_ANALYSIS, RequirementTok.VERIFY_TEST)
          else -> strToken()
        }
        values.add(v)
        fields.add(t)
        expect(RequirementTok.NEWLINE)
      }
      for (k in fields.size - 1 downTo 0) {
        val value = values[k]
        when (fields[k]) {
          RequirementTok.ID -> db.setNewReqId(value)
          RequirementTok.TEXT -> db.setNewReqText(value)
          RequirementTok.RISK -> db.setNewReqRisk(value)
          RequirementTok.VERIFYMTHD -> db.setNewReqVerifyMethod(value)
          RequirementTok.TYPE -> db.setNewElementType(value)
          else -> db.setNewElementDocRef(value)
        }
      }
    }

    while (directive()) {
      if (types[i] == RequirementTok.NEWLINE) i++
    }
    if (types[i] != RequirementTok.RD) {
      fail(
        RequirementTok.RD,
        RequirementTok.RD,
        RequirementTok.ACC_TITLE,
        RequirementTok.ACC_DESCR,
        RequirementTok.ACC_DESCR_MULTILINE_VALUE,
      )
    }
    i++
    expect(RequirementTok.NEWLINE)

    while (true) {
      val t = types[i]
      if (t == RequirementTok.EOF) return
      when {
        t == RequirementTok.NEWLINE -> i++
        directive() -> Unit
        t in RequirementTok.DIRECTION_TB..RequirementTok.DIRECTION_LR -> {
          i++
          db.direction = when (t) {
            RequirementTok.DIRECTION_TB -> "TB"
            RequirementTok.DIRECTION_BT -> "BT"
            RequirementTok.DIRECTION_RL -> "RL"
            else -> "LR"
          }
        }
        t in RequirementTok.REQUIREMENT..RequirementTok.DESIGN_CONSTRAINT -> {
          val reqType = keyword(RequirementTok.REQUIREMENT, RequirementTok.DESIGN_CONSTRAINT)
          val name = strToken()
          val classes = classList()
          body(true)
          db.addRequirement(name, reqType)
          if (classes != null) db.setClass(listOf(name), classes)
        }
        t == RequirementTok.ELEMENT -> {
          i++
          val name = strToken()
          val classes = classList()
          body(false)
          db.addElement(name)
          if (classes != null) db.setClass(listOf(name), classes)
        }
        t == RequirementTok.STYLE -> {
          i++
          val ids = idList()
          db.setCssStyle(ids, stylesOpt())
        }
        t == RequirementTok.CLASSDEF -> {
          i++
          val ids = idList()
          db.defineClass(ids, stylesOpt())
        }
        t == RequirementTok.CLASS -> {
          i++
          val ids = idList()
          db.setClass(ids, idList())
        }
        t == RequirementTok.UNQSTRING || t == RequirementTok.QSTRING -> {
          val id = texts[i++]
          val next = types[i]
          if (next == RequirementTok.STYLE_SEPARATOR) {
            i++
            db.setClass(listOf(id), idList())
          } else if (next == RequirementTok.END_ARROW_L || next == RequirementTok.LINE) {
            i++
            val relationship = keyword(RequirementTok.CONTAINS, RequirementTok.TRACES)
            expect(if (next == RequirementTok.LINE) RequirementTok.END_ARROW_R else RequirementTok.LINE)
            val other = strToken()
            if (next == RequirementTok.LINE) db.addRelationship(relationship, id, other)
            else db.addRelationship(relationship, other, id)
          } else {
            fail(
              RequirementTok.STYLE_SEPARATOR,
              RequirementTok.STYLE_SEPARATOR,
              RequirementTok.END_ARROW_L,
              RequirementTok.LINE,
            )
          }
        }
        else -> fail(
          RequirementTok.NEWLINE,
          RequirementTok.EOF,
          RequirementTok.ACC_TITLE,
          RequirementTok.ACC_DESCR,
          RequirementTok.ACC_DESCR_MULTILINE_VALUE,
          RequirementTok.DIRECTION_TB,
          RequirementTok.DIRECTION_BT,
          RequirementTok.DIRECTION_RL,
          RequirementTok.DIRECTION_LR,
          RequirementTok.REQUIREMENT,
          RequirementTok.FUNCTIONAL_REQUIREMENT,
          RequirementTok.INTERFACE_REQUIREMENT,
          RequirementTok.PERFORMANCE_REQUIREMENT,
          RequirementTok.PHYSICAL_REQUIREMENT,
          RequirementTok.DESIGN_CONSTRAINT,
          RequirementTok.ELEMENT,
          RequirementTok.CLASSDEF,
          RequirementTok.CLASS,
          RequirementTok.STYLE,
          RequirementTok.UNQSTRING,
          RequirementTok.QSTRING,
        )
      }
    }
  }

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): RequirementDb {
    val db = RequirementDb()
    if (!title.isNullOrEmpty()) db.title = title
    parseRequirement(source, db)
    return db
  }

  private class GraphNode(
    val id: String,
    val requirement: RequirementItem?,
    val element: RequirementElement?,
    val cssStyles: List<String>,
    val cssClasses: String,
  )

  private class GraphEdge(
    val id: String,
    val start: String?,
    val end: String?,
    val type: String,
    val contains: Boolean,
  )

  private class Row(
    val key: Label,
    val value: Label,
    val height: Double,
  )

  private class NodeView(
    val node: GraphNode,
    val style: io.pele.svg.ResolvedStyle,
    val kind: Label,
    val name: Label,
    val rows: List<Row>,
    val keyWidth: Double,
    val headHeight: Double,
    val w: Double,
    val h: Double,
  )

  private class SideEnd(
    val route: MutableList<Double>,
    val at: Int,
    val toward: Double,
  )

  private fun restyle(label: Label, bits: Int, measurer: TextMeasurer): Label {
    if (bits == 0 || label.lines.isEmpty()) return label
    var width = 0.0
    val widths = ArrayList<Double>(label.lines.size)
    val lines = label.lines.map { line ->
      var total = 0.0
      val spans = line.map { span ->
        val style = span.style or bits
        val w = if (span.icon != null || span.math != null) span.width else measurer.width(span.text, label.size, style)
        total += w
        span.copy(style = style, width = w)
      }
      widths.add(total)
      if (total > width) width = total
      spans
    }
    return label.copy(lines = lines, widths = widths, width = width)
  }

  private fun startText(label: Label, x: Double, top: Double, attrs: String): String {
    val shared = sharedStyle(label)
    val body = StringBuilder()
    val mathBuf = StringBuilder()
    for (i in label.lines.indices) {
      val line = label.lines[i]
      val middle = top + LabelLayout.lineMiddle(label, i)
      if (LabelLayout.hasMath(line)) {
        mathBuf.append(labelSvg(LabelLayout.labelLine(label, i), x + label.widths[i] / 2.0, middle, attrs))
        continue
      }
      val y = middle + label.size * 0.35
      var first = true
      for (span in line) {
        if (span.icon != null || span.text.isEmpty()) continue
        val pos = if (first) " x=\"${num(x)}\" y=\"${num(y)}\"" else ""
        body.append("<tspan$pos${spanStyle(span.style and shared.inv())}>${esc(span.text)}</tspan>")
        first = false
      }
    }
    val textOut = if (body.isEmpty()) {
      ""
    } else {
      "<text${textStyle(attrs, shared)} text-anchor=\"start\" xml:space=\"preserve\">$body</text>"
    }
    return textOut + mathBuf.toString()
  }

  private fun containsMarker(x: Double, y: Double, dx: Double, dy: Double): String {
    val r = CONTAINS_RADIUS
    val cx = x - dx * r
    val cy = y - dy * r
    return "<circle class=\"pele-marker\" cx=\"${num(cx)}\" cy=\"${num(cy)}\" r=\"${r.toInt()}\"/>" +
      "<path class=\"pele-marker\" d=\"M${num(cx - dx * r)},${num(cy - dy * r)}L${num(cx + dx * r)},${num(cy + dy * r)}M${num(cx + dy * r)},${num(cy - dx * r)}L${num(cx - dy * r)},${num(cy + dx * r)}\"/>"
  }

  private fun arrowMarker(x: Double, y: Double, dx: Double, dy: Double): String {
    val bx = x - dx * ARROW_LENGTH
    val by = y - dy * ARROW_LENGTH
    return "<path class=\"pele-marker\" d=\"M${num(bx - dy * ARROW_HALF)},${num(by + dx * ARROW_HALF)}L${num(x)},${num(y)}L${num(bx + dy * ARROW_HALF)},${num(by - dx * ARROW_HALF)}\" stroke-linejoin=\"round\"/>"
  }

  private fun spreadEnds(cnodes: List<CNode>, cedges: List<CEdge>, views: List<NodeView>) {
    val sides = LinkedHashMap<Int, ArrayList<SideEnd>>()
    for (edge in cedges) {
      val route = edge.route
      if (edge.src == edge.dst || route.size < 6) continue
      for (at in intArrayOf(0, route.size - 3)) {
        val node = if (at == 0) edge.src else edge.dst
        val c = cnodes[node]
        val dx = route[at] - c.x
        val dy = route[at + 1] - c.y
        val next = if (at == 0) 3 else at - 3
        val side = when {
          abs(abs(dy) - c.h / 2.0) < 0.5 -> if (dy < 0.0) 0 else 2
          abs(abs(dx) - c.w / 2.0) < 0.5 -> if (dx < 0.0) 3 else 1
          else -> continue
        }
        val key = node * 4 + side
        val end = SideEnd(route, at, route[if (side % 2 == 0) next else next + 1])
        sides.getOrPut(key) { ArrayList() }.add(end)
      }
    }
    for ((key, list) in sides) {
      if (list.size < 2) continue
      val node = key ushr 2
      val vertical = key % 2 == 1
      val span = (if (vertical) views[node].h else views[node].w) - 2.0 * END_MARGIN
      val step = max(0.0, min(END_STEP, span / (list.size - 1)))
      list.sortWith { a, b -> a.toward.compareTo(b.toward) }
      for (j in list.indices) {
        val offset = (j - (list.size - 1) / 2.0) * step
        if (vertical) list[j].route[list[j].at + 1] = cnodes[node].y + offset
        else list[j].route[list[j].at] = cnodes[node].x + offset
      }
    }
  }

  override fun render(model: RequirementDb, config: Config, options: RenderOptions): Rendered {
    return if (!FitWidth.runsAcross(model.direction)) {
      draw(model, options, false)
    } else {
      FitWidth.turnToFit(options) { down -> draw(model, options, down) }
    }
  }

  private fun draw(model: RequirementDb, options: RenderOptions, turned: Boolean): Rendered {
    val nodes = ArrayList<GraphNode>()
    for (req in model.requirements.values) {
      nodes.add(GraphNode(req.name, req, null, req.cssStyles, req.classes.joinToString(" ")))
    }
    for (elem in model.elements.values) {
      nodes.add(GraphNode(elem.name, null, elem, elem.cssStyles, elem.classes.joinToString(" ")))
    }
    fun has(id: String): String? = if (model.requirements.containsKey(id) || model.elements.containsKey(id)) id else null
    val edges = model.relations.mapIndexed { idx, rel ->
      GraphEdge(
        id = "${rel.src}-${rel.dst}-$idx",
        start = has(rel.src),
        end = has(rel.dst),
        type = rel.type,
        contains = rel.type == "contains",
      )
    }

    val size = options.fontSize ?: 16.0
    val small = JsHelpers.jsRound(size * 0.875)
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val index = HashMap<String, Int>()
    val views = ArrayList<NodeView>()
    val cnodes = ArrayList<CNode>()

    for (node in nodes) {
      val style = Theme.resolveStyle(node.cssStyles)
      val base = (if (style.bold) TextStyle.BOLD else 0) or (if (style.italic) TextStyle.ITALIC else 0)
      val nameSize = style.fontSize ?: size
      val bodySize = style.fontSize ?: small
      val req = node.requirement
      val elem = node.element
      val kind = restyle(
        LabelLayout.layoutLabel("«${req?.type ?: "Element"}»", false, measurer, bodySize, 4000.0),
        base,
        measurer,
      )
      val name = restyle(
        LabelLayout.layoutLabel(node.id, true, measurer, nameSize, NAME_WRAP),
        base or TextStyle.BOLD,
        measurer,
      )
      val fields = if (req != null) {
        listOf("ID" to req.requirementId, "Text" to req.text, "Risk" to req.risk, "Verification" to req.verifyMethod)
      } else {
        listOf("Type" to elem!!.type, "Doc Ref" to elem.docRef)
      }
      val rows = ArrayList<Row>()
      var keyWidth = 0.0
      var valueWidth = 0.0
      var bodyHeight = 0.0
      for ((labelText, text) in fields) {
        if (text.isEmpty()) continue
        val key = restyle(LabelLayout.layoutLabel(labelText, false, measurer, bodySize, 4000.0), base, measurer)
        val value = restyle(LabelLayout.layoutLabel(text, true, measurer, bodySize, VALUE_WRAP), base, measurer)
        val h = max(key.height, value.height)
        rows.add(Row(key, value, h))
        keyWidth = max(keyWidth, key.width)
        valueWidth = max(valueWidth, value.width)
        bodyHeight += h + ROW_GAP
      }
      if (rows.isNotEmpty()) bodyHeight += 2.0 * PAD_Y - ROW_GAP
      val headHeight = 2.0 * PAD_Y + kind.height + name.height
      val w = maxOf(
        MIN_WIDTH,
        max(kind.width, name.width) + 2.0 * PAD_X,
        if (rows.isNotEmpty()) keyWidth + COLUMN_GAP + valueWidth + 2.0 * PAD_X else 0.0,
      )
      if (!index.containsKey(node.id)) index[node.id] = views.size
      val c = cnode(w, headHeight + bodyHeight)
      c.seq = views.size.toDouble()
      views.add(NodeView(node, style, kind, name, rows, keyWidth, headHeight, w, headHeight + bodyHeight))
      cnodes.add(c)
    }

    val rootDir = if (turned) io.pele.layout.Dir.TB else direction(model.direction)
    val sideways = rootDir == io.pele.layout.Dir.LR || rootDir == io.pele.layout.Dir.RL
    val cedges = ArrayList<CEdge>()
    val edgeLabels = ArrayList<Label>()
    val drawn = ArrayList<GraphEdge>()

    for (edge in edges) {
      val src = edge.start?.let { index[it] } ?: continue
      val dst = edge.end?.let { index[it] } ?: continue
      val label = LabelLayout.layoutLabel("«${edge.type}»", false, measurer, small, 4000.0)
      if (src == dst) {
        if (sideways) cnodes[src].h += 2.0 * (LOOP + label.height + 8.0)
        else cnodes[src].w += 2.0 * (LOOP + label.width + 12.0)
      }
      drawn.add(edge)
      edgeLabels.add(label)
      cedges.add(CEdge(src, dst, 1, label.width + 12.0, label.height + 4.0))
    }

    val layout = CompoundLayout.compoundLayout(
      cnodes,
      cedges,
      rootDir,
      LayeredOptions(nodeSep = NODE_SEP, edgeSep = EDGE_SEP, rankSep = RANK_SEP, portSep = 20.0),
    )
    spreadEnds(cnodes, cedges, views)
    val title = TitleSvg.titleLabel(model.title, measurer, size, 4000.0)
    val titleHeight = if (title.height > 0.0) title.height + 12.0 else 0.0
    val inner = max(layout.width, title.width)
    val ox = pad + (inner - layout.width) / 2.0
    val oy = pad + titleHeight
    val width = ceil(inner + 2.0 * pad).toInt()
    val height = ceil(layout.height + titleHeight + 2.0 * pad).toInt()

    val nodesOut = StringBuilder()
    for (i in views.indices) {
      val view = views[i]
      val w = view.w
      val h = view.h
      val style = view.style
      val color = Ink.inkFill(style)
      val muted = color.ifEmpty { " fill=\"var(--_m)\"" }
      val left = -w / 2.0
      val top = -h / 2.0
      val body = StringBuilder()
        .append("<rect x=\"${num(left)}\" y=\"${num(top)}\" width=\"${num(w)}\" height=\"${num(h)}\" fill=\"var(--_s)\" stroke=\"var(--_b)\"${Theme.rounded(style.shape)}/>")
        .append(labelSvg(view.kind, 0.0, top + PAD_Y + view.kind.height / 2.0, " class=\"pele-stereotype\" font-size=\"${num(view.kind.size)}\"$muted${style.text}"))
        .append(labelSvg(view.name, 0.0, top + PAD_Y + view.kind.height + view.name.height / 2.0, " class=\"pele-label\" font-size=\"${num(view.name.size)}\" font-weight=\"var(--_hw)\"$color${style.text}"))
      if (view.rows.isNotEmpty()) {
        val divider = top + view.headHeight
        body.append("<path class=\"pele-divider\" d=\"M${num(left)},${num(divider)}H${num(-left)}\" stroke=\"var(--_b)\"${style.line}/>")
        var y = divider + PAD_Y
        val rowsStr = StringBuilder()
        for (row in view.rows) {
          rowsStr
            .append(startText(row.key, left + PAD_X, y, " class=\"pele-field\"$muted${style.text}"))
            .append(startText(row.value, left + PAD_X + view.keyWidth + COLUMN_GAP, y, " class=\"pele-value\"$color${style.text}"))
          y += row.height + ROW_GAP
        }
        body.append("<g class=\"pele-fields\" font-size=\"${num(view.rows[0].key.size)}\">$rowsStr</g>")
      }
      val strippedClass = view.node.cssClasses.replaceFirst(RE_DEFAULT_PREFIX, "")
      nodesOut.append(
        "<g class=\"pele-node ${if (view.node.requirement != null) "pele-requirement" else "pele-element"}${Theme.classNames(strippedClass)}\" data-id=\"${escText(view.node.id)}\" transform=\"translate(${num(cnodes[i].x + ox)},${num(cnodes[i].y + oy)})\">$body</g>",
      )
    }

    val edgesOut = StringBuilder()
    val labelsOut = StringBuilder()
    val loopSeen = HashMap<Int, Int>()
    for (i in cedges.indices) {
      val ce = cedges[i]
      val edge = drawn[i]
      val label = edgeLabels[i]
      val startTrim = if (edge.contains) 2.0 * CONTAINS_RADIUS else 0.0
      val path: EdgePath
      var labelX = ce.labelX + ox
      var labelY = ce.labelY + oy
      if (ce.src == ce.dst) {
        val view = views[ce.src]
        val cx = cnodes[ce.src].x + ox
        val cy = cnodes[ce.src].y + oy
        val k = loopSeen[ce.src] ?: 0
        loopSeen[ce.src] = k + 1
        val half = (if (sideways) view.w else view.h) / 2.0
        val spread = min(half - 4.0, 12.0 + k * 6.0)
        val reach = LOOP + k * 8.0
        fun at(out: Double, along: Double): String =
          if (sideways) "${num(cx + along)},${num(cy + view.h / 2.0 + out)}" else "${num(cx + view.w / 2.0 + out)},${num(cy + along)}"
        val pull = reach / 0.75
        path = EdgePath(
          d = "M${at(startTrim, -spread)}C${at(pull, -spread)} ${at(pull, spread)} ${at(0.0, spread)}",
          sx = if (sideways) cx - spread else cx + view.w / 2.0,
          sy = if (sideways) cy + view.h / 2.0 else cy - spread,
          sdx = if (sideways) 0.0 else -1.0,
          sdy = if (sideways) -1.0 else 0.0,
          ex = if (sideways) cx + spread else cx + view.w / 2.0,
          ey = if (sideways) cy + view.h / 2.0 else cy + spread,
          edx = if (sideways) 0.0 else -1.0,
          edy = if (sideways) -1.0 else 0.0,
        )
        if (sideways) {
          labelX = cx
          labelY = cy + view.h / 2.0 + reach + 4.0 + ce.labelH / 2.0
        } else {
          labelX = cx + view.w / 2.0 + reach + 4.0 + ce.labelW / 2.0
          labelY = cy
        }
      } else {
        val route = ce.route.toMutableList()
        var k = 0
        while (k < route.size) {
          route[k] += ox
          route[k + 1] += oy
          k += 3
        }
        path = Edges.routePath(route, null, startTrim, 0.0)
      }
      edgesOut
        .append("<g class=\"pele-edge pele-relationship-${if (edge.contains) "contains" else "arrow"}\" data-id=\"${escText(edge.id)}\">")
        .append("<path d=\"${path.d}\"${if (edge.contains) "" else " stroke-dasharray=\"5 4\""}/>")
        .append(
          if (edge.contains) containsMarker(path.sx, path.sy, path.sdx, path.sdy)
          else arrowMarker(path.ex, path.ey, path.edx, path.edy),
        )
        .append("</g>")
      labelsOut.append(Edges.edgeLabelSvg(edge.id, label, labelX, labelY, ""))
    }

    val content = StringBuilder()
      .append(labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\""))
    if (edgesOut.isNotEmpty()) {
      content.append("<g class=\"pele-edges\" fill=\"none\" stroke=\"var(--_l)\" stroke-linecap=\"round\">$edgesOut</g>")
    }
    if (labelsOut.isNotEmpty()) {
      content.append("<g class=\"pele-edge-labels\" font-size=\"${num(small)}\" fill=\"var(--_m)\">$labelsOut</g>")
    }
    content.append("<g class=\"pele-nodes\">$nodesOut</g>")

    return Rendered(
      svg = Root.svgDocument("requirement", width, height, size, options, Accessible(model.accTitle, model.accDescr), content.toString()),
      width = width,
      height = height,
      links = mutableListOf(),
    )
  }

  private val RE_DEFAULT_PREFIX = Regex("^default ?")
}
