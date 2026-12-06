package io.pele.diagrams.agentflow

import io.pele.diagrams.agentflow.AgentTokens as T
import io.pele.errors.inputOffset
import io.pele.errors.replacements
import io.pele.errors.syntaxError
import io.pele.util.JsHelpers
import java.util.regex.Pattern

internal object AgentflowParser {
  private val ID = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(
      T.NUM,
      T.NODE_STRING,
      T.DOWN,
      T.MINUS,
      T.DEFAULT,
      T.COMMA,
      T.COLON,
      T.AMP,
      T.BRKT,
      T.MULT,
      T.UNICODE_TEXT,
    )) this[t] = true
  }

  private val ALPHANUM = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(
      T.NUM,
      T.UNICODE_TEXT,
      T.NODE_STRING,
      T.DIR,
      T.DOWN,
      T.MINUS,
      T.COMMA,
      T.COLON,
      T.AMP,
      T.BRKT,
      T.MULT,
    )) this[t] = true
  }

  private val NO_TAGS = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(
      T.NUM,
      T.NODE_STRING,
      T.SPACE,
      T.MINUS,
      T.AMP,
      T.UNICODE_TEXT,
      T.COLON,
      T.MULT,
      T.BRKT,
      T.STYLE,
      T.LINKSTYLE,
      T.CLASSDEF,
      T.CLASS,
      T.CLICK,
      T.GRAPH,
      T.DIR,
      T.flow,
      T.connector,
      T.global,
      T.end,
      T.DOWN,
      T.UP,
      T.START_LINK,
    )) this[t] = true
  }

  private val STYLE_PART = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(T.NUM, T.NODE_STRING, T.COLON, T.SPACE, T.BRKT, T.STYLE)) this[t] = true
  }

  private val SEPARATOR = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(T.NEWLINE, T.SEMI, T.EOF, T.COMMENT)) this[t] = true
  }

  private val TRAILING = BooleanArray(T.EOF + 1).apply {
    for (t in intArrayOf(T.COMMENT, T.NEWLINE, T.SPACE, T.EOF)) this[t] = true
  }

  private class Frame(
    val isGlobal: Boolean,
    val at: Int,
    val id: AgentFlowText?,
    val title: AgentFlowText?,
    val data: String?,
    val dataFrom: Int,
    val dataTo: Int,
    var list: MutableList<AgentDocItem> = mutableListOf(),
    var collect: Boolean = false,
  )

  private const val TEXT_TOKENS = "'UNICODE_TEXT', 'TEXT', 'TAGSTART'"
  private const val SEPARATORS = "'COMMENT', 'SEMI', 'NEWLINE', 'EOF'"
  private const val STATEMENT_START =
    "'COMMENT', 'SEMI', 'NEWLINE', 'SPACE', 'EOF', 'flow', 'global', 'connector', 'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'STYLE', 'LINKSTYLE', 'CLASSDEF', 'CLASS', 'CLICK', 'NODE_STRING'"
  private val DIRECTIONS = arrayOf("TB", "BT", "RL", "LR", "TD")
  private val NO_ITEMS = emptyList<String>()

  private val RE_BRACE_TRAIL = Pattern.compile("}[ \\t\\r\\x0b\\f\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*\\n")

  fun parseAgentflow(source: String, db: AgentflowDb, raw: Boolean = false) {
    val src = if (!raw && source.contains('}')) RE_BRACE_TRAIL.matcher(source).replaceAll("}\n") else source
    val tokens = AgentflowLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    val locs = tokens.locs
    var i = 0
    var pendingData: String? = null
    var dataFrom = 0
    var dataTo = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      var from = starts[i]
      if (t == T.EOF || t == T.END) {
        var k = i
        while (k > 0 && TRAILING[types[k - 1]]) k--
        from = JsHelpers.jsTrimEnd(src.substring(0, starts[k])).length
      }
      val at = if (src == source) from else inputOffset(listOf(replacements(source, RE_BRACE_TRAIL, 2)), from)
      if (t == T.ERROR) throw syntaxError("agentflow", source, at, "", lexical = true)
      throw syntaxError("agentflow", source, at, "Expecting $expected, got '${T.TOKEN_NAMES[t]}'")
    }

    fun span(a: Int, b: Int): AgentLoc = AgentLoc(
      firstLine = locs[4 * a],
      firstColumn = locs[4 * a + 1],
      lastLine = locs[4 * b + 2],
      lastColumn = locs[4 * b + 3],
    )

    fun expect(type: Int, also: String = ""): String {
      if (types[i] != type) fail("'${T.TOKEN_NAMES[type]}'${if (also.isNotEmpty()) ", $also" else ""}")
      return texts[i++]
    }

    fun separator() {
      if (!SEPARATOR[types[i]]) fail(SEPARATORS)
      i++
    }

    fun idString(): String {
      if (!ID[types[i]]) fail("'NODE_STRING'")
      val sb = StringBuilder(texts[i++])
      while (ID[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun alphaNum(): String {
      if (!ALPHANUM[types[i]]) fail("'NODE_STRING'")
      val sb = StringBuilder(texts[i++])
      while (ALPHANUM[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun text(): AgentFlowText {
      val t = types[i]
      val type = when (t) {
        T.STR -> "string"
        T.MD_STR -> "markdown"
        T.TEXT, T.TAGSTART, T.TAGEND, T.UNICODE_TEXT -> "text"
        else -> fail("$TEXT_TOKENS, 'TAGEND', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (true) {
        val n = types[i]
        if (n != T.TEXT && n != T.TAGSTART && n != T.TAGEND && n != T.UNICODE_TEXT) break
        sb.append(texts[i++])
      }
      return AgentFlowText(sb.toString(), type)
    }

    fun closed(type: Int) {
      expect(type, TEXT_TOKENS)
    }

    fun edgeText(): AgentFlowText {
      val t = types[i]
      val type = when (t) {
        T.STR -> "string"
        T.MD_STR -> "markdown"
        T.EDGE_TEXT, T.UNICODE_TEXT -> "text"
        else -> fail("'EDGE_TEXT', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (types[i] == T.EDGE_TEXT || types[i] == T.UNICODE_TEXT) sb.append(texts[i++])
      return AgentFlowText(sb.toString(), type)
    }

    fun textNoTags(): AgentFlowText {
      val t = types[i]
      val type = when {
        t == T.STR -> "text"
        t == T.MD_STR -> "markdown"
        NO_TAGS[t] -> "text"
        else -> fail("'NODE_STRING', 'STR', 'MD_STR'")
      }
      val sb = StringBuilder(texts[i++])
      while (NO_TAGS[types[i]]) sb.append(texts[i++])
      return AgentFlowText(sb.toString(), type)
    }

    fun shapeData(): String {
      dataFrom = i
      val sb = StringBuilder(texts[i++])
      while (types[i] == T.SHAPE_DATA) sb.append(texts[i++])
      dataTo = i - 1
      return sb.toString()
    }

    fun attach(id: String, data: String, from: Int, to: Int) {
      val loc = span(from, to)
      db.addVertex(id, metadataSource = data, metadataLoc = loc)
      db.extendVertexMapping(id, loc)
    }

    fun attachData(id: String, frame: Frame) {
      val data = frame.data ?: return
      db.addVertex(id, metadataSource = data, metadataLoc = span(frame.dataFrom, frame.dataTo))
    }

    fun vertex(): String {
      val from = i
      val id = idString()
      var label: AgentFlowText? = null
      var type: String? = null
      var props: Map<String, String>? = null
      when (types[i]) {
        T.SQS -> {
          i++
          label = text()
          closed(T.SQE)
          type = "square"
        }
        T.DOUBLECIRCLESTART -> {
          i++
          label = text()
          closed(T.DOUBLECIRCLEEND)
          type = "doublecircle"
        }
        T.PS -> {
          i++
          if (types[i] == T.PS) {
            i++
            label = text()
            closed(T.PE)
            expect(T.PE)
            type = "circle"
          } else {
            label = text()
            closed(T.PE)
            type = "round"
          }
        }
        T.ELLIPSE_START -> {
          i++
          label = text()
          closed(T.ELLIPSE_END)
          type = "ellipse"
        }
        T.STADIUMSTART -> {
          i++
          label = text()
          closed(T.STADIUMEND)
          type = "stadium"
        }
        T.SUBROUTINESTART -> {
          i++
          label = text()
          closed(T.SUBROUTINEEND)
          type = "subroutine"
        }
        T.VERTEX_WITH_PROPS_START -> {
          i++
          val field = expect(T.NODE_STRING)
          expect(T.COLON)
          val value = expect(T.NODE_STRING)
          expect(T.PIPE)
          label = text()
          closed(T.SQE)
          type = "rect"
          props = mapOf(field to value)
        }
        T.CYLINDERSTART -> {
          i++
          label = text()
          closed(T.CYLINDEREND)
          type = "cylinder"
        }
        T.DIAMOND_START -> {
          i++
          if (types[i] == T.DIAMOND_START) {
            i++
            label = text()
            closed(T.DIAMOND_STOP)
            expect(T.DIAMOND_STOP)
            type = "hexagon"
          } else {
            label = text()
            closed(T.DIAMOND_STOP)
            type = "diamond"
          }
        }
        T.TAGEND -> {
          i++
          label = text()
          closed(T.SQE)
          type = "odd"
        }
        T.TRAPSTART -> {
          i++
          label = text()
          if (types[i] == T.INVTRAPEND) {
            i++
            type = "lean_right"
          } else {
            closed(T.TRAPEND)
            type = "trapezoid"
          }
        }
        T.INVTRAPSTART -> {
          i++
          label = text()
          if (types[i] == T.TRAPEND) {
            i++
            type = "lean_left"
          } else {
            closed(T.INVTRAPEND)
            type = "inv_trapezoid"
          }
        }
      }
      when {
        props != null -> db.addVertex(id, label, type, props = props)
        type != null -> db.addVertex(id, label, type)
        else -> db.addVertex(id)
      }
      db.addVertexMapping(id, type, span(from, i - 1))
      return id
    }

    fun styledVertex(): String {
      val id = vertex()
      if (types[i] == T.STYLE_SEPARATOR) {
        i++
        db.setClass(id, idString())
      }
      return id
    }

    fun node(): List<String> {
      val ids = mutableListOf(styledVertex())
      pendingData = null
      while (true) {
        val hasData = types[i] == T.SHAPE_DATA
        val data = if (hasData) shapeData() else null
        val from = dataFrom
        val to = dataTo
        if (types[i] != T.SPACE) {
          pendingData = data
          return ids
        }
        do i++ while (types[i] == T.SPACE)
        if (types[i] != T.AMP) {
          if (data != null) fail("'AMP'")
          return ids
        }
        i++
        if (types[i] != T.SPACE) fail("'SPACE'")
        do i++ while (types[i] == T.SPACE)
        val next = styledVertex()
        if (data != null) attach(ids.last(), data, from, to)
        ids.add(next)
      }
    }

    fun link(): AgentLinkInfo {
      var id: String? = null
      if (types[i] == T.LINK_ID) id = texts[i++]
      if (types[i] == T.LINK) {
        val info = db.destructLink(texts[i++])
        if (id != null) info.id = id
        if (types[i] == T.PIPE) {
          i++
          info.text = text()
          closed(T.PIPE)
          if (types[i] == T.SPACE) i++
        }
        return info
      }
      if (types[i] == T.START_LINK) {
        val start = texts[i++]
        val label = edgeText()
        val end = expect(T.LINK, "'EDGE_TEXT'")
        val info = db.destructLink(end, start)
        info.text = label
        if (id != null) info.id = id
        return info
      }
      fail("'LINK', 'START_LINK'")
    }

    fun vertexStatement(): List<String> {
      val from = i
      var stmt = node()
      pendingData?.let { attach(stmt.last(), it, dataFrom, dataTo) }
      var nodes = stmt
      while (true) {
        val t = types[i]
        if (t != T.LINK && t != T.START_LINK && t != T.LINK_ID) return nodes
        val info = link()
        val next = node()
        pendingData?.let { attach(next.last(), it, dataFrom, dataTo) }
        db.addLink(stmt, next, info)
        db.addEdgeMapping(next, span(from, i - 1))
        nodes = next + nodes
        stmt = next
      }
    }

    fun style(): String {
      if (!STYLE_PART[types[i]]) fail("'NODE_STRING', 'NUM', 'COLON', 'BRKT'")
      val sb = StringBuilder(texts[i++])
      while (STYLE_PART[types[i]]) sb.append(texts[i++])
      return sb.toString()
    }

    fun stylesOpt(): List<String> {
      val out = mutableListOf(style())
      while (types[i] == T.COMMA) {
        i++
        out.add(style())
      }
      return out
    }

    fun linkStyleStatement() {
      i++
      expect(T.SPACE)
      val positions = if (types[i] == T.DEFAULT) {
        listOf(texts[i++])
      } else {
        val list = mutableListOf(expect(T.NUM, "'DEFAULT'"))
        while (types[i] == T.COMMA) {
          i++
          list.add(expect(T.NUM))
        }
        list
      }
      expect(T.SPACE)
      if (types[i] != T.INTERPOLATE) {
        db.updateLink(positions, stylesOpt())
        return
      }
      i++
      expect(T.SPACE)
      val interpolate = alphaNum()
      if (types[i] == T.SPACE) {
        i++
        val styles = stylesOpt()
        db.updateLinkInterpolate(positions, interpolate)
        db.updateLink(positions, styles)
      } else {
        db.updateLinkInterpolate(positions, interpolate)
      }
    }

    fun linkTail(id: String, url: String) {
      if (types[i] != T.SPACE) {
        db.setLink(id, url)
        return
      }
      i++
      if (types[i] == T.LINK_TARGET) {
        db.setLink(id, url, texts[i++])
        return
      }
      val tooltip = expect(T.STR, "'LINK_TARGET'")
      if (types[i] == T.SPACE) {
        i++
        db.setLink(id, url, expect(T.LINK_TARGET))
      } else {
        db.setLink(id, url)
      }
      db.setTooltip(id, tooltip)
    }

    fun clickStatement() {
      val id = texts[i++]
      when (types[i]) {
        T.CALLBACKNAME -> {
          val name = texts[i++]
          val hasArgs = types[i] == T.CALLBACKARGS
          val args = if (hasArgs) texts[i++] else null
          var tooltip: String? = null
          if (types[i] == T.SPACE) {
            i++
            tooltip = expect(T.STR)
          }
          if (hasArgs) db.setClickEvent(id, name, args) else db.setClickEvent(id, name)
          if (tooltip != null) db.setTooltip(id, tooltip)
        }
        T.HREF -> {
          i++
          linkTail(id, expect(T.STR))
        }
        T.STR -> linkTail(id, texts[i++])
        else -> {
          val name = alphaNum()
          if (types[i] == T.SPACE) {
            i++
            val tooltip = expect(T.STR)
            db.setClickEvent(id, name)
            db.setTooltip(id, tooltip)
          } else {
            db.setClickEvent(id, name)
          }
        }
      }
    }

    fun header(at: Int): Frame {
      expect(T.SPACE, SEPARATORS)
      val id = textNoTags()
      var title = AgentFlowText("", "text")
      if (types[i] == T.SQS) {
        i++
        title = text()
        closed(T.SQE)
      }
      val data = if (types[i] == T.SHAPE_DATA) shapeData() else null
      if (!SEPARATOR[types[i]]) fail("$SEPARATORS, 'SHAPE_DATA'")
      return Frame(false, at, id, title, data, dataFrom, dataTo)
    }

    fun statement(): AgentDocItem {
      val t = types[i]
      return when (t) {
        T.STYLE -> {
          i++
          expect(T.SPACE)
          val id = idString()
          expect(T.SPACE)
          db.addVertex(id, style = stylesOpt())
          separator()
          AgentDocItem.Many(NO_ITEMS)
        }
        T.LINKSTYLE -> {
          linkStyleStatement()
          separator()
          AgentDocItem.Many(NO_ITEMS)
        }
        T.CLASSDEF -> {
          i++
          expect(T.SPACE)
          val id = idString()
          expect(T.SPACE)
          db.addClass(id, stylesOpt())
          separator()
          AgentDocItem.Many(NO_ITEMS)
        }
        T.CLASS -> {
          i++
          expect(T.SPACE)
          val ids = idString()
          expect(T.SPACE)
          db.setClass(ids, idString())
          separator()
          AgentDocItem.Many(NO_ITEMS)
        }
        T.CLICK -> {
          clickStatement()
          separator()
          AgentDocItem.Many(NO_ITEMS)
        }
        T.connector -> {
          val frame = header(i++)
          val sep = i++
          val id = db.addConnector(frame.id, frame.title)
          attachData(id, frame)
          db.addConnectorMapping(frame.id, span(frame.at, frame.at), span(sep, sep))
          AgentDocItem.Single(id)
        }
        T.direction_tb, T.direction_bt, T.direction_rl, T.direction_lr, T.direction_td -> {
          i++
          AgentDocItem.DirStmt(DIRECTIONS[t - T.direction_tb])
        }
        T.acc_title -> {
          i++
          val value = JsHelpers.jsTrim(expect(T.acc_title_value))
          db.setAccTitle(value)
          AgentDocItem.Single(value)
        }
        T.acc_descr -> {
          i++
          val value = JsHelpers.jsTrim(expect(T.acc_descr_value))
          db.setAccDescription(value)
          AgentDocItem.Single(value)
        }
        T.acc_descr_multiline_value -> {
          val value = JsHelpers.jsTrim(texts[i++])
          db.setAccDescription(value)
          AgentDocItem.Single(value)
        }
        else -> {
          if (!ID[t]) fail(STATEMENT_START)
          val nodes = vertexStatement()
          separator()
          AgentDocItem.Many(nodes)
        }
      }
    }

    fun document() {
      val open = ArrayList<Frame>()
      var list = mutableListOf<AgentDocItem>()
      var collect = false
      while (true) {
        val t = types[i]
        if (t == T.END) break
        when {
          t == T.end -> {
            val frame = open.removeLastOrNull() ?: break
            val at = i++
            if (frame.isGlobal) {
              db.addGlobal(list)
              list = frame.list
              collect = frame.collect
              continue
            }
            val id = db.addSubGraph(frame.id, list, frame.title)
            attachData(id, frame)
            db.addSubgraphMapping(frame.id, span(frame.at, frame.at), span(at, at))
            list = frame.list
            collect = frame.collect
            if (collect) list.add(AgentDocItem.Single(id))
          }
          t == T.SEMI || t == T.NEWLINE || t == T.SPACE || t == T.EOF -> {
            if (collect) list.add(AgentDocItem.Single(texts[i]))
            i++
          }
          t == T.COMMENT -> i++
          t == T.flow || t == T.global -> {
            val at = i++
            val frame: Frame
            if (t == T.global || SEPARATOR[types[i]]) {
              frame = Frame(t == T.global, at, null, null, null, 0, 0, list, collect)
              separator()
            } else {
              frame = header(at)
              frame.list = list
              frame.collect = collect
              i++
            }
            open.add(frame)
            list = mutableListOf()
            collect = true
          }
          else -> {
            val item = statement()
            if (collect && (item !is AgentDocItem.Many || item.values.isNotEmpty())) {
              list.add(item)
            }
          }
        }
      }
      if (open.isNotEmpty()) fail("'end'")
    }

    while (types[i] == T.SPACE || types[i] == T.NEWLINE || types[i] == T.COMMENT) i++
    expect(T.GRAPH, "'SPACE', 'NEWLINE', 'COMMENT'")
    if (types[i] == T.NODIR) {
      i++
      db.setDirection("TB")
    } else {
      val dir = expect(T.DIR, "'NODIR'")
      var t = types[i]
      if (t == T.SPACE) {
        do i++ while (types[i] == T.SPACE)
        t = types[i]
        if (t != T.NEWLINE) fail("'NEWLINE', 'SPACE'")
      } else if (t != T.SEMI && t != T.NEWLINE && t != T.COMMENT) {
        fail("'COMMENT', 'SEMI', 'NEWLINE', 'SPACE'")
      }
      i++
      db.setDirection(dir)
    }
    document()
    if (types[i] != T.END) fail(STATEMENT_START)
  }
}
