package io.pele.diagrams.state

import io.pele.detect.DiagramType
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object StateDiagram : Diagram<StateDb> {
  override val type: DiagramType = DiagramType.STATE
  override val math: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): StateDb {
    val db = StateDb()
    if (title != null) db.title = title
    StateParser.parseState(source, db)
    return db
  }

  override fun render(model: StateDb, config: Config, options: RenderOptions): Rendered =
    StateRender.renderState(model, config, options)
}
