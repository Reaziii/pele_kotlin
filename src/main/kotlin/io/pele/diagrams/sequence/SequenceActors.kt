package io.pele.diagrams.sequence

import io.pele.svg.SvgBuilder.labelSvg
import io.pele.svg.SvgBuilder.num
import io.pele.svg.Theme
import io.pele.text.Label
import io.pele.types.IconResolver
import kotlin.math.max

internal data class ActorSize(val w: Double, val h: Double)

internal object SequenceActors {
  private const val PAD_X = 16.0
  private const val PAD_Y = 10.0
  private const val GLYPH = 34.0
  private const val GLYPH_GAP = 4.0
  private const val STACK = 5.0
  private const val CAP = 6.0
  private const val SHAPE = " fill=\"var(--_s)\" stroke=\"var(--_b)\""
  private const val LINE = " fill=\"none\" stroke=\"var(--_b)\""

  private val KINDS = setOf("participant", "actor", "boundary", "control", "entity", "database", "collections", "queue")
  private val FIGURES = setOf("actor", "boundary", "control", "entity", "database")

  fun actorKind(type: String): String = if (type in KINDS) type else "participant"

  fun isFigure(kind: String): Boolean = kind in FIGURES

  fun actorSize(kind: String, label: Label, minW: Double, minH: Double, paddingX: Double = PAD_X): ActorSize {
    if (isFigure(kind)) {
      return ActorSize(max(40.0, label.width + 8.0), GLYPH + (if (label.height > 0.0) GLYPH_GAP + label.height else 0.0))
    }
    val extra = if (kind == "collections") STACK else if (kind == "queue") 2.0 * CAP else 0.0
    return ActorSize(
      w = max(minW, label.width + 2.0 * paddingX) + extra,
      h = max(minH, label.height + 2.0 * PAD_Y) + (if (kind == "collections") STACK else 0.0),
    )
  }

  private fun figure(kind: String, cx: Double, top: Double): String {
    val x = num(cx)
    fun y(dy: Double): String = num(top + dy)
    return when (kind) {
      "actor" ->
        "<circle cx=\"$x\" cy=\"${y(7.0)}\" r=\"6\"$SHAPE/>" +
          "<path d=\"M$x,${y(13.0)}V${y(24.0)}M${num(cx - 10.0)},${y(17.0)}H${num(cx + 10.0)}M${num(cx - 8.0)},${y(34.0)}L$x,${y(24.0)}L${num(cx + 8.0)},${y(34.0)}\"$LINE/>"
      "boundary" ->
        "<path d=\"M${num(cx - 19.0)},${y(6.0)}V${y(28.0)}M${num(cx - 19.0)},${y(17.0)}H${num(cx - 8.0)}\"$LINE/>" +
          "<circle cx=\"${num(cx + 3.0)}\" cy=\"${y(17.0)}\" r=\"11\"$SHAPE/>"
      "control" ->
        "<circle cx=\"$x\" cy=\"${y(21.0)}\" r=\"11\"$SHAPE/>" +
          "<path d=\"M${num(cx + 5.0)},${y(5.0)}L${num(cx - 1.0)},${y(10.0)}L${num(cx + 5.0)},${y(15.0)}\"$LINE/>"
      "entity" ->
        "<circle cx=\"$x\" cy=\"${y(15.0)}\" r=\"11\"$SHAPE/>" +
          "<path d=\"M${num(cx - 11.0)},${y(30.0)}H${num(cx + 11.0)}\"$LINE/>"
      else -> {
        val l = num(cx - 14.0)
        val r = num(cx + 14.0)
        "<path d=\"M$l,${y(7.0)}V${y(27.0)}A14,5 0 0 0 $r,${y(27.0)}V${y(7.0)}A14,5 0 0 0 $l,${y(7.0)}Z\"$SHAPE/>" +
          "<path d=\"M$l,${y(7.0)}A14,5 0 0 0 $r,${y(7.0)}\"$LINE/>"
      }
    }
  }

  fun drawActor(
    kind: String,
    cx: Double,
    top: Double,
    size: ActorSize,
    label: Label,
    icons: IconResolver?,
    ink: String = "",
  ): String {
    val w = size.w
    val h = size.h
    val text = " class=\"pele-label\""
    if (isFigure(kind)) {
      return figure(kind, cx, top) + labelSvg(label, cx, top + GLYPH + GLYPH_GAP + label.height / 2.0, text + ink, icons)
    }
    val left = cx - w / 2.0
    if (kind == "collections") {
      val bw = w - STACK
      val bh = h - STACK
      val back = "<rect x=\"${num(left + STACK)}\" y=\"${num(top)}\" width=\"${num(bw)}\" height=\"${num(bh)}\"$SHAPE${Theme.ROUNDED}/>"
      val front = "<rect x=\"${num(left)}\" y=\"${num(top + STACK)}\" width=\"${num(bw)}\" height=\"${num(bh)}\"$SHAPE${Theme.ROUNDED}/>"
      return back + front + labelSvg(label, left + bw / 2.0, top + STACK + bh / 2.0, text, icons)
    }
    if (kind == "queue") {
      val l = num(left + CAP)
      val r = num(left + w - CAP)
      val b = num(top + h)
      val ry = num(h / 2.0)
      val cap = CAP.toInt()
      return "<path d=\"M$l,${num(top)}H${r}A$cap,$ry 0 0 1 $r,${b}H${l}A$cap,$ry 0 0 1 $l,${num(top)}Z\"$SHAPE/>" +
        "<path d=\"M$r,${num(top)}A$cap,$ry 0 0 0 $r,$b\"$LINE/>" +
        labelSvg(label, cx - CAP / 2.0, top + h / 2.0, text, icons)
    }
    return "<rect x=\"${num(left)}\" y=\"${num(top)}\" width=\"${num(w)}\" height=\"${num(h)}\"$SHAPE${Theme.ROUNDED}/>" +
      labelSvg(label, cx, top + h / 2.0, text, icons)
  }
}
