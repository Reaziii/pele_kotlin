package io.pele.diagrams.gantt

import io.pele.util.JsHelpers
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.truncate

/**
 * Mirrors ECMAScript `Date` semantics (including proleptic Gregorian calendar, local timezone arithmetic,
 * NaN invalid-date handling, overflow normalization, and UTC helpers).
 */
internal class JsDate(ms: Double) {
  private var millis: Double = clip(ms)

  constructor(other: JsDate) : this(other.millis)

  constructor(
    year: Int,
    month: Int,
    day: Int = 1,
    hours: Int = 0,
    minutes: Int = 0,
    seconds: Int = 0,
    ms: Int = 0,
  ) : this(localMillis(if (year in 0..99) year + 1900 else year, month, day, hours, minutes, seconds, ms, legacyYear = false))

  private fun cal(): GregorianCalendar {
    val c = GregorianCalendar(TimeZone.getDefault(), Locale.US)
    c.gregorianChange = Date(Long.MIN_VALUE)
    c.isLenient = true
    c.timeInMillis = millis.toLong()
    return c
  }

  private fun updateFromCal(c: GregorianCalendar): Double {
    millis = clip(c.timeInMillis.toDouble())
    return millis
  }

  fun isValidDate(): Boolean = !millis.isNaN()

  fun getTime(): Double = millis

  fun setTime(ms: Double): Double {
    millis = clip(ms)
    return millis
  }

  fun getFullYear(): Int {
    if (millis.isNaN()) return 0
    val c = cal()
    val y = c.get(Calendar.YEAR)
    return if (c.get(Calendar.ERA) == GregorianCalendar.BC) 1 - y else y
  }

  fun getMonth(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.MONTH)

  fun getDate(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.DAY_OF_MONTH)

  fun getDay(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.DAY_OF_WEEK) - 1

  fun getHours(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.HOUR_OF_DAY)

  fun getMinutes(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.MINUTE)

  fun getSeconds(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.SECOND)

  fun getMilliseconds(): Int = if (millis.isNaN()) 0 else cal().get(Calendar.MILLISECOND)

  fun getUTCSeconds(): Int {
    if (millis.isNaN()) return 0
    val c = GregorianCalendar(UTC_TZ, Locale.US)
    c.gregorianChange = Date(Long.MIN_VALUE)
    c.timeInMillis = millis.toLong()
    return c.get(Calendar.SECOND)
  }

  fun getTimezoneOffset(): Int {
    if (millis.isNaN()) return 0
    return -(TimeZone.getDefault().getOffset(millis.toLong()) / 60_000)
  }

  fun setHours(h: Int, m: Int = getMinutes(), s: Int = getSeconds(), ms: Int = getMilliseconds()) {
    if (millis.isNaN()) return
    val c = cal()
    val year = getFullYear()
    val month = c.get(Calendar.MONTH)
    val day = c.get(Calendar.DAY_OF_MONTH)
    millis = localMillisExact(year, month, day, h, m, s, ms)
  }

  fun setDate(d: Int) {
    if (millis.isNaN()) return
    val c = cal()
    val h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    val s = c.get(Calendar.SECOND)
    val ms = c.get(Calendar.MILLISECOND)
    val year = getFullYear()
    val month = c.get(Calendar.MONTH)
    millis = localMillisExact(year, month, d, h, m, s, ms)
  }

  fun setMonth(month: Int, day: Int = getDate()) {
    if (millis.isNaN()) return
    val c = cal()
    val year = getFullYear()
    val h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    val s = c.get(Calendar.SECOND)
    val ms = c.get(Calendar.MILLISECOND)
    millis = localMillisExact(year, month, day, h, m, s, ms)
  }

  fun setFullYear(year: Int, month: Int = getMonth(), day: Int = getDate()) {
    if (millis.isNaN()) return
    val c = cal()
    val h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    val s = c.get(Calendar.SECOND)
    val ms = c.get(Calendar.MILLISECOND)
    millis = localMillisExact(year, month, day, h, m, s, ms)
  }

  companion object {
    private val UTC_TZ = TimeZone.getTimeZone("UTC")
    private const val MAX_TIME = 8.64e15

    fun clip(ms: Double): Double {
      if (ms.isNaN() || ms.isInfinite() || abs(ms) > MAX_TIME) return Double.NaN
      val t = truncate(ms)
      return if (t == 0.0) 0.0 else t
    }

    fun localExact(
      year: Int,
      month: Int,
      day: Int = 1,
      hours: Int = 0,
      minutes: Int = 0,
      seconds: Int = 0,
      ms: Int = 0,
    ): JsDate = JsDate(localMillisExact(year, month, day, hours, minutes, seconds, ms))

    private fun localMillis(
      year: Int,
      month: Int,
      day: Int,
      hours: Int,
      minutes: Int,
      seconds: Int,
      ms: Int,
      legacyYear: Boolean,
    ): Double {
      val y = if (legacyYear && year in 0..99) year + 1900 else year
      return localMillisExact(y, month, day, hours, minutes, seconds, ms)
    }

    fun localMillisExact(
      year: Int,
      month: Int,
      day: Int = 1,
      hours: Int = 0,
      minutes: Int = 0,
      seconds: Int = 0,
      ms: Int = 0,
    ): Double {
      val c = GregorianCalendar(TimeZone.getDefault(), Locale.US)
      c.gregorianChange = Date(Long.MIN_VALUE)
      c.isLenient = true
      c.clear()
      // Start at year 1970? No, set year directly (handling BC proleptically)
      c.set(Calendar.ERA, GregorianCalendar.AD)
      c.set(Calendar.YEAR, year)
      c.set(Calendar.MONTH, month)
      c.set(Calendar.DAY_OF_MONTH, day)
      c.set(Calendar.HOUR_OF_DAY, hours)
      c.set(Calendar.MINUTE, minutes)
      c.set(Calendar.SECOND, seconds)
      c.set(Calendar.MILLISECOND, ms)
      return clip(c.timeInMillis.toDouble())
    }

    fun utcMillis(
      year: Int,
      month: Int,
      day: Int = 1,
      hours: Int = 0,
      minutes: Int = 0,
      seconds: Int = 0,
      ms: Int = 0,
    ): Double {
      val c = GregorianCalendar(UTC_TZ, Locale.US)
      c.gregorianChange = Date(Long.MIN_VALUE)
      c.isLenient = true
      c.clear()
      c.set(Calendar.ERA, GregorianCalendar.AD)
      c.set(Calendar.YEAR, year)
      c.set(Calendar.MONTH, month)
      c.set(Calendar.DAY_OF_MONTH, day)
      c.set(Calendar.HOUR_OF_DAY, hours)
      c.set(Calendar.MINUTE, minutes)
      c.set(Calendar.SECOND, seconds)
      c.set(Calendar.MILLISECOND, ms)
      return clip(c.timeInMillis.toDouble())
    }

    private val RE_ISO = Pattern.compile(
      "^([+-]?\\d{4,6})(?:-(\\d{2})(?:-(\\d{2}))?)?" +
        "(?:T(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,3})\\d*)?)?" +
        "(Z|([+-])(\\d{2}):?(\\d{2}))?)?$",
    )
    private val RE_YMD_SLASH = Pattern.compile("^(\\d{4})[/-](\\d{1,2})[/-](\\d{1,2})(?:[T\\s](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$")
    private val RE_MDY_SLASH = Pattern.compile("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{2,4})$")

    fun parseString(raw: String): JsDate {
      val s = raw.trim()
      if (s.isEmpty()) return JsDate(Double.NaN)
      val iso = RE_ISO.matcher(s)
      if (iso.matches()) {
        val year = iso.group(1).toIntOrNull() ?: return JsDate(Double.NaN)
        val monthStr = iso.group(2)
        val dayStr = iso.group(3)
        val month = if (monthStr != null) (monthStr.toInt() - 1) else 0
        val day = dayStr?.toInt() ?: 1
        if (month !in 0..11 || day !in 1..31) return JsDate(Double.NaN)
        val hhStr = iso.group(4)
        if (hhStr == null) {
          // Date-only ISO strings are UTC in ECMAScript.
          return JsDate(utcMillis(year, month, day, 0, 0, 0, 0))
        }
        val hh = hhStr.toInt()
        val mm = iso.group(5).toInt()
        val ss = iso.group(6)?.toInt() ?: 0
        val msRaw = iso.group(7)
        val ms = if (msRaw == null) 0 else msRaw.padEnd(3, '0').toInt()
        if (hh > 24 || mm > 59 || ss > 59) return JsDate(Double.NaN)
        val tz = iso.group(8)
        return if (tz == null) {
          // No timezone -> local time in ECMAScript
          localExact(year, month, day, hh, mm, ss, ms)
        } else if (tz == "Z") {
          JsDate(utcMillis(year, month, day, hh, mm, ss, ms))
        } else {
          val sign = if (iso.group(9) == "-") -1 else 1
          val offH = iso.group(10).toInt()
          val offM = iso.group(11).toInt()
          val offsetMs = sign * (offH * 60 + offM) * 60_000
          JsDate(utcMillis(year, month, day, hh, mm, ss, ms) - offsetMs)
        }
      }
      val ymd = RE_YMD_SLASH.matcher(s)
      if (ymd.matches()) {
        val y = ymd.group(1).toInt()
        val m = ymd.group(2).toInt() - 1
        val d = ymd.group(3).toInt()
        val hh = ymd.group(4)?.toInt() ?: 0
        val mm = ymd.group(5)?.toInt() ?: 0
        val ss = ymd.group(6)?.toInt() ?: 0
        if (m !in 0..11 || d !in 1..31) return JsDate(Double.NaN)
        return localExact(y, m, d, hh, mm, ss, 0)
      }
      val mdy = RE_MDY_SLASH.matcher(s)
      if (mdy.matches()) {
        val m = mdy.group(1).toInt() - 1
        val d = mdy.group(2).toInt()
        var y = mdy.group(3).toInt()
        if (mdy.group(3).length == 2) y += if (y > 68) 1900 else 2000
        if (m !in 0..11 || d !in 1..31) return JsDate(Double.NaN)
        return localExact(y, m, d, 0, 0, 0, 0)
      }
      // Fallback RFC2822 / Month name formats via DateTimeFormatter / SimpleDateFormat
      for (fmt in FALLBACK_FORMATS) {
        try {
          val sdf = java.text.SimpleDateFormat(fmt, Locale.US)
          sdf.isLenient = false
          val parsed = sdf.parse(s) ?: continue
          return JsDate(parsed.time.toDouble())
        } catch (_: Exception) {
        }
      }
      return JsDate(Double.NaN)
    }

    private val FALLBACK_FORMATS = arrayOf(
      "EEE, dd MMM yyyy HH:mm:ss Z",
      "EEE MMM dd yyyy HH:mm:ss 'GMT'Z",
      "dd MMM yyyy HH:mm:ss Z",
      "dd MMM yyyy HH:mm:ss",
      "dd MMM yyyy",
      "MMM dd, yyyy HH:mm:ss",
      "MMM dd, yyyy",
      "MMMM dd, yyyy",
      "MMM dd yyyy",
      "MMMM dd yyyy",
      "yyyy MMM dd",
    )
  }
}

internal object GanttDates {
  val MONTHS = arrayOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
  )
  val WEEKDAYS = arrayOf(
    "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
  )

  private const val DAY = 86_400_000.0
  private const val WEEK = 7.0 * DAY
  private const val DEFAULT_FORMAT = "YYYY-MM-DDTHH:mm:ssZ"

  fun isValid(date: JsDate): Boolean = !date.getTime().isNaN()

  private fun pad(value: Int, length: Int): String {
    val s = value.toString()
    return if (s.length >= length) s else "0".repeat(length - s.length) + s
  }

  private fun ordinal(n: Int): String {
    val s = arrayOf("th", "st", "nd", "rd")
    val v = n % 100
    val idx1 = (v - 20) % 10
    val suffix = (if (idx1 in s.indices) s[idx1] else null) ?: (if (v in s.indices) s[v] else null) ?: s[0]
    return "$n$suffix"
  }

  private fun utcOffset(date: JsDate): Int {
    val raw = JsHelpers.jsRoundLong(date.getTimezoneOffset().toDouble() / 15.0).toInt()
    val offset = -raw * 15
    return if (offset == 0) 0 else offset
  }

  private fun zone(date: JsDate): String {
    val offset = utcOffset(date)
    val minutes = abs(offset)
    val sign = if (offset >= 0) "+" else "-"
    return "$sign${pad(floor(minutes / 60.0).toInt(), 2)}:${pad(minutes % 60, 2)}"
  }

  fun isoWeekday(date: JsDate): Int {
    val d = date.getDay()
    return if (d == 0) 7 else d
  }

  fun addDays(date: JsDate, days: Int): JsDate {
    val next = JsDate(date)
    next.setDate(next.getDate() + days)
    return next
  }

  private fun daysInMonth(date: JsDate): Int {
    val last = JsDate.localExact(date.getFullYear(), date.getMonth() + 1, 0)
    last.setHours(23, 59, 59, 999)
    return last.getDate()
  }

  private fun setCalendar(date: JsDate, apply: (JsDate) -> Unit): JsDate {
    val next = JsDate(date)
    next.setDate(1)
    apply(next)
    next.setDate(min(date.getDate(), daysInMonth(next)))
    return next
  }

  fun add(date: JsDate, amount: Double, unit: String): JsDate {
    return when (unit) {
      "M" -> setCalendar(date) { d -> d.setMonth(date.getMonth() + amount.toInt()) }
      "y" -> setCalendar(date) { d -> d.setFullYear(date.getFullYear() + amount.toInt()) }
      "d" -> addDays(date, JsHelpers.jsRoundLong(amount).toInt())
      "w" -> addDays(date, JsHelpers.jsRoundLong(7.0 * amount).toInt())
      "h" -> JsDate(date.getTime() + amount * 3_600_000.0)
      "m" -> JsDate(date.getTime() + amount * 60_000.0)
      "s" -> JsDate(date.getTime() + amount * 1_000.0)
      else -> JsDate(date.getTime() + amount)
    }
  }

  private fun weekThursday(date: JsDate): JsDate = addDays(date, 4 - isoWeekday(date))

  private fun isoWeek(date: JsDate): Int {
    val thursday = weekThursday(date)
    val jan1 = JsDate.localExact(thursday.getFullYear(), 0, 1)
    val weekday = isoWeekday(jan1)
    val first = addDays(jan1, 4 - weekday + (if (weekday > 4) 7 else 0))
    val zoneDelta = (utcOffset(first) - utcOffset(thursday)) * 60_000.0
    val weeks = (thursday.getTime() - first.getTime() - zoneDelta) / WEEK
    val rounded = if (weeks < 0.0) {
      val c = ceil(weeks)
      if (c == 0.0) 0 else c.toInt()
    } else {
      floor(weeks).toInt()
    }
    return rounded + 1
  }

  private val RE_ADVANCED = Pattern.compile("\\[([^\\]]+)]|Q|wo|ww|w|WW|W|zzz|z|gggg|GGGG|Do|X|x|k{1,2}|S")
  private val RE_FORMAT = Pattern.compile("\\[([^\\]]+)]|YYYY|YY|M{1,4}|D{1,2}|d{1,4}|H{1,2}|h{1,2}|a|A|m{1,2}|s{1,2}|Z{1,2}|SSS")

  private fun replaceAllWith(input: String, pattern: Pattern, fn: (String, String?) -> String): String {
    val m = pattern.matcher(input)
    if (!m.find()) return input
    val sb = StringBuilder(input.length)
    var last = 0
    do {
      sb.append(input, last, m.start())
      val group1 = if (m.groupCount() >= 1) m.group(1) else null
      sb.append(fn(m.group(0), group1))
      last = m.end()
    } while (m.find())
    sb.append(input, last, input.length)
    return sb.toString()
  }

  fun format(date: JsDate, template: String): String? {
    if (!isValid(date)) return "Invalid Date"
    val str = if (template.isEmpty()) DEFAULT_FORMAT else template
    if (str == "YYYY-MM-DD") return isoDate(date)
    var unsupported = false
    val advanced = replaceAllWith(str, RE_ADVANCED) { match, _ ->
      when (match) {
        "Q" -> ceil((date.getMonth() + 1) / 3.0).toInt().toString()
        "Do" -> "[${ordinal(date.getDate())}]"
        "GGGG" -> weekThursday(date).getFullYear().toString()
        "W" -> isoWeek(date).toString()
        "WW" -> pad(isoWeek(date), 2)
        "k" -> (if (date.getHours() == 0) 24 else date.getHours()).toString()
        "kk" -> pad(if (date.getHours() == 0) 24 else date.getHours(), 2)
        "X" -> floor(date.getTime() / 1000.0).toLong().toString()
        "x" -> date.getTime().toLong().toString()
        "gggg", "wo", "w", "ww", "z", "zzz" -> {
          unsupported = true
          match
        }
        else -> match
      }
    }
    if (unsupported) return null
    val hours = date.getHours()
    return replaceAllWith(advanced, RE_FORMAT) { match, literal ->
      if (!literal.isNullOrEmpty()) return@replaceAllWith literal
      when (match) {
        "YY" -> date.getFullYear().toString().takeLast(2)
        "YYYY" -> pad(date.getFullYear(), 4)
        "M" -> (date.getMonth() + 1).toString()
        "MM" -> pad(date.getMonth() + 1, 2)
        "MMM" -> MONTHS[date.getMonth()].substring(0, 3)
        "MMMM" -> MONTHS[date.getMonth()]
        "D" -> date.getDate().toString()
        "DD" -> pad(date.getDate(), 2)
        "d" -> date.getDay().toString()
        "dd" -> WEEKDAYS[date.getDay()].substring(0, 2)
        "ddd" -> WEEKDAYS[date.getDay()].substring(0, 3)
        "dddd" -> WEEKDAYS[date.getDay()]
        "H" -> hours.toString()
        "HH" -> pad(hours, 2)
        "h" -> ((hours % 12).let { if (it == 0) 12 else it }).toString()
        "hh" -> pad((hours % 12).let { if (it == 0) 12 else it }, 2)
        "a" -> if (hours < 12) "am" else "pm"
        "A" -> if (hours < 12) "AM" else "PM"
        "m" -> date.getMinutes().toString()
        "mm" -> pad(date.getMinutes(), 2)
        "s" -> date.getSeconds().toString()
        "ss" -> pad(date.getSeconds(), 2)
        "SSS" -> pad(date.getMilliseconds(), 3)
        "Z" -> zone(date)
        else -> zone(date).replace(":", "")
      }
    }
  }

  fun isoDate(date: JsDate): String {
    val year = date.getFullYear()
    val month = date.getMonth() + 1
    val day = date.getDate()
    val y = if (year in 1000..9999) year.toString() else pad(year, 4)
    val m = (if (month < 10) "-0" else "-") + month
    val d = (if (day < 10) "-0" else "-") + day
    return y + m + d
  }

  private class Fields {
    var year: Int? = null
    var month: Int? = null
    var day: Int? = null
    var dayGiven: Boolean = false
    var hours: Int? = null
    var minutes: Int? = null
    var seconds: Int? = null
    var milliseconds: Int? = null
    var week: Int? = null
    var offset: Int? = null
    var afternoon: Boolean? = null
  }

  private sealed interface Step {
    class Literal(val text: String) : Step
    class ReaderStep(val re: Pattern, val read: (Fields, String) -> Boolean) : Step
  }

  private val RE_TOKENS = Pattern.compile(
    "(\\[[^\\[]*\\])|([-_:/.,()\\s]+)|(A|a|Q|YYYY|YY?|ww?|MM?M?M?|Do|DD?|hh?|HH?|mm?|ss?|S{1,3}|z|ZZ?)",
  )
  private val RE_LITERAL = Pattern.compile("\\[[^\\]]+]")
  private val RE_LOCALIZED = Pattern.compile("[Ll]")
  private val RE_DIGITS_PLUS = Pattern.compile("\\d+")
  private val RE_OFFSET_PARTS = Pattern.compile("([+-]|\\d\\d)")
  private val RE_BRACKETS = Pattern.compile("^\\[|\\]$")

  private val MATCH_1 = Pattern.compile("\\d")
  private val MATCH_2 = Pattern.compile("\\d\\d")
  private val MATCH_3 = Pattern.compile("\\d{3}")
  private val MATCH_4 = Pattern.compile("\\d{4}")
  private val MATCH_1_TO_2 = Pattern.compile("\\d\\d?")
  private val MATCH_SIGNED = Pattern.compile("[+-]?\\d+")
  private val MATCH_OFFSET = Pattern.compile("[+-]\\d\\d:?(\\d\\d)?|Z")
  private val MATCH_WORD = Pattern.compile("\\d*[^-_:/,()\\s\\d]+")

  private fun monthName(names: List<String>): (Fields, String) -> Boolean = { f, input ->
    val index = names.indexOf(input) + 1
    if (index < 1) {
      false
    } else {
      val m = index % 12
      f.month = if (m == 0) index else m
      true
    }
  }

  private val READERS: Map<String, Step.ReaderStep> = hashMapOf(
    "A" to Step.ReaderStep(MATCH_WORD) { f, input -> f.afternoon = input == "PM"; true },
    "a" to Step.ReaderStep(MATCH_WORD) { f, input -> f.afternoon = input == "pm"; true },
    "Q" to Step.ReaderStep(MATCH_1) { f, input -> f.month = (JsHelpers.jsNumber(input).toInt() - 1) * 3 + 1; true },
    "S" to Step.ReaderStep(MATCH_1) { f, input -> f.milliseconds = JsHelpers.jsNumber(input).toInt() * 100; true },
    "SS" to Step.ReaderStep(MATCH_2) { f, input -> f.milliseconds = JsHelpers.jsNumber(input).toInt() * 10; true },
    "SSS" to Step.ReaderStep(MATCH_3) { f, input -> f.milliseconds = JsHelpers.jsNumber(input).toInt(); true },
    "s" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.seconds = JsHelpers.jsNumber(input).toInt(); true },
    "ss" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.seconds = JsHelpers.jsNumber(input).toInt(); true },
    "m" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.minutes = JsHelpers.jsNumber(input).toInt(); true },
    "mm" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.minutes = JsHelpers.jsNumber(input).toInt(); true },
    "H" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.hours = JsHelpers.jsNumber(input).toInt(); true },
    "h" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.hours = JsHelpers.jsNumber(input).toInt(); true },
    "HH" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.hours = JsHelpers.jsNumber(input).toInt(); true },
    "hh" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.hours = JsHelpers.jsNumber(input).toInt(); true },
    "D" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.day = JsHelpers.jsNumber(input).toInt(); true },
    "DD" to Step.ReaderStep(MATCH_2) { f, input -> f.day = JsHelpers.jsNumber(input).toInt(); true },
    "Do" to Step.ReaderStep(MATCH_WORD) { f, input ->
      val m = RE_DIGITS_PLUS.matcher(input)
      if (!m.find()) {
        false
      } else {
        f.day = JsHelpers.jsNumber(m.group(0)).toInt()
        f.dayGiven = true
        for (i in 1..31) if (ordinal(i) == input) f.day = i
        true
      }
    },
    "w" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.week = JsHelpers.jsNumber(input).toInt(); true },
    "ww" to Step.ReaderStep(MATCH_2) { f, input -> f.week = JsHelpers.jsNumber(input).toInt(); true },
    "M" to Step.ReaderStep(MATCH_1_TO_2) { f, input -> f.month = JsHelpers.jsNumber(input).toInt(); true },
    "MM" to Step.ReaderStep(MATCH_2) { f, input -> f.month = JsHelpers.jsNumber(input).toInt(); true },
    "MMM" to Step.ReaderStep(MATCH_WORD, monthName(MONTHS.map { it.substring(0, 3) })),
    "MMMM" to Step.ReaderStep(MATCH_WORD, monthName(MONTHS.toList())),
    "Y" to Step.ReaderStep(MATCH_SIGNED) { f, input -> f.year = JsHelpers.jsNumber(input).toInt(); true },
    "YY" to Step.ReaderStep(MATCH_2) { f, input ->
      val v = JsHelpers.jsNumber(input).toInt()
      f.year = v + (if (v > 68) 1900 else 2000)
      true
    },
    "YYYY" to Step.ReaderStep(MATCH_4) { f, input -> f.year = JsHelpers.jsNumber(input).toInt(); true },
    "Z" to Step.ReaderStep(MATCH_OFFSET, ::readOffset),
    "ZZ" to Step.ReaderStep(MATCH_OFFSET, ::readOffset),
  )

  private fun readOffset(f: Fields, input: String): Boolean {
    if (input == "Z") {
      f.offset = 0
      return true
    }
    val m = RE_OFFSET_PARTS.matcher(input)
    val parts = ArrayList<String>(3)
    while (m.find()) parts.add(m.group(0))
    val p1 = JsHelpers.jsNumber(parts[1]).toInt()
    val p2 = if (parts.size > 2) JsHelpers.jsNumber(parts[2]).toInt() else 0
    val minutes = p1 * 60 + p2
    f.offset = if (minutes == 0) 0 else if (parts[0] == "+") -minutes else minutes
    return true
  }

  private class CompiledCache(var template: String? = null, var steps: List<Step>? = null)

  private val compiledCache = ThreadLocal.withInitial { CompiledCache() }

  private fun compile(template: String): List<Step>? {
    val cache = compiledCache.get()
    if (template == cache.template) return cache.steps
    cache.template = template
    cache.steps = null
    val stripped = RE_LITERAL.matcher(template).replaceAll("")
    if (RE_LOCALIZED.matcher(stripped).find()) return null
    val m = RE_TOKENS.matcher(template)
    val tokens = ArrayList<String>()
    while (m.find()) tokens.add(m.group(0))
    if (tokens.isEmpty()) return null
    val steps = tokens.map { token -> READERS[token] ?: Step.Literal(RE_BRACKETS.matcher(token).replaceAll("")) }
    cache.steps = steps
    return steps
  }

  private fun loose(input: String, template: String, now: JsDate): JsDate? {
    if (template == "x" || template == "X") {
      val v = JsHelpers.jsNumber(input)
      return JsDate((if (template == "X") 1000.0 else 1.0) * v)
    }
    val steps = compile(template) ?: return null
    val f = Fields()
    var rest = input
    var start = 0
    for (step in steps) {
      when (step) {
        is Step.Literal -> start += step.text.length
        is Step.ReaderStep -> {
          val slice = if (start < rest.length) rest.substring(start) else ""
          val m = step.re.matcher(slice)
          if (!m.find()) return null
          val matched = m.group(0)
          if (!step.read(f, matched)) return null
          rest = rest.replaceFirst(matched, "")
        }
      }
    }
    val af = f.afternoon
    val hr = f.hours
    if (af != null && hr != null) {
      if (af) {
        if (hr < 12) f.hours = hr + 12
      } else if (hr == 12) {
        f.hours = 0
      }
    }
    val hasYear = f.year != null && f.year != 0
    val hasMonth = f.month != null && f.month != 0
    val hasDay = f.dayGiven || (f.day != null && f.day != 0)
    val day = if (hasDay) f.day!! else if (!hasYear && !hasMonth) now.getDate() else 1
    val year = if (hasYear) f.year!! else now.getFullYear()
    var month = 0
    if (!(hasYear && !hasMonth)) {
      val fm = f.month
      month = if (fm != null && fm > 0) fm - 1 else now.getMonth()
    }
    val hours = f.hours ?: 0
    val minutes = f.minutes ?: 0
    val seconds = f.seconds ?: 0
    val ms = f.milliseconds ?: 0
    val off = f.offset
    if (off != null) {
      return JsDate(JsDate.utcMillis(year, month, day, hours, minutes, seconds, ms + off * 60_000))
    }
    if (f.week != null && f.week != 0) return null
    return JsDate.localExact(year, month, day, hours, minutes, seconds, ms)
  }

  fun parseStrict(input: String, template: String, now: JsDate): JsDate? {
    val date = loose(input, template, now) ?: return null
    return if (isValid(date) && format(date, template) == input) date else null
  }
}
