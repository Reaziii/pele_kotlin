package io.pele.diagrams.sequence

import io.pele.detect.DiagramType
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object SequenceDiagram : Diagram<SeqDb> {
  override val type: DiagramType = DiagramType.SEQUENCE
  override val math: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): SeqDb {
    val seq = config["sequence"] as? Map<*, *>
    val db = SeqDb(
      SeqDbOptions(
        wrap = config["wrap"] as? Boolean,
        sequenceWrap = seq?.get("wrap") == true,
      ),
    )
    if (title != null) db.setDiagramTitle(title)
    SequenceParser.parseSequence(source, db)
    return db
  }

  override fun render(model: SeqDb, config: Config, options: RenderOptions): Rendered =
    SequenceRender.renderSequence(model, config, options)
}
