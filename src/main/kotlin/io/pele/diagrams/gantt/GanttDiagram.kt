package io.pele.diagrams.gantt

import io.pele.detect.DiagramType
import io.pele.diagrams.common.FitWidth.capWidth
import io.pele.errors.PeleError
import io.pele.errors.PeleErrorCode
import io.pele.errors.PeleErrorInfo
import io.pele.errors.syntaxError
import io.pele.svg.Accessible
import io.pele.svg.Root.svgDocument
import io.pele.svg.SvgBuilder.esc
import io.pele.svg.SvgBuilder.escText
import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.svg.Theme.resolveStyle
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
import io.pele.util.JsHelpers
import io.pele.util.JsHelpers.charCodeAt
import io.pele.util.JsHelpers.jsParseInt
import io.pele.util.JsHelpers.matchSticky
import io.pele.util.JsHelpers.matchStickyEnd
import io.pele.util.UrlSanitizer.linked
import io.pele.util.UrlSanitizer.safeUrl
import java.util.regex.Pattern
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class GanttTask(
  var id: String = "",
  var task: String = "",
  var section: String = "",
  var startTime: JsDate? = null,
  var endTime: JsDate? = null,
  var renderEndTime: JsDate? = null,
  var manualEndTime: Boolean = false,
  var processed: Boolean = false,
  var active: Boolean = false,
  var done: Boolean = false,
  var crit: Boolean = false,
  var milestone: Boolean = false,
  var vert: Boolean = false,
  var order: Int = -1,
  val classes: MutableList<String> = ArrayList(),
  var prevTaskId: String? = null,
  val rawData: String = "",
  var rawStart: String? = null,
  var rawEnd: String = "",
)

internal object GanttTokens {
  const val END = 0
  const val ERROR = 1
  const val open_directive = 2
  const val acc_title = 3
  const val acc_title_value = 4
  const val acc_descr = 5
  const val acc_descr_value = 6
  const val acc_descr_multiline_value = 7
  const val NL = 8
  const val href = 9
  const val callbackname = 10
  const val callbackargs = 11
  const val click = 12
  const val gantt = 13
  const val dateFormat = 14
  const val inclusiveEndDates = 15
  const val topAxis = 16
  const val axisFormat = 17
  const val tickInterval = 18
  const val includes = 19
  const val excludes = 20
  const val todayMarker = 21
  const val weekday_monday = 22
  const val weekday_tuesday = 23
  const val weekday_wednesday = 24
  const val weekday_thursday = 25
  const val weekday_friday = 26
  const val weekday_saturday = 27
  const val weekday_sunday = 28
  const val weekend_friday = 29
  const val weekend_saturday = 30
  const val date = 31
  const val title = 32
  const val accDescription = 33
  const val section = 34
  const val taskTxt = 35
  const val taskData = 36
  const val COLON = 37
  const val EOF = 38

  val NAMES = arrayOf(
    "\$end", "INVALID", "open_directive", "acc_title", "acc_title_value", "acc_descr",
    "acc_descr_value", "acc_descr_multiline_value", "NL", "href", "callbackname",
    "callbackargs", "click", "gantt", "dateFormat", "inclusiveEndDates", "topAxis",
    "axisFormat", "tickInterval", "includes", "excludes", "todayMarker",
    "weekday_monday", "weekday_tuesday", "weekday_wednesday", "weekday_thursday",
    "weekday_friday", "weekday_saturday", "weekday_sunday", "weekend_friday",
    "weekend_saturday", "date", "title", "accDescription", "section", "taskTxt",
    "taskData", ":", "EOF",
  )
}

internal object GanttLexer {
  private const val S_INITIAL = 0
  private const val S_acc_title = 1
  private const val S_acc_descr = 2
  private const val S_acc_descr_multiline = 3
  private const val S_href = 4
  private const val S_callbackname = 5
  private const val S_callbackargs = 6
  private const val S_click = 7

  private val RE_ACC_TITLE = Pattern.compile("accTitle\\s*:\\s*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR = Pattern.compile("accDescr\\s*:\\s*", Pattern.CASE_INSENSITIVE)
  private val RE_ACC_DESCR_ML = Pattern.compile("accDescr\\s*\\{\\s*", Pattern.CASE_INSENSITIVE)
  private val RE_HREF = Pattern.compile("href\\s+\"", Pattern.CASE_INSENSITIVE)
  private val RE_CALL = Pattern.compile("call\\s+", Pattern.CASE_INSENSITIVE)
  private val RE_CLICK = Pattern.compile("click\\s+", Pattern.CASE_INSENSITIVE)
  private val RE_EMPTY_CALL = Pattern.compile("\\(\\s*\\)")
  private val RE_WEEKDAY = Pattern.compile("weekday\\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b", Pattern.CASE_INSENSITIVE)
  private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
  private val RE_WEEKEND = Pattern.compile("weekend\\s+(?:(friday)|saturday)\\b", Pattern.CASE_INSENSITIVE)
  private val RE_DATE = Pattern.compile("\\d\\d\\d\\d-\\d\\d-\\d\\d\\b")
  private val RE_BARE_TITLE = Pattern.compile("title[^\\S\\r\\n]*(?=[\\r\\n]|$)", Pattern.CASE_INSENSITIVE)

  private val KEYWORDS: Map<Int, List<Pair<Pattern, Int>>> = hashMapOf(
    97 to listOf(
      Pattern.compile("axisFormat\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.axisFormat,
      Pattern.compile("accDescription\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.accDescription,
    ),
    103 to listOf(Pattern.compile("gantt\\b", Pattern.CASE_INSENSITIVE) to GanttTokens.gantt),
    100 to listOf(Pattern.compile("dateFormat\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.dateFormat),
    105 to listOf(
      Pattern.compile("inclusiveEndDates\\b", Pattern.CASE_INSENSITIVE) to GanttTokens.inclusiveEndDates,
      Pattern.compile("includes\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.includes,
    ),
    116 to listOf(
      Pattern.compile("topAxis\\b", Pattern.CASE_INSENSITIVE) to GanttTokens.topAxis,
      Pattern.compile("tickInterval\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.tickInterval,
      Pattern.compile("todayMarker\\s[^\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.todayMarker,
      Pattern.compile("title[^\\S\\r\\n][^\\n]+", Pattern.CASE_INSENSITIVE) to GanttTokens.title,
    ),
    101 to listOf(Pattern.compile("excludes\\s[^#\\n;]+", Pattern.CASE_INSENSITIVE) to GanttTokens.excludes),
    115 to listOf(Pattern.compile("section\\s[^\\n]+", Pattern.CASE_INSENSITIVE) to GanttTokens.section),
  )

  class TokenStream(val types: IntArray, val texts: Array<String>, val starts: IntArray)

  fun tokenize(src: String): TokenStream {
    val n = src.length
    val types = ArrayList<Int>(64)
    val texts = ArrayList<String>(64)
    val starts = ArrayList<Int>(64)
    var state = S_INITIAL
    var p = 0

    fun emit(type: Int, s: Int, e: Int) {
      types.add(type)
      texts.add(src.substring(s, e))
      starts.add(s)
      p = e
    }

    fun at(re: Pattern): Int = matchStickyEnd(re, src, p)

    fun until(ch: Char, from: Int): Int {
      val e = src.indexOf(ch, from)
      return if (e == -1) n else e
    }

    fun keyword(c: Int): Boolean {
      var e: Int
      when (c or 32) {
        97 -> {
          e = at(RE_ACC_TITLE)
          if (e >= 0) {
            state = S_acc_title
            emit(GanttTokens.acc_title, p, e)
            return true
          }
          e = at(RE_ACC_DESCR)
          if (e >= 0) {
            state = S_acc_descr
            emit(GanttTokens.acc_descr, p, e)
            return true
          }
          e = at(RE_ACC_DESCR_ML)
          if (e >= 0) {
            state = S_acc_descr_multiline
            p = e
            return true
          }
        }
        104 -> {
          e = at(RE_HREF)
          if (e >= 0) {
            state = S_href
            p = e
            return true
          }
        }
        99 -> {
          e = at(RE_CALL)
          if (e >= 0) {
            state = S_callbackname
            p = e
            return true
          }
          e = at(RE_CLICK)
          if (e >= 0) {
            state = S_click
            p = e
            return true
          }
        }
        116 -> {
          e = at(RE_BARE_TITLE)
          if (e >= 0) {
            p = e
            return true
          }
        }
        119 -> {
          val wm = matchSticky(RE_WEEKDAY, src, p)
          if (wm != null) {
            val day = DAYS.indexOf(wm.group(1).lowercase())
            emit(GanttTokens.weekday_monday + day, p, wm.end())
            return true
          }
          val wem = matchSticky(RE_WEEKEND, src, p)
          if (wem != null) {
            emit(if (wem.group(1) != null) GanttTokens.weekend_friday else GanttTokens.weekend_saturday, p, wem.end())
            return true
          }
        }
      }
      val rules = KEYWORDS[c or 32]
      if (rules != null) {
        for ((re, type) in rules) {
          e = at(re)
          if (e >= 0) {
            emit(type, p, e)
            return true
          }
        }
      }
      return false
    }

    while (true) {
      if (p >= n) {
        val type = when (state) {
          S_acc_title -> GanttTokens.acc_title_value
          S_acc_descr -> GanttTokens.acc_descr_value
          S_acc_descr_multiline -> GanttTokens.acc_descr_multiline_value
          S_href -> GanttTokens.href
          S_callbackname -> GanttTokens.callbackname
          S_callbackargs -> GanttTokens.callbackargs
          S_click -> GanttTokens.click
          else -> GanttTokens.EOF
        }
        emit(type, n, n)
        break
      }

      val c = charCodeAt(src, p)
      when (state) {
        S_INITIAL -> {
          val d = charCodeAt(src, p + 1)
          if (c == 37) {
            if (d != 37) {
              var e = until('\n', p + 1)
              while (charCodeAt(src, e) == 10) e++
              p = e
            } else if (charCodeAt(src, p + 2) == 123) {
              emit(GanttTokens.open_directive, p, p + 3)
              emit(GanttTokens.ERROR, p, p)
              return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
            } else {
              p = until('\n', p + 2)
            }
          } else if (c == 10) {
            var e = p + 1
            while (charCodeAt(src, e) == 10) e++
            emit(GanttTokens.NL, p, e)
          } else if (isSpace(c)) {
            p++
            while (p < n && isSpace(charCodeAt(src, p))) p++
          } else if (keyword(c)) {
            // handled
          } else if (c in 48..57 && at(RE_DATE) >= 0) {
            emit(GanttTokens.date, p, p + 10)
          } else if (c != 58) {
            var e = p + 1
            while (e < n) {
              val ch = charCodeAt(src, e)
              if (ch == 58 || ch == 10) break
              e++
            }
            emit(GanttTokens.taskTxt, p, e)
          } else {
            var e = p + 1
            while (e < n) {
              val ch = charCodeAt(src, e)
              if (ch == 35 || ch == 10 || ch == 59) break
              e++
            }
            emit(if (e > p + 1) GanttTokens.taskData else GanttTokens.COLON, p, e)
          }
        }
        S_acc_title, S_acc_descr -> {
          val type = if (state == S_acc_title) GanttTokens.acc_title_value else GanttTokens.acc_descr_value
          state = S_INITIAL
          emit(type, p, until('\n', p))
        }
        S_acc_descr_multiline -> if (c == 125) {
          state = S_INITIAL
          p++
        } else {
          emit(GanttTokens.acc_descr_multiline_value, p, until('}', p))
        }
        S_href -> if (c == 34) {
          state = S_INITIAL
          p++
        } else {
          emit(GanttTokens.href, p, until('"', p))
        }
        S_callbackname -> if (c == 40) {
          val e = at(RE_EMPTY_CALL)
          if (e >= 0) {
            state = S_INITIAL
            p = e
          } else {
            state = S_callbackargs
            p++
          }
        } else {
          emit(GanttTokens.callbackname, p, until('(', p))
        }
        S_callbackargs -> if (c == 41) {
          state = S_INITIAL
          p++
        } else {
          emit(GanttTokens.callbackargs, p, until(')', p))
        }
        S_click -> if (isSpace(c)) {
          state = S_INITIAL
          p++
        } else {
          var e = p + 1
          while (e < n && !isSpace(charCodeAt(src, e))) e++
          emit(GanttTokens.click, p, e)
        }
      }
    }

    types.add(GanttTokens.END)
    texts.add("")
    starts.add(n)
    return TokenStream(types.toIntArray(), texts.toTypedArray(), starts.toIntArray())
  }
}

internal object GanttParser {
  private val WEEKDAYS = arrayOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
  private const val LINE =
    "'EOF', 'SPACE', 'NL', 'weekday_monday', 'weekday_tuesday', 'weekday_wednesday', 'weekday_thursday', " +
      "'weekday_friday', 'weekday_saturday', 'weekday_sunday', 'weekend_friday', 'weekend_saturday', 'dateFormat', " +
      "'inclusiveEndDates', 'topAxis', 'axisFormat', 'tickInterval', 'excludes', 'includes', 'todayMarker', 'title', " +
      "'acc_title', 'acc_descr', 'acc_descr_multiline_value', 'section', 'taskTxt', 'click'"

  private val STARTS_LINE = IntArray(GanttTokens.EOF + 1).apply {
    for (t in GanttTokens.weekday_monday..GanttTokens.weekend_saturday) this[t] = 1
    for (t in intArrayOf(
      GanttTokens.EOF,
      GanttTokens.NL,
      GanttTokens.dateFormat,
      GanttTokens.inclusiveEndDates,
      GanttTokens.topAxis,
      GanttTokens.axisFormat,
      GanttTokens.tickInterval,
      GanttTokens.excludes,
      GanttTokens.includes,
      GanttTokens.todayMarker,
      GanttTokens.title,
      GanttTokens.acc_title,
      GanttTokens.acc_descr,
      GanttTokens.acc_descr_multiline_value,
      GanttTokens.section,
      GanttTokens.taskTxt,
      GanttTokens.click,
    )) {
      this[t] = 1
    }
  }

  fun parseGantt(src: String, db: GanttDb) {
    val tok = GanttLexer.tokenize(src)
    val types = tok.types
    val texts = tok.texts
    val starts = tok.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      val got = if (t == GanttTokens.END) "1" else GanttTokens.NAMES[t]
      throw syntaxError("gantt", src, starts[i], "Expecting $expected, got '$got'")
    }

    fun end(also: String = "") {
      val next = types[i]
      if (next !in STARTS_LINE.indices || STARTS_LINE[next] != 1) fail(LINE + also)
    }

    if (types[i] != GanttTokens.gantt) fail("'gantt'")
    i++

    while (true) {
      val t = types[i]
      val text = texts[i]
      if (t !in STARTS_LINE.indices || STARTS_LINE[t] != 1) fail(LINE)
      i++
      when (t) {
        GanttTokens.EOF -> {
          if (types[i] == GanttTokens.END) return
          end()
        }
        GanttTokens.NL -> {}
        GanttTokens.dateFormat -> {
          end()
          db.setDateFormat(text.substring(11))
        }
        GanttTokens.inclusiveEndDates -> {
          end()
          db.enableInclusiveEndDates()
        }
        GanttTokens.topAxis -> {
          end()
          db.TopAxis()
        }
        GanttTokens.axisFormat -> {
          end()
          db.setAxisFormat(text.substring(11))
        }
        GanttTokens.tickInterval -> {
          end()
          db.setTickInterval(text.substring(13))
        }
        GanttTokens.excludes -> {
          end()
          db.setExcludes(text.substring(9))
        }
        GanttTokens.includes -> {
          end()
          db.setIncludes(text.substring(9))
        }
        GanttTokens.todayMarker -> {
          end()
          db.setTodayMarker(text.substring(12))
        }
        GanttTokens.weekend_friday -> {
          end()
          db.setWeekend("friday")
        }
        GanttTokens.weekend_saturday -> {
          end()
          db.setWeekend("saturday")
        }
        GanttTokens.title -> {
          end()
          db.setDiagramTitle(text.substring(6))
        }
        GanttTokens.acc_title -> {
          if (types[i] != GanttTokens.acc_title_value) fail("'acc_title_value'")
          val value = texts[i++]
          end()
          db.setAccTitle(value.trim())
        }
        GanttTokens.acc_descr -> {
          if (types[i] != GanttTokens.acc_descr_value) fail("'acc_descr_value'")
          val value = texts[i++]
          end()
          db.setAccDescription(value.trim())
        }
        GanttTokens.acc_descr_multiline_value -> {
          end()
          db.setAccDescription(text.trim())
        }
        GanttTokens.section -> {
          end()
          db.addSection(text.substring(8))
        }
        GanttTokens.taskTxt -> {
          if (types[i] != GanttTokens.taskData) fail("'taskData'")
          val data = texts[i++]
          end()
          db.addTask(text, data)
        }
        GanttTokens.click -> {
          var name: String? = null
          var args: String? = null
          var href: String? = null
          if (types[i] == GanttTokens.callbackname) {
            name = texts[i++]
            if (types[i] == GanttTokens.callbackargs) args = texts[i++]
            if (types[i] == GanttTokens.href) {
              href = texts[i++]
              end()
            } else {
              end(if (args == null) ", 'callbackargs', 'href'" else ", 'href'")
            }
          } else if (types[i] == GanttTokens.href) {
            href = texts[i++]
            if (types[i] == GanttTokens.callbackname) {
              name = texts[i++]
              if (types[i] == GanttTokens.callbackargs) {
                args = texts[i++]
                end()
              } else {
                end(", 'callbackargs'")
              }
            } else {
              end(", 'callbackname'")
            }
          } else {
            fail("'callbackname', 'href'")
          }
          if (name != null) db.setClickEvent(text, name, args)
          if (href != null) db.setLink(text, href)
        }
        else -> {
          end()
          db.setWeekday(WEEKDAYS[t - GanttTokens.weekday_monday])
        }
      }
    }
  }
}

internal class GanttDb(private val warnFn: ((String) -> Unit)? = null) : DiagramModel {
  override val type = DiagramType.GANTT
  var title: String? = null
  var accTitle: String? = null
    private set
  var accDescr: String? = null
    private set
  var dateFormat = ""
    private set
  var axisFormat = ""
    private set
  var tickInterval: String? = null
    private set
  var todayMarker = ""
    private set
  var includes = ArrayList<String>()
    private set
  var excludes = ArrayList<String>()
    private set
  var inclusiveEndDates = false
  var topAxis = false
  var displayMode = ""
  var weekday: String? = null
    private set
  var weekend = "saturday"
    private set
  val sections = ArrayList<String>()
  val links = LinkedHashMap<String, String>()
  val tasks = ArrayList<GanttTask>()

  private val byId = HashMap<String, GanttTask>()
  private var currentSection = ""
  private var taskCount = 0
  private var lastOrder = 0
  private var lastTaskId: String? = null
  private var now = 0.0
  private var work = 0.0
  private var includeSet: Set<String> = emptySet()
  private var excludeSet: Set<String> = emptySet()
  private var excludedDays = BooleanArray(7)
  private var datedTokens = false

  fun setDateFormat(txt: String) { dateFormat = txt }
  fun enableInclusiveEndDates() { inclusiveEndDates = true }
  fun TopAxis() { topAxis = true }
  fun setAxisFormat(txt: String) { axisFormat = txt }
  fun setTickInterval(txt: String) { tickInterval = txt }
  fun setTodayMarker(txt: String) { todayMarker = txt }
  fun setIncludes(txt: String) { includes = mergeTokens(includes, txt) }
  fun setExcludes(txt: String) { excludes = mergeTokens(excludes, txt) }
  fun setWeekday(txt: String) { weekday = txt }
  fun setWeekend(startDay: String) { weekend = startDay }
  fun setDiagramTitle(txt: String) { title = txt }
  fun setAccTitle(txt: String) { accTitle = txt.trimStart() }
  fun setAccDescription(txt: String) { accDescr = RE_ACC_DESCR_NL.matcher(txt).replaceAll("\n") }

  fun addSection(txt: String) {
    currentSection = txt
    sections.add(txt)
  }

  fun addTask(descr: String, dataStr: String) {
    val rawList = (if (dataStr.startsWith(':')) dataStr.substring(1) else dataStr).split(',').toMutableList()
    val task = GanttTask(
      task = descr,
      section = currentSection,
      prevTaskId = lastTaskId,
      rawData = dataStr,
    )
    while (rawList.isNotEmpty()) {
      val m = RE_TAG.matcher(rawList[0])
      if (!m.matches()) break
      when (m.group(1)) {
        "active" -> task.active = true
        "done" -> task.done = true
        "crit" -> task.crit = true
        "milestone" -> task.milestone = true
        "vert" -> task.vert = true
      }
      rawList.removeAt(0)
    }
    if (rawList.isEmpty()) {
      throw PeleError(
        "Task \"${descr.trim()}\" needs a duration or an end date.",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "gantt"),
      )
    }
    if (rawList.size > 3) {
      throw PeleError(
        "Task \"${descr.trim()}\" has too many fields. A task takes an id, a start, and an end or duration.",
        PeleErrorCode.SEMANTIC,
        PeleErrorInfo(type = "gantt"),
      )
    }
    for (k in rawList.indices) rawList[k] = rawList[k].trim()
    if (rawList.size == 3) {
      task.id = rawList[0]
    } else {
      taskCount++
      task.id = "task$taskCount"
    }
    if (rawList.size > 1) task.rawStart = rawList[rawList.size - 2]
    task.rawEnd = rawList[rawList.size - 1]
    if (!task.vert) task.order = lastOrder++
    tasks.add(task)
    lastTaskId = task.id
    byId[task.id] = task
  }

  fun setLink(ids: String, link: String) {
    val href = safeUrl(link)
    for (id in ids.split(',')) {
      if (byId.containsKey(id)) links[id] = href
    }
    setClass(ids, "clickable")
  }

  fun setClickEvent(ids: String, _functionName: String, _functionArgs: String?) {
    setClass(ids, "clickable")
  }

  fun setClass(ids: String, className: String) {
    for (id in ids.split(',')) byId[id]?.classes?.add(className)
  }

  fun getTasks(nowMs: Double? = null): List<GanttTask> {
    now = clock(nowMs)
    work = 0.0
    includeSet = includes.toHashSet()
    excludeSet = excludes.toHashSet()
    val weekendStart = if (weekend == "friday") 5 else if (weekend == "saturday") 6 else -1
    val weekends = "weekends" in excludeSet
    excludedDays = BooleanArray(7) { day ->
      val iso = if (day == 0) 7 else day
      (weekends && weekendStart > 0 && (iso == weekendStart || iso == weekendStart + 1)) ||
        GanttDates.WEEKDAYS[day].lowercase() in excludeSet
    }
    datedTokens = includes.isNotEmpty() || !RE_NUMERIC_FORMAT.matcher(dateFormat.trim()).matches()
    for (token in excludes) {
      if (token != "weekends" && token !in DAY_NAMES) datedTokens = true
    }

    for (task in tasks) {
      task.startTime = null
      task.endTime = null
      task.renderEndTime = null
      task.processed = false
      task.manualEndTime = false
    }

    var allProcessed = compileTasks()
    var pass = 0
    while (!allProcessed && pass < 10) {
      allProcessed = compileTasks()
      pass++
    }
    return tasks
  }

  fun isInvalidDate(date: JsDate): Boolean {
    val weekday = excludedDays[date.getDay()]
    if (!datedTokens) return weekday
    val template = dateFormat.trim()
    val dateOnly = GanttDates.isoDate(date)
    var formatted: String? = dateOnly
    spend(DATED_STEP)
    if (template != "YYYY-MM-DD") {
      spend(FORMAT_STEP + template.length * 8.0)
      formatted = GanttDates.format(date, template)
    }
    fun listed(set: Set<String>): Boolean = dateOnly in set || (formatted != null && formatted in set)
    if (listed(includeSet)) return false
    return weekday || listed(excludeSet)
  }

  private fun spend(units: Double) {
    work += units
    if (work > WORK_LIMIT) {
      throw PeleError("The gantt chart takes too much work to schedule.", PeleErrorCode.LIMIT, PeleErrorInfo(type = "gantt"))
    }
  }

  private fun parseDate(str: String, template: String): JsDate? {
    spend(((template.length + 1) * (str.length + 1)).toDouble())
    return GanttDates.parseStrict(str, template, JsDate(now))
  }

  private fun today(): JsDate {
    val t = JsDate(now)
    t.setHours(0, 0, 0, 0)
    return t
  }

  private fun warn(message: () -> String) {
    warnFn?.invoke(message())
  }

  private fun compileTasks(): Boolean {
    var allProcessed = true
    for (task in tasks) {
      compileTask(task)
      allProcessed = allProcessed && task.processed
    }
    return allProcessed
  }

  private fun compileTask(task: GanttTask) {
    val start = task.rawStart
    if (start == null) {
      val previous = task.prevTaskId?.let { byId[it] }
      task.startTime = if (previous != null) previous.endTime else today()
    } else {
      val startTime = getStartDate(start)
      if (startTime != null) task.startTime = startTime
    }
    val st = task.startTime ?: return
    task.endTime = getEndDate(st, task.rawEnd)
    if (task.endTime == null) return
    task.processed = true
    task.manualEndTime = parseDate(task.rawEnd, "YYYY-MM-DD") != null
    checkTaskDates(task)
  }

  private fun references(keyword: String, list: String): List<GanttTask> {
    val found = ArrayList<GanttTask>()
    var unknown: MutableList<String>? = null
    for (id in list.split(' ')) {
      if (id.isEmpty()) continue
      val task = byId[id]
      if (task != null) found.add(task)
      else (unknown ?: ArrayList<String>().also { unknown = it }).add(id)
    }
    if (unknown != null) {
      val ids = unknown!!
      warn { "Gantt: \"$keyword\" refers to task ids that do not exist: ${ids.joinToString(", ")}." }
    }
    return found
  }

  private fun getStartDate(raw: String): JsDate? {
    val str = raw.trim()
    val template = dateFormat.trim()
    if ((template == "x" || template == "X") && RE_DIGITS.matcher(str).matches()) {
      return checked(JsDate(JsHelpers.jsNumber(str)), str)
    }
    val after = RE_AFTER.matcher(str)
    if (after.find()) {
      val refTasks = references("after", after.group(1))
      var latest: GanttTask? = null
      for (t in refTasks) {
        val et = t.endTime
        val lt = latest?.endTime
        if (latest == null || (et != null && (lt == null || et.getTime() > lt.getTime()))) {
          latest = t
        }
      }
      return if (latest != null) latest.endTime else today()
    }
    val parsed = parseDate(str, template)
    if (parsed != null) return parsed
    val date = JsDate.parseString(str)
    if (!GanttDates.isValid(date) || date.getFullYear() < -10000 || date.getFullYear() > 10000) {
      throw PeleError("Invalid date:$str", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "gantt"))
    }
    return date
  }

  private fun checked(date: JsDate, str: String): JsDate {
    if (!GanttDates.isValid(date)) {
      throw PeleError("Invalid date:$str", PeleErrorCode.SEMANTIC, PeleErrorInfo(type = "gantt"))
    }
    return date
  }

  private fun getEndDate(startTime: JsDate, raw: String): JsDate? {
    val str = raw.trim()
    val until = RE_UNTIL.matcher(str)
    if (until.find()) {
      val refTasks = references("until", until.group(1))
      var earliest: GanttTask? = null
      for (t in refTasks) {
        val st = t.startTime
        val es = earliest?.startTime
        if (earliest == null || (st != null && (es == null || st.getTime() < es.getTime()))) {
          earliest = t
        }
      }
      return if (earliest != null) earliest.startTime else today()
    }
    val template = dateFormat.trim()
    val parsed = parseDate(str, template)
    if (parsed != null) return if (inclusiveEndDates) GanttDates.addDays(parsed, 1) else parsed

    val (value, unit) = parseDuration(str)
    if (value.isNaN()) {
      warn { "Gantt: \"$str\" is neither a date in the \"$template\" format nor a duration such as \"3d\", so the task gets no duration." }
      return JsDate(startTime)
    }
    val end = GanttDates.add(startTime, value, unit)
    return if (GanttDates.isValid(end)) end else JsDate(startTime)
  }

  private fun checkTaskDates(task: GanttTask) {
    if (excludes.isEmpty() || task.manualEndTime) return
    val cursor = GanttDates.addDays(task.startTime!!, 1)
    val endTime = JsDate(task.endTime!!)
    val maxEndTime = GanttDates.addDays(endTime, 10000).getTime()
    var invalid = false
    var renderEndTime: Double? = null
    while (cursor.getTime() <= endTime.getTime()) {
      spend(DAY_STEP)
      if (!invalid) renderEndTime = endTime.getTime()
      invalid = isInvalidDate(cursor)
      if (invalid) {
        endTime.setDate(endTime.getDate() + 1)
        if (endTime.getTime() > maxEndTime) {
          throw PeleError(
            "Failed to find a valid date that was not excluded by `excludes` after 10,000 iterations.",
            PeleErrorCode.SEMANTIC,
            PeleErrorInfo(type = "gantt"),
          )
        }
      }
      cursor.setDate(cursor.getDate() + 1)
    }
    task.endTime = endTime
    task.renderEndTime = renderEndTime?.let { JsDate(it) }
  }

  companion object {
    private val RE_NUMERIC_FORMAT = Pattern.compile("^[YMDHhmsSZXx\\-/.:, T]*$")
    private val RE_TAG = Pattern.compile("^\\s*(active|done|crit|milestone|vert)\\s*$")
    private val RE_AFTER = Pattern.compile("^after\\s+([\\d\\w- ]+)")
    private val RE_UNTIL = Pattern.compile("^until\\s+([\\d\\w- ]+)")
    private val RE_DURATION = Pattern.compile("^(\\d+(?:\\.\\d+)?)([Mdhmswy]|ms)$")
    private val RE_TOKEN_SPLIT = Pattern.compile("[\\s,]+")
    private val RE_DIGITS = Pattern.compile("^\\d+$")
    private val RE_ACC_DESCR_NL = Pattern.compile("\\n\\s+")
    private val DAY_NAMES = GanttDates.WEEKDAYS.map { it.lowercase() }.toHashSet()

    private const val WORK_LIMIT = 4e8
    private const val DAY_STEP = 400.0
    private const val DATED_STEP = 200.0
    private const val FORMAT_STEP = 400.0

    fun clock(now: Long?): Double {
      val given = now?.toDouble() ?: Double.NaN
      return if (given.isFinite()) given else System.currentTimeMillis().toDouble()
    }

    fun clock(now: Double?): Double {
      val given = now ?: Double.NaN
      return if (given.isFinite()) given else System.currentTimeMillis().toDouble()
    }

    fun parseDuration(str: String): Pair<Double, String> {
      val m = RE_DURATION.matcher(str.trim())
      return if (m.matches()) Pair(JsHelpers.jsParseFloat(m.group(1)), m.group(2)) else Pair(Double.NaN, "ms")
    }

    private fun mergeTokens(existing: List<String>, txt: String): ArrayList<String> {
      val merged = LinkedHashSet<String>(existing)
      for (token in txt.lowercase().split(RE_TOKEN_SPLIT)) {
        if (token.isNotEmpty()) merged.add(token)
      }
      return ArrayList(merged)
    }
  }
}

internal object GanttDiagram : Diagram<GanttDb> {
  override val type = DiagramType.GANTT

  private const val WIDTH = 800.0
  private const val MIN_PLOT = 240.0
  private const val LABEL_GAP = 8.0
  private val RE_BREAK = Pattern.compile("<br\\s*/?>", Pattern.CASE_INSENSITIVE)

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): GanttDb {
    val db = GanttDb()
    if (!title.isNullOrEmpty()) db.title = title
    val ganttCfg = config["gantt"] as? Map<*, *>
    val mode = ganttCfg?.get("displayMode")
    if (mode is String) db.displayMode = mode
    GanttParser.parseGantt(source, db)
    return db
  }

  private fun setting(config: Config, key: String, minVal: Double, maxVal: Double): Double? {
    val value = (config["gantt"] as? Map<*, *>)?.get(key)
    return if (value is Number && value.toDouble().isFinite()) {
      min(maxVal, max(minVal, value.toDouble()))
    } else {
      null
    }
  }

  private fun textCfg(config: Config, key: String): String? {
    val value = (config["gantt"] as? Map<*, *>)?.get(key)
    return value as? String
  }

  private fun flagCfg(config: Config, key: String): Boolean =
    (config["gantt"] as? Map<*, *>)?.get(key) == true

  private fun oneLine(raw: String, measurer: TextMeasurer, size: Double): Label {
    val label = layoutLabel(RE_BREAK.matcher(raw).replaceAll(" "), false, measurer, size, 4000.0)
    if (label.lines.size <= 1) return label
    return Label(
      lines = listOf(label.lines[0]),
      widths = listOf(label.widths[0]),
      heights = null,
      width = label.widths[0],
      height = label.lineHeight,
      lineHeight = label.lineHeight,
      size = label.size,
    )
  }

  private fun scheduled(task: GanttTask): Boolean {
    val st = task.startTime?.getTime() ?: Double.NaN
    val et = task.endTime?.getTime() ?: Double.NaN
    return st.isFinite() && et.isFinite()
  }

  private fun packRows(tasks: List<GanttTask>, offset: Int, rowOf: MutableMap<GanttTask, Int>): Int {
    val sorted = tasks.filter(::scheduled).sortedWith { a, b ->
      val cmp = a.startTime!!.getTime().compareTo(b.startTime!!.getTime())
      if (cmp != 0) cmp else a.order.compareTo(b.order)
    }
    val free = ArrayList<Double>()
    for (task in sorted) {
      val start = task.startTime!!.getTime()
      var row = 0
      while (row < free.size && start < free[row]) row++
      val et = task.endTime!!.getTime()
      if (row == free.size) free.add(et) else free[row] = et
      rowOf[task] = offset + row
    }
    var rows = free.size
    for (task in tasks) {
      if (!rowOf.containsKey(task)) rowOf[task] = offset + rows++
    }
    return max(rows, 1)
  }

  private class Bar(
    val task: GanttTask,
    val label: Label,
    val row: Int,
    val x0: Double,
    val x1: Double,
    val labelX: Double,
    val inside: Boolean,
  )

  override fun render(model: GanttDb, config: Config, options: RenderOptions): Rendered {
    val size = options.fontSize ?: 16.0
    val measurer = options.measurer ?: PeleMetricsMeasurer
    val pad = options.padding ?: 8.0
    val now = GanttDb.clock(options.nowEpochMs)

    val labelSize = setting(config, "fontSize", 4.0, 72.0) ?: JsHelpers.jsRound(size * 0.8125)
    val sectionSize = setting(config, "sectionFontSize", 4.0, 72.0) ?: labelSize
    val tickSize = JsHelpers.jsRoundLong(size * 0.75).toInt()
    val barHeight = setting(config, "barHeight", 4.0, 400.0) ?: JsHelpers.jsRound(labelSize * 1.85)
    val barGap = setting(config, "barGap", 0.0, 400.0) ?: JsHelpers.jsRound(barHeight / 4.0)
    val rowHeight = barHeight + barGap
    val sectionStyles = JsHelpers.jsRoundLong(setting(config, "numberSectionStyles", 1.0, 1000.0) ?: 4.0).toInt()
    val compact = model.displayMode == "compact"
    val topAxis = model.topAxis || flagCfg(config, "topAxis")

    val tasks = model.getTasks(now)
    val rowTasks = tasks.filter { !it.vert }
    val verts = tasks.filter { it.vert && scheduled(it) }

    val categories = LinkedHashMap<String, Int>()
    for (task in rowTasks) {
      if (!categories.containsKey(task.section)) categories[task.section] = categories.size
    }

    val rowOf = HashMap<GanttTask, Int>()
    val rowSection = ArrayList<String>()
    if (compact) {
      val groups = LinkedHashMap<String, MutableList<GanttTask>>()
      for (task in rowTasks) {
        groups.getOrPut(task.section) { ArrayList() }.add(task)
      }
      for ((section, group) in groups) {
        val rows = packRows(group, rowSection.size, rowOf)
        for (i in 0 until rows) rowSection.add(section)
      }
    } else {
      for (task in rowTasks) {
        rowOf[task] = rowSection.size
        rowSection.add(task.section)
      }
    }
    val rowCount = rowSection.size

    var start = Double.POSITIVE_INFINITY
    var stop = Double.NEGATIVE_INFINITY
    for (task in tasks) {
      if (!scheduled(task)) continue
      start = min(start, task.startTime!!.getTime())
      stop = max(stop, task.endTime!!.getTime())
    }
    val hasPlot = start <= stop

    val title = layoutLabel(model.title, false, measurer, size, 4000.0, TextStyle.BOLD)
    val titleHeight = if (title.height > 0.0) title.height + 16.0 else 0.0

    if (!hasPlot) {
      val width = ceil(max(title.width, 1.0) + 2.0 * pad).toInt()
      val height = ceil(max(title.height, 1.0) + 2.0 * pad).toInt()
      val content = labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"")
      return Rendered(svgDocument("gantt", width, height, size, options, Accessible(model.accTitle, model.accDescr), content), width, height, mutableListOf())
    }

    val sectionLabels = HashMap<String, Label>()
    var sectionWidth = 0.0
    for (section in categories.keys) {
      val label = layoutLabel(section, false, measurer, sectionSize, 180.0)
      sectionLabels[section] = label
      sectionWidth = max(sectionWidth, label.width)
    }

    val axisFormat = model.axisFormat.ifEmpty {
      if (model.dateFormat == "D") "%d" else (textCfg(config, "axisFormat") ?: "%Y-%m-%d")
    }
    fun tickLabel(t: Double): String = GanttAxis.timeFormat(axisFormat, JsDate(t))
    val sampleWidth = max(measurer.width(tickLabel(start), tickSize.toDouble(), 0), measurer.width(tickLabel(stop), tickSize.toDouble(), 0))

    val left = pad + (setting(config, "leftPadding", 0.0, 2000.0) ?: max(if (sectionWidth > 0.0) sectionWidth + 24.0 else 0.0, sampleWidth / 2.0))
    val rightPadding = setting(config, "rightPadding", 0.0, 2000.0) ?: max(16.0, sampleWidth / 2.0)
    val target = capWidth(options, setting(config, "useWidth", 100.0, 20000.0) ?: WIDTH, 280.0)
    val plotWidth = max(MIN_PLOT, target - left - rightPadding - pad)
    val right = left + plotWidth
    val scale = if (stop > start) plotWidth / (stop - start) else 0.0
    fun xAt(t: Double): Double = if (scale == 0.0) left + plotWidth / 2.0 else left + (t - start) * scale

    val tickHeight = JsHelpers.jsRound(tickSize * 1.75)
    val topPadding = setting(config, "topPadding", 0.0, 2000.0)
    val gridStart = setting(config, "gridLineStartPadding", 0.0, 2000.0)
    val headHeight = pad + titleHeight + (if (topAxis) tickHeight else 0.0)
    val plotTop = max(headHeight, topPadding ?: 0.0)
    val gridLead = if (topPadding != null && gridStart != null) {
      max(0.0, min(topPadding - gridStart, plotTop - headHeight))
    } else {
      0.0
    }
    val plotHeight = max(rowCount, 1) * rowHeight
    val plotBottom = plotTop + plotHeight

    val bars = ArrayList<Bar>(rowTasks.size)
    var extent = right + rightPadding
    for (task in rowTasks) {
      val label = oneLine(task.task, measurer, labelSize)
      val row = rowOf.getValue(task)
      if (!scheduled(task)) {
        val labelX = left + LABEL_GAP + label.width / 2.0
        extent = max(extent, labelX + label.width / 2.0)
        bars.add(Bar(task, label, row, Double.NaN, Double.NaN, labelX, false))
        continue
      }
      var x0 = xAt(task.startTime!!.getTime())
      val renderEnd = (task.renderEndTime ?: task.endTime!!).getTime()
      var x1 = max(xAt(renderEnd), x0 + (if (task.milestone) 0.0 else 2.0))
      if (task.milestone) {
        val mid = x0 + (xAt(task.endTime!!.getTime()) - x0) / 2.0
        x0 = mid - barHeight / 2.0
        x1 = mid + barHeight / 2.0
      }
      val inside = !task.milestone && label.width + 2.0 * LABEL_GAP <= x1 - x0
      var labelX = (x0 + x1) / 2.0
      if (!inside) {
        val fitsRight = x1 + LABEL_GAP + label.width <= right + rightPadding
        val fitsLeft = x0 - LABEL_GAP - label.width >= left
        labelX = if (fitsRight || !fitsLeft) x1 + LABEL_GAP + label.width / 2.0 else x0 - LABEL_GAP - label.width / 2.0
        extent = max(extent, labelX + label.width / 2.0)
      }
      bars.add(Bar(task, label, row, x0, x1, labelX, inside))
    }

    val interval = model.tickInterval?.ifEmpty { null } ?: textCfg(config, "tickInterval") ?: ""
    val weekday = model.weekday ?: textCfg(config, "weekday") ?: "sunday"
    val count = max(2, min(10, floor(plotWidth / (sampleWidth + 24.0)).toInt()))
    val ticks = GanttAxis.intervalTicks(interval, weekday, start, stop, ceil(plotWidth / 3.0).toInt())
      ?: GanttAxis.autoTicks(start, stop, count)

    val grid = StringBuilder()
    val axisBottom = StringBuilder()
    val axisTop = StringBuilder()
    var lastRight = Double.NEGATIVE_INFINITY
    var lastLabel = ""
    val bottomY = plotBottom + tickHeight / 2.0 + 2.0
    val topY = plotTop - gridLead - tickHeight / 2.0 - 2.0
    for (t in ticks) {
      val tx = xAt(t)
      grid.append("M${num(tx)},${num(plotTop - gridLead)}V${num(plotBottom)}")
      val label = tickLabel(t)
      val w = measurer.width(label, tickSize.toDouble(), 0)
      if (tx - w / 2.0 < lastRight + 8.0 || label == lastLabel) continue
      lastRight = tx + w / 2.0
      lastLabel = label
      extent = max(extent, lastRight)
      val body = "text-anchor=\"middle\">${esc(label)}</text>"
      axisBottom.append("<text x=\"${num(tx)}\" y=\"${num(bottomY + tickSize * 0.35)}\" $body")
      if (topAxis) axisTop.append("<text x=\"${num(tx)}\" y=\"${num(topY + tickSize * 0.35)}\" $body")
    }

    val vertLines = StringBuilder()
    val vertLabels = StringBuilder()
    val vertEnds = ArrayList<Double>()
    val vertTop = plotBottom + tickHeight + 4.0
    val vertLine = JsHelpers.jsRound(labelSize * 1.5)
    for (task in verts.sortedBy { it.startTime!!.getTime() }) {
      val vx = xAt(task.startTime!!.getTime())
      val label = oneLine(task.task, measurer, labelSize)
      val cx = max(pad + label.width / 2.0, vx)
      var line = 0
      while (line < vertEnds.size && cx - label.width / 2.0 < vertEnds[line] + 8.0) line++
      val endX = cx + label.width / 2.0
      if (line == vertEnds.size) vertEnds.add(endX) else vertEnds[line] = endX
      extent = max(extent, endX)
      vertLines.append("<path class=\"pele-vert\" data-id=\"${escText(task.id)}\" d=\"M${num(vx)},${num(plotTop - gridLead)}V${num(plotBottom)}\"/>")
      vertLabels.append(labelSvg(label, cx, vertTop + line * vertLine + vertLine / 2.0, " class=\"pele-vert-label\" data-id=\"${escText(task.id)}\""))
    }

    val width = ceil(max(extent, pad + title.width) + pad).toInt()
    val height = ceil(plotBottom + tickHeight + (if (vertEnds.isNotEmpty()) 4.0 + vertEnds.size * vertLine else 0.0) + pad).toInt()

    val bands = StringBuilder()
    val sectionOut = StringBuilder()
    var row = 0
    while (row < rowCount) {
      val section = rowSection[row]
      var end = row + 1
      while (end < rowCount && rowSection[end] == section) end++
      val index = categories.getValue(section) % sectionStyles
      val y = plotTop + row * rowHeight
      val h = (end - row) * rowHeight
      if (categories.size > 1 || section.isNotEmpty()) {
        val fill = if (index % 2 == 0) "var(--_s)" else "none"
        bands.append("<rect class=\"pele-section pele-section-$index\" x=\"0\" y=\"${num(y)}\" width=\"$width\" height=\"${num(h)}\" fill=\"$fill\"/>")
      }
      val label = sectionLabels.getValue(section)
      sectionOut.append(labelSvg(label, pad + 8.0 + label.width / 2.0, y + h / 2.0, " class=\"pele-section-label\" data-id=\"${escText(section)}\"", options.icons))
      row = end
    }

    val excluded = StringBuilder()
    if ((model.excludes.isNotEmpty() || model.includes.isNotEmpty()) && GanttDates.add(JsDate(start), 6.0, "y").getTime() > stop) {
      var from: JsDate? = null
      var to: JsDate? = null
      fun flush() {
        val f = from
        val t = to
        if (f == null || t == null) return
        val dayStart = JsDate(f)
        dayStart.setHours(0, 0, 0, 0)
        val dayEnd = JsDate(t)
        dayEnd.setHours(23, 59, 59, 999)
        val ex0 = max(left, xAt(dayStart.getTime()))
        val ex1 = min(right, xAt(dayEnd.getTime()))
        if (ex1 > ex0) {
          excluded.append("<rect x=\"${num(ex0)}\" y=\"${num(plotTop)}\" width=\"${num(ex1 - ex0)}\" height=\"${num(plotHeight)}\"/>")
        }
        from = null
        to = null
      }
      var day = JsDate(start)
      while (day.getTime() <= stop) {
        if (model.isInvalidDate(day)) {
          if (from == null) from = day
          to = day
        } else {
          flush()
        }
        day = GanttDates.addDays(day, 1)
      }
      flush()
    }

    val links = ArrayList<LinkInfo>()
    val tasksOut = StringBuilder()
    for (bar in bars) {
      val task = bar.task
      val cy = plotTop + bar.row * rowHeight + rowHeight / 2.0
      val state = if (task.active) "active" else if (task.done) "done" else ""
      val classes = StringBuilder("pele-task")
      if (state.isNotEmpty()) classes.append(" pele-").append(state)
      if (task.crit) classes.append(" pele-crit")
      if (task.milestone) classes.append(" pele-milestone")
      if ("clickable" in task.classes) classes.append(" pele-clickable")

      val shape: String
      var textFill = ""
      if (bar.x0.isNaN()) {
        classes.append(" pele-unscheduled")
        textFill = " fill=\"var(--_m)\""
        shape = ""
      } else {
        val color = if (task.crit) Theme.CRITICAL else "var(--_c)"
        val paint = when (state) {
          "done" -> "fill=\"var(--_a)\""
          "active" -> "fill=\"$color\" fill-opacity=\"0.25\""
          else -> "fill=\"$color\""
        }
        val stroke = "stroke=\"${if (state == "done" && !task.crit) "var(--_b)" else color}\""
        shape = if (task.milestone) {
          val cx = (bar.x0 + bar.x1) / 2.0
          val r = barHeight / 2.0
          "<path d=\"M${num(cx)},${num(cy - r)}L${num(cx + r)},${num(cy)}L${num(cx)},${num(cy + r)}L${num(cx - r)},${num(cy)}Z\" $paint $stroke stroke-linejoin=\"round\"/>"
        } else {
          "<rect x=\"${num(bar.x0)}\" y=\"${num(cy - barHeight / 2.0)}\" width=\"${num(bar.x1 - bar.x0)}\" height=\"${num(barHeight)}\" $paint $stroke${Theme.ROUNDED}/>"
        }
        if (bar.inside) {
          if (state.isEmpty()) textFill = " fill=\"var(--_bg)\""
        } else if (state == "done") {
          textFill = " fill=\"var(--_m)\""
        }
      }

      var body = shape + labelSvg(bar.label, bar.labelX, cy, " class=\"pele-label\"$textFill")
      val url = model.links[task.id]
      if (url != null) body = linked(body, url, task.id, links, options)
      tasksOut.append("<g class=\"$classes\" data-id=\"${escText(task.id)}\">$body</g>")
    }

    var today = ""
    if (model.todayMarker != "off" && now >= start && now <= stop && stop > start) {
      val tx = xAt(now)
      val top = plotTop - gridLead
      val style = if (model.todayMarker.isNotEmpty()) resolveStyle(model.todayMarker.split(',')).line else ""
      today = "<g class=\"pele-today\"><path d=\"M${num(tx)},${num(top)}V${num(plotBottom)}\" fill=\"none\" stroke=\"var(--_c)\" stroke-width=\"2\"$style/>" +
        (if (style.isNotEmpty()) "" else "<path d=\"M${num(tx - 4.0)},${num(top - 5.0)}H${num(tx + 4.0)}L${num(tx)},${num(top + 1.0)}Z\" fill=\"var(--_c)\"/>") +
        "</g>"
    }

    val axisLine = "M${num(left)},${num(plotBottom)}H${num(right)}" +
      (if (topAxis) "M${num(left)},${num(plotTop - gridLead)}H${num(right)}" else "")
    val content = labelSvg(title, width / 2.0, pad + title.height / 2.0, " class=\"pele-title\" font-weight=\"var(--_tw)\"") +
      (if (bands.isNotEmpty()) "<g class=\"pele-sections\">$bands</g>" else "") +
      (if (excluded.isNotEmpty()) "<g class=\"pele-excluded\" fill=\"var(--_a)\">$excluded</g>" else "") +
      "<g class=\"pele-grid\" fill=\"none\"><path d=\"$grid\" stroke=\"var(--_b)\" stroke-dasharray=\"1 3\"/><path d=\"$axisLine\" stroke=\"var(--_b)\"/></g>" +
      (if (vertLines.isNotEmpty()) "<g class=\"pele-verts\" fill=\"none\" stroke=\"var(--_l)\" stroke-width=\"1.5\" stroke-dasharray=\"4 3\">$vertLines</g>" else "") +
      today +
      "<g class=\"pele-tasks\" font-size=\"${num(labelSize)}\">$tasksOut</g>" +
      "<g class=\"pele-section-labels\" font-size=\"${num(sectionSize)}\">$sectionOut</g>" +
      "<g class=\"pele-axis\" font-size=\"$tickSize\" fill=\"var(--_m)\">$axisBottom$axisTop</g>" +
      (if (vertLabels.isNotEmpty()) "<g class=\"pele-vert-labels\" font-size=\"${num(labelSize)}\">$vertLabels</g>" else "")

    return Rendered(svgDocument("gantt", width, height, size, options, Accessible(model.accTitle, model.accDescr), content), width, height, links)
  }
}
