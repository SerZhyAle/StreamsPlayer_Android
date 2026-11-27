package com.sza.streamsplayer.data.broadcast

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import java.lang.reflect.Type

/** A malformed optional marker must not make the descriptor's existing endpoints unreadable. */
internal class BroadcastPendingDeserializer : JsonDeserializer<BroadcastPendingDto> {
    override fun deserialize(
        json: JsonElement,
        typeOfT: Type,
        context: JsonDeserializationContext,
    ): BroadcastPendingDto? {
        if (!json.isJsonObject) return null
        val until = json.asJsonObject.get("until") ?: return null
        if (!until.isJsonPrimitive || !until.asJsonPrimitive.isString) return null
        return BroadcastPendingDto(until.asString).takeIf { it.untilMs() != null }
    }
}
