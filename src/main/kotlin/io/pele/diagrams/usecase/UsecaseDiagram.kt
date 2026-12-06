package io.pele.diagrams.usecase

import io.pele.detect.DiagramType
import io.pele.types.Config
import io.pele.types.Diagram
import io.pele.types.ParseLimits
import io.pele.types.RenderOptions
import io.pele.types.Rendered

internal object UsecaseDiagram : Diagram<UsecaseModel> {
  override val type: DiagramType = DiagramType.USECASE
  override val math: Boolean = true

  override fun parse(
    source: String,
    config: Config,
    title: String?,
    lineOffset: Int,
    limits: ParseLimits,
  ): UsecaseModel = UsecaseParser.parseUsecase(source, title)

  override fun render(
    model: UsecaseModel,
    config: Config,
    options: RenderOptions,
  ): Rendered = UsecaseRender.renderUsecase(model, config, options)
}
