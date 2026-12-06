package io.pele.diagrams.common

internal object Generics {
  private fun tildes(text: String): Int {
    var count = 0
    var i = text.indexOf('~')
    while (i != -1) {
      count++
      i = text.indexOf('~', i + 1)
    }
    return count
  }

  private fun pairTildes(text: String): String {
    val count = tildes(text)
    if (count <= 1) return text
    val lead = count % 2 != 0 && text.startsWith("~")
    val chars = text.toCharArray()
    val at = ArrayList<Int>()
    for (i in (if (lead) 1 else 0) until chars.size) {
      if (chars[i] == '~') at.add(i)
    }
    var lo = 0
    var hi = at.size - 1
    while (lo < hi) {
      chars[at[lo]] = '<'
      chars[at[hi]] = '>'
      lo++
      hi--
    }
    return String(chars)
  }

  fun parseGenericTypes(input: String): String {
    if (!input.contains('~')) return input
    val sets = ArrayList<String>()
    var from = 0
    for (i in input.indices) {
      if (input[i] == ',') {
        sets.add(input.substring(from, i))
        sets.add(",")
        from = i + 1
      }
    }
    sets.add(input.substring(from))

    val output = ArrayList<String>()
    var i = 0
    while (i < sets.size) {
      var set = sets[i]
      if (set == "," && i > 0 && i + 1 < sets.size && tildes(sets[i - 1]) == 1 && tildes(sets[i + 1]) == 1) {
        set = sets[i - 1] + "," + sets[i + 1]
        i++
        output.removeAt(output.size - 1)
      }
      output.add(pairTildes(set))
      i++
    }
    return output.joinToString("")
  }
}
