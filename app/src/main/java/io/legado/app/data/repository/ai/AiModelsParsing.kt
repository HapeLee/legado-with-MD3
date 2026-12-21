package io.legado.app.data.repository.ai

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.legado.app.domain.model.AiAvailableModel
import io.legado.app.utils.GSON

/**
 * Parses the model list returned by OpenAI-compatible and Anthropic `/models` endpoints.
 *
 * Gateways often add non-standard metadata, for example a numeric `context_window` or an
 * object such as `{"default": 300000, "supported": [300000, 600000]}`. Read numeric
 * metadata defensively so that one unexpected field does not fail the whole list.
 */
internal fun parseModelsResponse(body: String?): List<AiAvailableModel> {
    val data = GSON.fromJson(body, JsonObject::class.java)
        ?.get("data")
        ?.asJsonArrayOrNull()
        ?: return emptyList()
    return data.mapNotNull { it.asJsonObjectOrNull()?.toAvailableModel() }
        .distinctBy { it.id }
        .sortedBy { it.name.lowercase() }
}

private fun JsonObject.toAvailableModel(): AiAvailableModel? {
    val id = stringField("id")?.takeIf { it.isNotBlank() } ?: return null
    return AiAvailableModel(
        id = id,
        name = stringField("display_name")?.takeIf { it.isNotBlank() }
            ?: stringField("displayName")?.takeIf { it.isNotBlank() }
            ?: stringField("name")?.takeIf { it.isNotBlank() }
            ?: id,
        contextWindow = firstPositiveInt(
            "context_window", "contextWindow", "context_length", "contextLength"
        ) ?: 0,
        maxOutputTokens = firstPositiveInt(
            "max_tokens", "maxTokens", "max_output_tokens", "maxOutputTokens"
        ) ?: 0
    )
}

private fun JsonObject.stringField(name: String): String? {
    val element = get(name) ?: return null
    return if (element.isJsonPrimitive) element.asString else null
}

private fun JsonObject.firstPositiveInt(vararg names: String): Int? {
    return names.firstNotNullOfOrNull { name -> get(name)?.asPositiveIntOrNull() }
}

private fun JsonElement.asPositiveIntOrNull(): Int? {
    val value = when {
        isJsonPrimitive -> asJsonPrimitive.toPositiveIntOrNull()
        isJsonObject -> asJsonObject.get("default")?.asPositiveIntOrNull()
            ?: asJsonObject.get("supported")?.asJsonArrayOrNull()
                ?.firstNotNullOfOrNull { it.asPositiveIntOrNull() }
        else -> null
    }
    return value?.takeIf { it > 0 }
}

private fun JsonPrimitive.toPositiveIntOrNull(): Int? {
    if (isBoolean) return null
    val raw = asString.trim()
    raw.toIntOrNull()?.let { return it }
    val doubleValue = raw.toDoubleOrNull() ?: return null
    if (doubleValue !in 1.0..Int.MAX_VALUE.toDouble()) return null
    return doubleValue.toInt()
}
