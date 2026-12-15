package com.orcamobile.feature.discover

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** One of a MakerWorld model's print profiles: a 3MF with its plates and settings. */
data class PrintProfile(val id: Long, val title: String)

/**
 * What a MakerWorld model page's own download asks of the site, asked from the
 * signed-in page itself: the model's print profiles, and a profile's 3MF.
 * (The site's API is behind its browser check and needs the user's session.)
 */
object MakerWorld {
    private val MODEL_PAGE = Regex("""^https://(makerworld\.com(?:\.cn)?)/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?models/(\d+)""", RegexOption.IGNORE_CASE)

    /** The model a MakerWorld page shows, as (origin, model id), or null for other pages. */
    fun model(url: String?): Pair<String, Long>? {
        val match = MODEL_PAGE.find(url ?: return null) ?: return null
        return "https://${match.groupValues[1]}" to (match.groupValues[2].toLongOrNull() ?: return null)
    }

    fun designUrl(origin: String, model: Long) = "$origin/api/v1/design-service/design/$model"

    fun profileFileUrl(origin: String, profile: Long) = "$origin/api/v1/design-service/instance/$profile/f3mf?type=download"

    /** The print profiles in a design's answer (its `instances`), in the site's order. */
    fun profiles(answer: String): List<PrintProfile> {
        val root = parse(answer) ?: return emptyList()
        val instances = find(root, "instances") as? JsonArray ?: return emptyList()
        return instances.mapNotNull { element ->
            val profile = element as? JsonObject ?: return@mapNotNull null
            val id = (profile["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val title = listOf("title", "name").firstNotNullOfOrNull { (profile[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            PrintProfile(id, title ?: "Print profile $id")
        }
    }

    /** The file a profile's 3MF answer points at, with its name when given. */
    fun profileFile(answer: String): Pair<String, String?>? {
        val root = parse(answer) ?: return null
        val url = (find(root, "url") as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return null
        val name = (find(root, "name") as? JsonPrimitive)?.contentOrNull
        return url to name
    }

    /** The answer's error message, if it is one. */
    fun error(answer: String): String? {
        val root = parse(answer) as? JsonObject ?: return null
        return listOf("error", "message", "msg").firstNotNullOfOrNull { (root[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
    }

    private fun parse(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()

    /** [key]'s value at the top, or one level down (the site wraps some answers in `data`). */
    private fun find(element: JsonElement, key: String): JsonElement? {
        val obj = element as? JsonObject ?: return null
        obj[key]?.let { return it }
        for (value in obj.values) (value as? JsonObject)?.get(key)?.let { return it }
        return null
    }
}
