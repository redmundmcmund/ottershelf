package io.github.ottershelf.feature.dictionary

import io.github.ottershelf.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * The lists of dictionaries to download (pure; `CatalogsTest`):
 *
 * - **Wiktionary:** `index.json` of this project's `dictionaries` release, written by the
 *   dictionary-packs workflow (tools/dictionary-packs): `{format: 1, packs: [{code, language, url,
 *   size, entries, sha256, version}]}`.
 * - **FreeDict:** freedict.org's `freedict-database.json`: each dictionary (`fra-eng`) with its
 *   releases; the StarDict one (`.stardict.tar.xz`, a SHA-512) is taken.
 *
 * Anything unexpected in an item is skipped, never thrown. Only https URLs on the download hosts
 * ([DictionaryHttp.isAllowedHost]) are kept.
 */
internal object Catalogs {

    val WIKTIONARY_INDEX = "${BuildConfig.PROJECT_URL}/releases/download/dictionaries/index.json"
    const val FREEDICT_DATABASE = "https://freedict.org/freedict-database.json"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun wiktionary(body: String): List<CatalogItem> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return emptyList()
        if ((root["format"] as? JsonPrimitive)?.content != "1") return emptyList()
        val packs = root["packs"] as? JsonArray ?: return emptyList()
        return packs.mapNotNull { element ->
            val p = element as? JsonObject ?: return@mapNotNull null
            val code = p.string("code")?.takeIf { CODE.matches(it) } ?: return@mapNotNull null
            val url = p.string("url")?.takeIf(::allowedUrl) ?: return@mapNotNull null
            CatalogItem(
                source = DictionarySource.Wiktionary,
                key = "wiktionary:$code",
                from = code,
                to = null,
                fallbackName = p.string("language").orEmpty().ifBlank { code },
                url = url,
                size = p.long("size"),
                checksum = p.string("sha256").orEmpty().lowercase(),
                algorithm = "SHA-256",
                entries = p.long("entries"),
                version = p.string("version").orEmpty(),
            )
        }
    }

    fun freedict(body: String): List<CatalogItem> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return emptyList()
        return root.mapNotNull { element ->
            val d = element as? JsonObject ?: return@mapNotNull null
            val name = d.string("name")?.takeIf { PAIR.matches(it) } ?: return@mapNotNull null
            val release = (d["releases"] as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
                .lastOrNull { it.string("platform") == "stardict" } ?: return@mapNotNull null
            val url = release.string("URL")?.takeIf(::allowedUrl) ?: return@mapNotNull null
            val (from, to) = name.split('-')
            CatalogItem(
                source = DictionarySource.FreeDict,
                key = "freedict:$name",
                from = from,
                to = to,
                fallbackName = name,
                url = url,
                size = release.long("size"),
                checksum = release.string("checksum").orEmpty().lowercase().takeIf { it.length == 128 }.orEmpty(),
                algorithm = "SHA-512",
                entries = d.long("headwords"),
                version = release.string("version").orEmpty(),
            )
        }
    }

    /** A language's name for [code] (`fr`, `fra`), in the phone's language; null when it has none. */
    fun languageName(code: String, locale: Locale = Locale.getDefault()): String? {
        val tag = if (code.length == 3) TWO_LETTER[code] ?: code else code
        val name = Locale.forLanguageTag(tag).getDisplayLanguage(locale)
        return name.takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) && !it.equals(code, ignoreCase = true) }
    }

    /** ISO 639-2 codes (FreeDict's `fra`, `deu`) to the two-letter ones Locale names best. */
    private val TWO_LETTER: Map<String, String> by lazy {
        buildMap {
            for (two in Locale.getISOLanguages()) {
                runCatching { Locale.forLanguageTag(two).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { put(it, two) }
            }
            // The bibliographic codes some catalogs use.
            put("fre", "fr"); put("ger", "de"); put("dut", "nl"); put("gre", "el"); put("chi", "zh"); put("cze", "cs")
            put("slo", "sk"); put("rum", "ro"); put("wel", "cy"); put("ice", "is"); put("per", "fa"); put("baq", "eu")
        }
    }

    /** What the catalog shows for [item]: `French`, or `French → English` for a FreeDict pair. */
    fun title(item: CatalogItem, locale: Locale = Locale.getDefault()): String {
        val from = languageName(item.from, locale) ?: item.fallbackName.takeIf { item.to == null } ?: item.from
        val to = item.to ?: return from
        return "$from → ${languageName(to, locale) ?: to}"
    }

    private fun allowedUrl(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return u.isHttps && u.username.isEmpty() && DictionaryHttp.isAllowedHost(u.host)
    }

    private val CODE = Regex("[a-z]{2,3}(-[a-z]{2,8})?")
    private val PAIR = Regex("[a-z]{3}-[a-z]{3}")

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(key: String): Long = (this[key] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0
}
