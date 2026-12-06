package io.pele.diagrams.gantt

import io.pele.util.JsHelpers
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal object GanttAxis {
  private const val SECOND = 1000.0
  private const val MINUTE = 60.0 * SECOND
  private const val HOUR = 60.0 * MINUTE
  private const val DAY = 24.0 * HOUR
  private const val WEEK = 7.0 * DAY
  private const val MONTH = 30.0 * DAY
  private const val YEAR = 365.0 * DAY

  private class CalendarSpec(
    val floor: (JsDate) -> Unit,
    val offset: (JsDate, Int) -> Unit,
    val field: ((JsDate) -> Int)?,
    val cycle: Double,
    val ms: Double,
  )

  private fun startOfDay(d: JsDate) {
    d.setHours(0, 0, 0, 0)
  }

  private fun weekCalendar(weekStart: Int): CalendarSpec = CalendarSpec(
    floor = { d ->
      d.setDate(d.getDate() - ((d.getDay() + 7 - weekStart) % 7))
      startOfDay(d)
    },
    offset = { d, step -> d.setDate(d.getDate() + step * 7) },
    field = null,
    cycle = Double.POSITIVE_INFINITY,
    ms = WEEK,
  )

  private val CALENDARS: Map<String, CalendarSpec> = hashMapOf(
    "millisecond" to CalendarSpec(
      floor = { _ -> },
      offset = { d, step -> d.setTime(d.getTime() + step) },
      field = null,
      cycle = Double.POSITIVE_INFINITY,
      ms = 1.0,
    ),
    "second" to CalendarSpec(
      floor = { d -> d.setTime(d.getTime() - d.getMilliseconds()) },
      offset = { d, step -> d.setTime(d.getTime() + step * SECOND) },
      field = { d -> d.getUTCSeconds() },
      cycle = 60.0,
      ms = SECOND,
    ),
    "minute" to CalendarSpec(
      floor = { d -> d.setTime(d.getTime() - d.getMilliseconds() - d.getSeconds() * SECOND) },
      offset = { d, step -> d.setTime(d.getTime() + step * MINUTE) },
      field = { d -> d.getMinutes() },
      cycle = 60.0,
      ms = MINUTE,
    ),
    "hour" to CalendarSpec(
      floor = { d -> d.setTime(d.getTime() - d.getMilliseconds() - d.getSeconds() * SECOND - d.getMinutes() * MINUTE) },
      offset = { d, step -> d.setTime(d.getTime() + step * HOUR) },
      field = { d -> d.getHours() },
      cycle = 24.0,
      ms = HOUR,
    ),
    "day" to CalendarSpec(
      floor = ::startOfDay,
      offset = { d, step -> d.setDate(d.getDate() + step) },
      field = { d -> d.getDate() - 1 },
      cycle = 31.0,
      ms = DAY,
    ),
    "month" to CalendarSpec(
      floor = { d ->
        d.setDate(1)
        startOfDay(d)
      },
      offset = { d, step -> d.setMonth(d.getMonth() + step) },
      field = { d -> d.getMonth() },
      cycle = 12.0,
      ms = MONTH,
    ),
    "year" to CalendarSpec(
      floor = { d ->
        d.setMonth(0, 1)
        startOfDay(d)
      },
      offset = { d, step -> d.setFullYear(d.getFullYear() + step) },
      field = null,
      cycle = Double.POSITIVE_INFINITY,
      ms = YEAR,
    ),
  )

  private fun span(start: JsDate, end: JsDate, unit: Double): Int {
    return floor((end.getTime() - start.getTime() - (end.getTimezoneOffset() - start.getTimezoneOffset()) * MINUTE) / unit).toInt()
  }

  private fun mod(a: Int, b: Int): Int = ((a % b) + b) % b

  private fun every(unit: String, step: Int, weekStart: Int): CalendarSpec {
    val base = if (unit == "week") weekCalendar(weekStart) else CALENDARS.getValue(unit)
    if (step <= 1) return base
    if (unit == "millisecond") {
      return CalendarSpec(
        floor = { d -> d.setTime(floor(d.getTime() / step) * step) },
        offset = { d, n -> d.setTime(d.getTime() + n * step.toDouble()) },
        field = base.field,
        cycle = base.cycle,
        ms = base.ms,
      )
    }
    if (unit == "year") {
      return CalendarSpec(
        floor = { d ->
          d.setFullYear((floor(d.getFullYear().toDouble() / step) * step).toInt())
          base.floor(d)
        },
        offset = { d, n -> d.setFullYear(d.getFullYear() + n * step) },
        field = base.field,
        cycle = base.cycle,
        ms = base.ms,
      )
    }
    if (unit == "week") {
      val epoch = JsDate(0.0)
      base.floor(epoch)
      return CalendarSpec(
        floor = { d ->
          base.floor(d)
          base.offset(d, -mod(span(epoch, d, WEEK), step))
        },
        offset = { d, n -> base.offset(d, n * step) },
        field = base.field,
        cycle = base.cycle,
        ms = base.ms,
      )
    }
    val fieldFn = base.field!!
    fun test(d: JsDate): Boolean = fieldFn(d) % step == 0
    return CalendarSpec(
      floor = { d ->
        base.floor(d)
        while (d.getTime().isFinite() && !test(d)) {
          d.setTime(d.getTime() - 1.0)
          base.floor(d)
        }
      },
      offset = { d, n ->
        for (i in 0 until n) {
          if (!d.getTime().isFinite()) break
          do {
            base.offset(d, 1)
          } while (d.getTime().isFinite() && !test(d))
        }
      },
      field = base.field,
      cycle = base.cycle,
      ms = base.ms,
    )
  }

  private fun range(calendar: CalendarSpec, start: Double, stop: Double, limit: Int): List<Double>? {
    val d = JsDate(start - 1.0)
    calendar.floor(d)
    calendar.offset(d, 1)
    calendar.floor(d)
    val out = ArrayList<Double>()
    var previous = Double.NEGATIVE_INFINITY
    while (d.getTime() <= stop && d.getTime() > previous) {
      if (out.size >= limit) return null
      previous = d.getTime()
      out.add(previous)
      calendar.offset(d, 1)
      calendar.floor(d)
    }
    return out
  }

  private fun tickStep(start: Double, stop: Double, count: Int): Double {
    val step = (stop - start) / max(0, count)
    val power = floor(log10(step))
    val error = step / 10.0.pow(power)
    val factor = when {
      error >= sqrt(50.0) -> 10.0
      error >= sqrt(10.0) -> 5.0
      error >= sqrt(2.0) -> 2.0
      else -> 1.0
    }
    return 10.0.pow(power) * factor
  }

  private class AutoStep(val unit: String, val step: Int, val ms: Double)

  private val AUTO = arrayOf(
    AutoStep("second", 1, SECOND),
    AutoStep("second", 5, 5.0 * SECOND),
    AutoStep("second", 15, 15.0 * SECOND),
    AutoStep("second", 30, 30.0 * SECOND),
    AutoStep("minute", 1, MINUTE),
    AutoStep("minute", 5, 5.0 * MINUTE),
    AutoStep("minute", 15, 15.0 * MINUTE),
    AutoStep("minute", 30, 30.0 * MINUTE),
    AutoStep("hour", 1, HOUR),
    AutoStep("hour", 3, 3.0 * HOUR),
    AutoStep("hour", 6, 6.0 * HOUR),
    AutoStep("hour", 12, 12.0 * HOUR),
    AutoStep("day", 1, DAY),
    AutoStep("day", 2, 2.0 * DAY),
    AutoStep("week", 1, WEEK),
    AutoStep("month", 1, MONTH),
    AutoStep("month", 3, 3.0 * MONTH),
    AutoStep("year", 1, YEAR),
  )

  fun autoTicks(start: Double, stop: Double, count: Int): List<Double> {
    val target = (stop - start) / count
    var i = 0
    while (i < AUTO.size && AUTO[i].ms <= target) i++
    val calendar = when (i) {
      AUTO.size -> every("year", max(1, tickStep(start / YEAR, stop / YEAR, count).toInt()), 0)
      0 -> every("millisecond", max(tickStep(start, stop, count).toInt(), 1), 0)
      else -> {
        val pick = AUTO[if (target / AUTO[i - 1].ms < AUTO[i].ms / target) i - 1 else i]
        every(pick.unit, pick.step, 0)
      }
    }
    return range(calendar, start, stop, 4 * count + 8) ?: emptyList()
  }

  private val RE_INTERVAL = Pattern.compile("^([1-9]\\d*)(millisecond|second|minute|hour|day|week|month)$")
  private val WEEK_STARTS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")

  fun intervalTicks(interval: String, weekday: String, start: Double, stop: Double, limit: Int): List<Double>? {
    val m = RE_INTERVAL.matcher(interval)
    if (!m.matches()) return null
    val step = JsHelpers.jsParseInt(m.group(1), 10).toInt()
    val unit = m.group(2)
    val calendar = every(unit, step, max(0, WEEK_STARTS.indexOf(weekday)))
    if ((stop - start) / (min(step.toDouble(), calendar.cycle) * calendar.ms) > limit) return null
    return range(calendar, start, stop, limit)
  }

  private fun pad(value: Int, fill: Char, width: Int): String {
    val sign = if (value < 0) "-" else ""
    val digits = (if (value < 0) -value else value).toString()
    return sign + (if (digits.length < width) fill.toString().repeat(width - digits.length) + digits else digits)
  }

  private fun floored(date: JsDate, calendar: CalendarSpec): JsDate {
    val d = JsDate(date.getTime())
    calendar.floor(d)
    return d
  }

  private fun weekOfYear(date: JsDate, weekStart: Int): Int {
    val week = weekCalendar(weekStart)
    val yearStart = floored(date, CALENDARS.getValue("year"))
    return span(floored(JsDate(yearStart.getTime() - 1.0), week), floored(date, week), WEEK)
  }

  private fun isoThursday(date: JsDate): JsDate {
    val thursday = weekCalendar(4)
    val day = date.getDay()
    val d = floored(if (day >= 4 || day == 0) date else JsDate(date.getTime() - 1.0), thursday)
    if (!(day >= 4 || day == 0)) {
      thursday.offset(d, 1)
      thursday.floor(d)
    }
    return d
  }

  private val PADS = hashMapOf('-' to "", '_' to " ", '0' to "0")

  fun timeFormat(specifier: String, date: JsDate): String {
    val out = StringBuilder()
    var from = 0
    val n = specifier.length
    var i = 0
    while (i < n) {
      if (specifier[i].code != 37) {
        i++
        continue
      }
      out.append(specifier, from, i)
      i++
      var c = if (i < n) specifier[i].toString() else ""
      var fill = if (c.length == 1) PADS[c[0]] else null
      if (fill != null) {
        i++
        c = if (i < n) specifier[i].toString() else ""
      } else {
        fill = if (c == "e") " " else "0"
      }
      out.append(directive(c, date, fill))
      from = i + 1
      i++
    }
    if (from <= n) out.append(specifier, from, n)
    return out.toString()
  }

  private fun padStr(value: Int, fill: String, width: Int): String {
    val sign = if (value < 0) "-" else ""
    val digits = (if (value < 0) -value else value).toString()
    return sign + (if (digits.length < width) fill.repeat(width - digits.length) + digits else digits)
  }

  private fun directive(c: String, d: JsDate, p: String): String {
    return when (c) {
      "a" -> GanttDates.WEEKDAYS[d.getDay()].substring(0, 3)
      "A" -> GanttDates.WEEKDAYS[d.getDay()]
      "b" -> GanttDates.MONTHS[d.getMonth()].substring(0, 3)
      "B" -> GanttDates.MONTHS[d.getMonth()]
      "c" -> timeFormat("%x, %X", d)
      "d", "e" -> padStr(d.getDate(), p, 2)
      "f" -> padStr(d.getMilliseconds(), p, 3) + "000"
      "g" -> padStr(isoThursday(d).getFullYear() % 100, p, 2)
      "G" -> padStr(isoThursday(d).getFullYear() % 10000, p, 4)
      "H" -> padStr(d.getHours(), p, 2)
      "I" -> padStr((d.getHours() % 12).let { if (it == 0) 12 else it }, p, 2)
      "j" -> padStr(1 + span(floored(d, CALENDARS.getValue("year")), floored(d, CALENDARS.getValue("day")), DAY), p, 3)
      "L" -> padStr(d.getMilliseconds(), p, 3)
      "m" -> padStr(d.getMonth() + 1, p, 2)
      "M" -> padStr(d.getMinutes(), p, 2)
      "p" -> if (d.getHours() >= 12) "PM" else "AM"
      "q" -> (1 + floor(d.getMonth() / 3.0).toInt()).toString()
      "Q" -> d.getTime().toLong().toString()
      "s" -> floor(d.getTime() / 1000.0).toLong().toString()
      "S" -> padStr(d.getSeconds(), p, 2)
      "u" -> (if (d.getDay() == 0) 7 else d.getDay()).toString()
      "U" -> padStr(weekOfYear(d, 0), p, 2)
      "V" -> {
        val thursday = isoThursday(d)
        val yearStart = floored(thursday, CALENDARS.getValue("year"))
        val first = floored(yearStart, weekCalendar(4))
        padStr(span(first, thursday, WEEK) + (if (yearStart.getDay() == 4) 1 else 0), p, 2)
      }
      "w" -> d.getDay().toString()
      "W" -> padStr(weekOfYear(d, 1), p, 2)
      "x" -> timeFormat("%-m/%-d/%Y", d)
      "X" -> timeFormat("%-I:%M:%S %p", d)
      "y" -> padStr(d.getFullYear() % 100, p, 2)
      "Y" -> padStr(d.getFullYear() % 10000, p, 4)
      "Z" -> {
        val z = d.getTimezoneOffset()
        val absZ = abs(z)
        (if (z > 0) "-" else "+") + pad(floor(absZ / 60.0).toInt(), '0', 2) + pad(absZ % 60, '0', 2)
      }
      "%" -> "%"
      else -> c
    }
  }
}
