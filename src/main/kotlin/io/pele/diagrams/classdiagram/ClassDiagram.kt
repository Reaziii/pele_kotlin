package io.pele.diagrams.classdiagram

import io.pele.detect.DiagramType
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object ClassDiagram : Diagram<ClassDb> {
  override val type: DiagramType = DiagramType.CLASS
  override val math: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): ClassDb {
    val db = ClassDb()
    if (title != null) db.title = title
    ClassParser.parseClassDiagram(source, db)
    return db
  }

  override fun render(model: ClassDb, config: Config, options: RenderOptions): Rendered =
    ClassRender.renderClass(model, config, options)
}
