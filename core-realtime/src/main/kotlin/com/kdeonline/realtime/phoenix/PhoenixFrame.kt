package com.kdeonline.realtime.phoenix

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class PhoenixFrame(
    val topic: String,
    val event: String,
    val payload: JsonObject,
    val ref: String? = null,
    val joinRef: String? = null
) {
    fun encodeToString(): String = buildJsonObject {
        put("topic", topic)
        put("event", event)
        put("payload", payload)
        put("ref", ref?.let { JsonPrimitive(it) } ?: JsonNull)
        if (joinRef != null) put("join_ref", joinRef)
    }.toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(text: String): PhoenixFrame? = runCatching {
            val obj = json.parseToJsonElement(text).jsonObject
            val topic = obj["topic"]?.jsonPrimitive?.content ?: return null
            val event = obj["event"]?.jsonPrimitive?.content ?: return null
            val payload = obj["payload"]?.jsonObject ?: JsonObject(emptyMap())
            val ref = obj["ref"]?.jsonPrimitive?.contentOrNull
            val joinRef = obj["join_ref"]?.jsonPrimitive?.contentOrNull
            PhoenixFrame(topic, event, payload, ref, joinRef)
        }.getOrNull()

        fun heartbeat(ref: String): PhoenixFrame = PhoenixFrame(
            topic = "phoenix",
            event = "heartbeat",
            payload = JsonObject(emptyMap()),
            ref = ref
        )

        fun join(channelTopic: String, presenceKey: String, ref: String): PhoenixFrame = PhoenixFrame(
            topic = "realtime:$channelTopic",
            event = "phx_join",
            payload = buildJsonObject {
                putJsonObject("config") {
                    putJsonObject("broadcast") {
                        put("self", false)
                        put("ack", true)
                    }
                    putJsonObject("presence") {
                        put("key", presenceKey)
                    }
                }
            },
            ref = ref,
            joinRef = ref
        )

        fun broadcast(
            channelTopic: String,
            eventName: String,
            innerPayload: JsonElement,
            ref: String
        ): PhoenixFrame = PhoenixFrame(
            topic = "realtime:$channelTopic",
            event = "broadcast",
            payload = buildJsonObject {
                put("type", "broadcast")
                put("event", eventName)
                put("payload", innerPayload)
            },
            ref = ref
        )
    }
}

