package io.pele.diagrams.sequence

import io.pele.errors.syntaxError
import io.pele.util.JsHelpers

internal object SequenceParser {
  private val SIGNAL = IntArray(SeqTokens.STICK_ARROW_BOTTOM_REVERSE_DOTTED + 1) { -1 }.apply {
    this[SeqTokens.SOLID_OPEN_ARROW] = LineType.SOLID_OPEN
    this[SeqTokens.DOTTED_OPEN_ARROW] = LineType.DOTTED_OPEN
    this[SeqTokens.SOLID_ARROW] = LineType.SOLID
    this[SeqTokens.DOTTED_ARROW] = LineType.DOTTED
    this[SeqTokens.BIDIRECTIONAL_SOLID_ARROW] = LineType.BIDIRECTIONAL_SOLID
    this[SeqTokens.BIDIRECTIONAL_DOTTED_ARROW] = LineType.BIDIRECTIONAL_DOTTED
    this[SeqTokens.SOLID_CROSS] = LineType.SOLID_CROSS
    this[SeqTokens.DOTTED_CROSS] = LineType.DOTTED_CROSS
    this[SeqTokens.SOLID_POINT] = LineType.SOLID_POINT
    this[SeqTokens.DOTTED_POINT] = LineType.DOTTED_POINT
    this[SeqTokens.SOLID_ARROW_TOP] = LineType.SOLID_TOP
    this[SeqTokens.SOLID_ARROW_BOTTOM] = LineType.SOLID_BOTTOM
    this[SeqTokens.STICK_ARROW_TOP] = LineType.STICK_TOP
    this[SeqTokens.STICK_ARROW_BOTTOM] = LineType.STICK_BOTTOM
    this[SeqTokens.SOLID_ARROW_TOP_DOTTED] = LineType.SOLID_TOP_DOTTED
    this[SeqTokens.SOLID_ARROW_BOTTOM_DOTTED] = LineType.SOLID_BOTTOM_DOTTED
    this[SeqTokens.STICK_ARROW_TOP_DOTTED] = LineType.STICK_TOP_DOTTED
    this[SeqTokens.STICK_ARROW_BOTTOM_DOTTED] = LineType.STICK_BOTTOM_DOTTED
    this[SeqTokens.SOLID_ARROW_TOP_REVERSE] = LineType.SOLID_ARROW_TOP_REVERSE
    this[SeqTokens.SOLID_ARROW_BOTTOM_REVERSE] = LineType.SOLID_ARROW_BOTTOM_REVERSE
    this[SeqTokens.STICK_ARROW_TOP_REVERSE] = LineType.STICK_ARROW_TOP_REVERSE
    this[SeqTokens.STICK_ARROW_BOTTOM_REVERSE] = LineType.STICK_ARROW_BOTTOM_REVERSE
    this[SeqTokens.SOLID_ARROW_TOP_REVERSE_DOTTED] = LineType.SOLID_ARROW_TOP_REVERSE_DOTTED
    this[SeqTokens.SOLID_ARROW_BOTTOM_REVERSE_DOTTED] = LineType.SOLID_ARROW_BOTTOM_REVERSE_DOTTED
    this[SeqTokens.STICK_ARROW_TOP_REVERSE_DOTTED] = LineType.STICK_ARROW_TOP_REVERSE_DOTTED
    this[SeqTokens.STICK_ARROW_BOTTOM_REVERSE_DOTTED] = LineType.STICK_ARROW_BOTTOM_REVERSE_DOTTED
  }

  private object K {
    const val Top = 0
    const val Box = 1
    const val Loop = 2
    const val Rect = 3
    const val Opt = 4
    const val Break = 5
    const val Alt = 6
    const val Par = 7
    const val Critical = 8
  }

  private val BLOCK = IntArray(SeqTokens.STICK_ARROW_BOTTOM_REVERSE_DOTTED + 1) { -1 }.apply {
    this[SeqTokens.loop] = K.Loop
    this[SeqTokens.rect] = K.Rect
    this[SeqTokens.opt] = K.Opt
    this[SeqTokens.breakTok] = K.Break
    this[SeqTokens.alt] = K.Alt
    this[SeqTokens.par] = K.Par
    this[SeqTokens.par_over] = K.Par
    this[SeqTokens.critical] = K.Critical
    this[SeqTokens.box] = K.Box
  }

  private const val SIGNAL_TOKENS =
    "'SOLID_OPEN_ARROW', 'DOTTED_OPEN_ARROW', 'SOLID_ARROW', 'DOTTED_ARROW', 'SOLID_CROSS', 'DOTTED_CROSS', 'SOLID_POINT', 'DOTTED_POINT'"

  private class Frame(
    val kind: Int,
    val text: String,
    val startType: Int,
    var list: MutableList<SeqItem> = ArrayList(),
    var sections: MutableList<Any>? = null, // alternating MutableList<SeqItem> and String
  )

  fun parseSequence(src: String, db: SeqDb) {
    val tokens = SequenceLexer.tokenize(src)
    val types = tokens.types
    val texts = tokens.texts
    val starts = tokens.starts
    var i = 0

    fun fail(expected: String): Nothing {
      val t = types[i]
      if (t == SeqTokens.ERROR) throw syntaxError("sequence", src, starts[i], "", lexical = true)
      throw syntaxError("sequence", src, starts[i], "Expecting $expected, got '${SeqTokens.NAMES[t]}'")
    }

    fun expect(type: Int): String {
      if (types[i] != type) fail("'${SeqTokens.NAMES[type]}'")
      return texts[i++]
    }

    fun actor(): SeqStatement {
      val t = types[i]
      if (t != SeqTokens.ACTOR && t != SeqTokens.link) fail("'ACTOR'")
      return SeqStatement(type = "addParticipant", actor = texts[i++])
    }

    fun text2(): SeqText = db.parseMessage(JsHelpers.jsTrim(expect(SeqTokens.TXT)).substring(1))

    fun participant(): SeqStatement {
      val t = types[i++]
      if (t == SeqTokens.destroy) {
        val node = actor()
        expect(SeqTokens.NEWLINE)
        node.type = "destroyParticipant"
        return node
      }
      val node = actor()
      if (types[i] == SeqTokens.CONFIG_START && types[i - 1] == SeqTokens.ACTOR) {
        i++
        val content = expect(SeqTokens.CONFIG_CONTENT)
        expect(SeqTokens.CONFIG_END)
        node.config = JsHelpers.jsTrim(content)
      }
      node.draw = if (t == SeqTokens.participant) "participant" else "actor"
      when (types[i]) {
        SeqTokens.AS -> {
          i++
          val alias = expect(SeqTokens.restOfLine)
          expect(SeqTokens.NEWLINE)
          node.description = db.parseMessage(alias)
        }
        SeqTokens.NEWLINE -> i++
        else -> fail("'AS', 'NEWLINE'")
      }
      return node
    }

    fun signal(from: SeqStatement): SeqItem {
      var centralFrom = false
      if (types[i] == SeqTokens.CENTRAL) {
        centralFrom = true
        i++
      }
      val signalType = SIGNAL[types[i]]
      if (signalType < 0) fail(SIGNAL_TOKENS)
      i++
      val mark = types[i]
      if (mark == SeqTokens.CENTRAL || (!centralFrom && (mark == SeqTokens.PLUS || mark == SeqTokens.MINUS))) i++
      val to = actor()
      val msg = text2()
      val message = SeqStatement(type = "addMessage", from = from.actor as String, to = to.actor as String, signalType = signalType, msg = msg)
      val out = mutableListOf<SeqItem>(from, to, message)
      if (centralFrom) {
        val dual = mark == SeqTokens.CENTRAL
        message.activate = dual
        message.centralConnection = if (dual) LineType.CENTRAL_CONNECTION_DUAL else LineType.CENTRAL_CONNECTION_REVERSE
        if (dual) out.add(SeqStatement(type = "centralConnection", signalType = LineType.CENTRAL_CONNECTION, actor = to.actor))
        out.add(SeqStatement(type = "centralConnectionReverse", signalType = LineType.CENTRAL_CONNECTION_REVERSE, actor = from.actor))
      } else if (mark == SeqTokens.PLUS) {
        message.activate = true
        out.add(SeqStatement(type = "activeStart", signalType = LineType.ACTIVE_START, actor = to.actor))
      } else if (mark == SeqTokens.MINUS) {
        out.add(SeqStatement(type = "activeEnd", signalType = LineType.ACTIVE_END, actor = from.actor))
      } else if (mark == SeqTokens.CENTRAL) {
        message.activate = true
        message.centralConnection = LineType.CENTRAL_CONNECTION
        out.add(SeqStatement(type = "centralConnection", signalType = LineType.CENTRAL_CONNECTION, actor = to.actor))
      }
      return SeqItem.ListItem(out)
    }

    fun menu(type: String): SeqItem {
      i++
      val who = actor()
      return SeqItem.ListItem(mutableListOf(who, SeqStatement(type = type, actor = who.actor, text = text2())))
    }

    fun note(): SeqItem {
      i++
      val t = types[i]
      if (t == SeqTokens.over) {
        i++
        val first = actor()
        var who: SeqItem = first
        var ids = listOf(first.actor as String, first.actor as String)
        if (types[i] == SeqTokens.COMMA) {
          i++
          val second = actor()
          who = SeqItem.ListItem(mutableListOf(first, second))
          ids = listOf(first.actor as String, second.actor as String)
        }
        return SeqItem.ListItem(mutableListOf(who, SeqStatement(type = "addNote", placement = Placement.OVER, actor = ids, text = text2())))
      }
      if (t != SeqTokens.left_of && t != SeqTokens.right_of) fail("'over', 'left_of', 'right_of'")
      i++
      val who = actor()
      val placement = if (t == SeqTokens.left_of) Placement.LEFTOF else Placement.RIGHTOF
      return SeqItem.ListItem(mutableListOf(who, SeqStatement(type = "addNote", placement = placement, actor = who.actor, text = text2())))
    }

    fun autonumber(): SeqStatement {
      i++
      val node = SeqStatement(type = "sequenceIndex", sequenceVisible = true, signalType = LineType.AUTONUMBER)
      if (types[i] == SeqTokens.NUM) {
        node.sequenceIndex = JsHelpers.jsNumber(texts[i++])
        node.sequenceIndexStep = if (types[i] == SeqTokens.NUM) JsHelpers.jsNumber(texts[i++]) else 1.0
      } else if (types[i] == SeqTokens.off) {
        i++
        node.sequenceVisible = false
      }
      if (types[i] != SeqTokens.NEWLINE) fail("'NEWLINE', 'NUM', 'off'")
      i++
      return node
    }

    @Suppress("UNCHECKED_CAST")
    fun fold(frame: Frame, divider: String, key: String, signalType: Int): MutableList<SeqItem> {
      var list = frame.list
      val sections = frame.sections
      if (sections != null) {
        var k = sections.size - 2
        while (k >= 0) {
          val head = SeqStatement(type = divider, signalType = signalType)
          val parsed = db.parseMessage(sections[k + 1] as String)
          when (key) {
            "altText" -> head.altText = parsed
            "parText" -> head.parText = parsed
            "optionText" -> head.optionText = parsed
          }
          val combined = ArrayList<SeqItem>(sections[k] as List<SeqItem>)
          combined.add(head)
          combined.add(SeqItem.ListItem(list))
          list = combined
          k -= 2
        }
      }
      return list
    }

    fun close(frame: Frame): SeqItem.ListItem {
      val text = frame.text
      var list = frame.list
      when (frame.kind) {
        K.Box -> {
          list[0] = SeqStatement(type = "boxStart", boxData = db.parseBoxData(text))
          list.add(SeqStatement(type = "boxEnd", boxText = text))
        }
        K.Loop -> {
          list[0] = SeqStatement(type = "loopStart", loopText = db.parseMessage(text), signalType = LineType.LOOP_START)
          list.add(SeqStatement(type = "loopEnd", signalType = LineType.LOOP_END))
        }
        K.Rect -> {
          list[0] = SeqStatement(type = "rectStart", color = db.parseMessage(text), signalType = LineType.RECT_START)
          list.add(SeqStatement(type = "rectEnd", color = db.parseMessage(text), signalType = LineType.RECT_END))
        }
        K.Opt -> {
          list[0] = SeqStatement(type = "optStart", optText = db.parseMessage(text), signalType = LineType.OPT_START)
          list.add(SeqStatement(type = "optEnd", optText = db.parseMessage(text), signalType = LineType.OPT_END))
        }
        K.Break -> {
          list[0] = SeqStatement(type = "breakStart", breakText = db.parseMessage(text), signalType = LineType.BREAK_START)
          list.add(SeqStatement(type = "breakEnd", optText = db.parseMessage(text), signalType = LineType.BREAK_END))
        }
        K.Alt -> {
          list = fold(frame, "else", "altText", LineType.ALT_ELSE)
          list[0] = SeqStatement(type = "altStart", altText = db.parseMessage(text), signalType = LineType.ALT_START)
          list.add(SeqStatement(type = "altEnd", signalType = LineType.ALT_END))
        }
        K.Par -> {
          list = fold(frame, "and", "parText", LineType.PAR_AND)
          list[0] = SeqStatement(type = "parStart", parText = db.parseMessage(text), signalType = frame.startType)
          list.add(SeqStatement(type = "parEnd", signalType = LineType.PAR_END))
        }
        else -> {
          list = fold(frame, "option", "optionText", LineType.CRITICAL_OPTION)
          list[0] = SeqStatement(type = "criticalStart", criticalText = db.parseMessage(text), signalType = LineType.CRITICAL_START)
          list.add(SeqStatement(type = "criticalEnd", signalType = LineType.CRITICAL_END))
        }
      }
      return SeqItem.ListItem(list)
    }

    while (types[i] == SeqTokens.NEWLINE) i++
    expect(SeqTokens.SD)

    val stack = ArrayList<Frame>()
    var frame = Frame(K.Top, "", 0)

    while (true) {
      val t = types[i]
      val list = frame.list
      if (frame.kind == K.Box) {
        when (t) {
          SeqTokens.participant, SeqTokens.participant_actor, SeqTokens.destroy -> list.add(participant())
          SeqTokens.NEWLINE -> {
            list.add(SeqItem.ListItem(ArrayList()))
            i++
          }
          SeqTokens.end -> {
            i++
            val done = close(frame)
            frame = stack.removeAt(stack.size - 1)
            frame.list.add(done)
          }
          else -> fail("'end', 'NEWLINE', 'participant', 'participant_actor', 'destroy'")
        }
        continue
      }

      when (t) {
        SeqTokens.NEWLINE, SeqTokens.INVALID -> {
          list.add(SeqItem.ListItem(ArrayList()))
          i++
        }
        SeqTokens.participant, SeqTokens.participant_actor, SeqTokens.destroy -> list.add(participant())
        SeqTokens.create -> {
          i++
          val next = types[i]
          if (next != SeqTokens.participant && next != SeqTokens.participant_actor && next != SeqTokens.destroy) {
            fail("'participant', 'participant_actor', 'destroy'")
          }
          val node = participant()
          node.type = "createParticipant"
          list.add(node)
        }
        SeqTokens.ACTOR -> {
          list.add(signal(actor()))
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.link -> {
          val next = types[i + 1]
          list.add(if (next == SeqTokens.ACTOR || next == SeqTokens.link) menu("addALink") else signal(actor()))
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.links -> {
          list.add(menu("addLinks"))
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.properties -> {
          list.add(menu("addProperties"))
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.details -> {
          list.add(menu("addDetails"))
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.note -> {
          list.add(note())
          expect(SeqTokens.NEWLINE)
        }
        SeqTokens.autonumber -> list.add(autonumber())
        SeqTokens.activate, SeqTokens.deactivate -> {
          i++
          val who = actor()
          expect(SeqTokens.NEWLINE)
          list.add(
            if (t == SeqTokens.activate) {
              SeqStatement(type = "activeStart", signalType = LineType.ACTIVE_START, actor = who.actor)
            } else {
              SeqStatement(type = "activeEnd", signalType = LineType.ACTIVE_END, actor = who.actor)
            },
          )
        }
        SeqTokens.title, SeqTokens.legacy_title -> {
          val titleText = texts[i++].substring(if (t == SeqTokens.title) 6 else 7)
          db.setDiagramTitle(titleText)
          list.add(SeqItem.StrItem(titleText))
        }
        SeqTokens.acc_title -> {
          i++
          val value = JsHelpers.jsTrim(expect(SeqTokens.acc_title_value))
          db.setAccTitle(value)
          list.add(SeqItem.StrItem(value))
        }
        SeqTokens.acc_descr -> {
          i++
          val value = JsHelpers.jsTrim(expect(SeqTokens.acc_descr_value))
          db.setAccDescription(value)
          list.add(SeqItem.StrItem(value))
        }
        SeqTokens.acc_descr_multiline_value -> {
          val value = JsHelpers.jsTrim(texts[i++])
          db.setAccDescription(value)
          list.add(SeqItem.StrItem(value))
        }
        SeqTokens.loop,
        SeqTokens.rect,
        SeqTokens.opt,
        SeqTokens.breakTok,
        SeqTokens.alt,
        SeqTokens.par,
        SeqTokens.par_over,
        SeqTokens.critical,
        SeqTokens.box -> {
          i++
          val text = expect(SeqTokens.restOfLine)
          stack.add(frame)
          frame = Frame(
            kind = BLOCK[t],
            text = text,
            startType = if (t == SeqTokens.par_over) LineType.PAR_OVER_START else LineType.PAR_START,
            list = mutableListOf(SeqItem.ListItem(ArrayList())),
          )
        }
        SeqTokens.elseTok, SeqTokens.and, SeqTokens.option -> {
          val expectedKind = when (t) {
            SeqTokens.elseTok -> K.Alt
            SeqTokens.and -> K.Par
            else -> K.Critical
          }
          if (frame.kind != expectedKind) fail("'end'")
          i++
          val text = expect(SeqTokens.restOfLine)
          val secs = frame.sections ?: ArrayList<Any>().also { frame.sections = it }
          secs.add(list)
          secs.add(text)
          frame.list = ArrayList()
        }
        SeqTokens.end -> {
          if (frame.kind == K.Top) fail("'NEWLINE', 'EOF'")
          i++
          val done = close(frame)
          frame = stack.removeAt(stack.size - 1)
          frame.list.add(done)
        }
        SeqTokens.END -> {
          if (frame.kind != K.Top) fail("'end'")
          db.apply(SeqItem.ListItem(list))
          return
        }
        else -> fail("'NEWLINE', 'ACTOR', 'participant', 'note', 'end'")
      }
    }
  }
}
