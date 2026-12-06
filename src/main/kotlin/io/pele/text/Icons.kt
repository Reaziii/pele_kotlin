package io.pele.text

import io.pele.types.IconResolver

internal object Icons {
  private val resolverLocal = ThreadLocal<IconResolver?>()
  private val foundLocal = ThreadLocal<MutableMap<String, String>?>()

  fun <T> withIcons(icons: IconResolver?, run: () -> T): T {
    val outer = resolverLocal.get()
    val outerFound = foundLocal.get()
    resolverLocal.set(icons)
    foundLocal.set(HashMap())
    return try {
      run()
    } finally {
      resolverLocal.set(outer)
      foundLocal.set(outerFound)
    }
  }

  fun iconMarkup(name: String): String {
    val resolver = resolverLocal.get() ?: return ""
    val found = foundLocal.get()
    if (found != null) {
      val cached = found[name]
      if (cached != null) return cached
    }
    val markup = resolver.resolve(name) ?: ""
    found?.put(name, markup)
    return markup
  }
}
