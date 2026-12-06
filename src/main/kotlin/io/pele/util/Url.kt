package io.pele.util

import io.pele.svg.SvgBuilder
import io.pele.text.Entities
import io.pele.types.LinkInfo
import io.pele.types.RenderOptions
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

internal object UrlSanitizer {
  private const val BLANK = "about:blank"
  private val RE_INVALID_PROTOCOL = Pattern.compile("^([^\\w]*)(javascript|data|vbscript)", Pattern.CASE_INSENSITIVE or Pattern.MULTILINE)
  private val RE_HTML_ENTITIES = Pattern.compile("&#(\\w+)([^\\w]|;)?")
  private val RE_HTML_CTRL_ENTITY = Pattern.compile("&(newline|tab);", Pattern.CASE_INSENSITIVE)
  private val RE_CTRL = Pattern.compile("[\\u0000-\\u001F\\u007F-\\u009F\\u2000-\\u200D\\uFEFF\\uFFFE\\uFFFF]")
  private val RE_SCHEME = Pattern.compile("^.+(:|&colon;)", Pattern.CASE_INSENSITIVE or Pattern.MULTILINE)
  private val RE_WS_ESCAPE = Pattern.compile("(\\\\|%5[cC])((%(6[eE]|72|74))|[nrt])")
  private val RE_LEADING_WS = Pattern.compile("^[\\x00-\\x20]+")
  private val RE_TAB_NL = Pattern.compile("[\\t\\n\\r]")

  private val LINK_SCHEMES = listOf("http", "https", "mailto", "tel")
  private val IMAGE_SCHEMES = listOf("http", "https")
  private val RE_SCHEME_NAME = Pattern.compile("^([a-z][a-z0-9+.-]*):", Pattern.CASE_INSENSITIVE)
  private val RE_NETWORK_PATH = Pattern.compile("^[\\\\/]{2}")

  private fun decode(uri: String): String {
    // JS decodeURIComponent does NOT turn '+' into space, and throws on invalid UTF-8 sequences.
    return try {
      // Replace '+' with '%2B' so URLDecoder leaves '+' intact, only if '%' exists
      if (!uri.contains('%')) return uri
      val safePlus = uri.replace("+", "%2B")
      URLDecoder.decode(safePlus, StandardCharsets.UTF_8.name())
    } catch (_: Exception) {
      uri
    }
  }

  private fun stripCtrlAndLoneSurrogates(s: String): String {
    val clean = SvgBuilder.stripInvalidXml(s)
    return RE_CTRL.matcher(clean).replaceAll("")
  }

  private fun hasMoreControlPatterns(s: String): Boolean {
    if (RE_CTRL.matcher(s).find()) return true
    if (RE_HTML_ENTITIES.matcher(s).find()) return true
    if (RE_HTML_CTRL_ENTITY.matcher(s).find()) return true
    if (RE_WS_ESCAPE.matcher(s).find()) return true
    return false
  }

  private fun unwrap(url: String, percent: Boolean): String? {
    var out = if (percent) decode(url.trim()) else url.trim()
    var rounds = 0
    do {
      if (++rounds > 32) return null
      out = stripCtrlAndLoneSurrogates(out)
      val hm = RE_HTML_ENTITIES.matcher(out)
      if (hm.find()) {
        val sb = StringBuilder()
        var last = 0
        do {
          sb.append(out, last, hm.start())
          val decStr = hm.group(1)
          // JS String.fromCharCode(dec) -> Number(dec) & 0xFFFF or 0 if NaN
          val num = decStr.toIntOrNull() ?: 0
          sb.append((num and 0xFFFF).toChar())
          last = hm.end()
        } while (hm.find())
        sb.append(out, last, out.length)
        out = sb.toString()
      }
      out = RE_HTML_CTRL_ENTITY.matcher(out).replaceAll("")
      out = stripCtrlAndLoneSurrogates(out)
      out = RE_WS_ESCAPE.matcher(out).replaceAll("")
      out = out.trim()
      if (percent) out = decode(out)
    } while (hasMoreControlPatterns(out))
    return out
  }

  private fun normalizeHttpUrl(raw: String): String? {
    // Emulate JS `new URL(normalized)` for http:// and https://
    return try {
      val schemeEnd = raw.indexOf("://")
      if (schemeEnd < 0) return null
      val scheme = raw.substring(0, schemeEnd).lowercase()
      val afterScheme = raw.substring(schemeEnd + 3)
      if (afterScheme.isEmpty()) return null
      val pathStart = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
      val authority = if (pathStart == -1) afterScheme else afterScheme.substring(0, pathStart)
      if (authority.isEmpty()) return null
      val rest = if (pathStart == -1) "/" else {
        val r = afterScheme.substring(pathStart)
        if (r.startsWith("/")) r else "/$r"
      }
      val encodedRest = rest.replace(" ", "%20")
      val candidate = "$scheme://${authority.lowercase()}$encodedRest"
      val uri = URI(candidate)
      val host = uri.host ?: return null
      if (host.isEmpty()) return null
      candidate
    } catch (_: Exception) {
      null
    }
  }

  fun sanitizeUrl(url: String): String {
    if (url.isEmpty()) return BLANK
    val decoded = unwrap(url, true)
    val kept = unwrap(url, false)
    if (decoded.isNullOrEmpty() || kept.isNullOrEmpty()) return BLANK
    if (decoded[0] == '.' || decoded[0] == '/') return kept
    val trimmedStart = JsHelpers.jsTrimStart(decoded)
    val sm = RE_SCHEME.matcher(trimmedStart)
    if (!sm.find()) return kept
    val protocol = JsHelpers.jsTrim(sm.group().lowercase())
    if (RE_INVALID_PROTOCOL.matcher(protocol).find()) return BLANK
    val normalized = JsHelpers.jsTrimStart(kept).replace('\\', '/')
    if (protocol == "mailto:" || protocol.contains("://")) return normalized
    if (protocol == "http:" || protocol == "https:") {
      return normalizeHttpUrl(normalized) ?: BLANK
    }
    return normalized
  }

  fun safeUrl(url: String): String = sanitizeUrl(Entities.decodeEntities(url))

  private fun allowed(url: String, schemes: List<String>): Boolean {
    if (RE_NETWORK_PATH.matcher(url).find()) return false
    val m = RE_SCHEME_NAME.matcher(url)
    return !m.find() || schemes.contains(m.group(1).lowercase())
  }

  private fun allow(url: String, schemes: List<String>): String? {
    val decoded = unwrap(url, true)
    return if (decoded != null && allowed(url, schemes) && allowed(decoded, schemes)) url else null
  }

  fun linkUrl(url: String, options: RenderOptions): String? {
    return if (options.links == false) null else allow(url, options.linkSchemes ?: LINK_SCHEMES)
  }

  fun imageUrl(url: String, options: RenderOptions): String? {
    return if (options.images == false) null else allow(url, options.imageSchemes ?: IMAGE_SCHEMES)
  }

  fun internalLink(name: String, options: RenderOptions): Boolean {
    val url = sanitizeUrl(name)
    if (url == BLANK || linkUrl(url, options) == null) return false
    val dropped = SvgBuilder.stripInvalidXml(name)
    val noTabNl = RE_TAB_NL.matcher(dropped).replaceAll("")
    val seen = RE_LEADING_WS.matcher(noTabNl).replaceFirst("")
    return linkUrl(seen, options) != null
  }

  fun linked(
    body: String,
    url: String,
    id: String,
    links: MutableList<LinkInfo>,
    options: RenderOptions,
    attrs: String = "",
  ): String {
    val href = linkUrl(url, options) ?: return body
    links.add(LinkInfo(id, href, false))
    return "<a href=\"${SvgBuilder.esc(href)}\"$attrs${relAttr(options)}>$body</a>"
  }

  fun relAttr(options: RenderOptions): String {
    val rel = options.linkRel ?: "noopener"
    return if (rel.isNotEmpty()) " rel=\"${SvgBuilder.esc(rel)}\"" else ""
  }
}
