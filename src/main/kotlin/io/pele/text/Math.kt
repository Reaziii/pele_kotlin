package io.pele.text

import io.pele.types.MathMarkup
import io.pele.types.MathResolver

internal object MathContext {
  private val resolverLocal = ThreadLocal<MathResolver?>()
  private val foundLocal = ThreadLocal<MutableMap<String, MathMarkup?>?>()

  fun <T> withMath(math: MathResolver?, run: () -> T): T {
    val outer = resolverLocal.get()
    val outerFound = foundLocal.get()
    resolverLocal.set(math)
    foundLocal.set(HashMap())
    return try {
      run()
    } finally {
      resolverLocal.set(outer)
      foundLocal.set(outerFound)
    }
  }

  fun mathActive(): Boolean = resolverLocal.get() != null

  private fun valid(size: Double): Boolean = size.isFinite() && size > 0.0

  fun typeset(tex: String, size: Double): MathMarkup? {
    val resolver = resolverLocal.get() ?: return null
    val key = "$size\n$tex"
    val found = foundLocal.get()
    if (found != null && found.containsKey(key)) return found[key]
    val result = resolver.resolve(tex, size)
    val markup = if (result != null && valid(result.width) && valid(result.height)) result else null
    found?.put(key, markup)
    return markup
  }

  fun <T> withoutMath(run: () -> T): T {
    val outer = resolverLocal.get() ?: return run()
    resolverLocal.set(null)
    return try {
      run()
    } finally {
      resolverLocal.set(outer)
    }
  }
}
