package com.example.andhub_sms.http

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.math.BigDecimal
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class FixtureMcp(
    private val tools: List<FixtureTool>,
    private val execute: suspend (FixtureRead, Map<String, List<String>>, String?) -> LocalResponse,
) {
    private val listedTools = JSONObject().put("tools", JSONArray(tools.map { it.descriptor }))
    suspend fun respond(request: LocalRequest): LocalResponse {
        val version = request.headers["mcp-protocol-version"]
        if ((version != null && version != protocol) || "mcp-session-id" in request.headers) {
            return LocalResponse.error(400, "Bad Request", "INVALID_REQUEST", "Unsupported MCP version or session.")
        }
        if (request.method != "POST") return LocalResponse.methodNotAllowed("POST")
        val accept = request.headers["accept"].orEmpty().split(',').mapNotNull(::acceptedType).toSet()
        if ("application/json" !in accept || "text/event-stream" !in accept) {
            return LocalResponse.error(406, "Not Acceptable", "INVALID_REQUEST", "Send both MCP Accept media types.")
        }
        if (!jsonContentType.matches(request.headers["content-type"].orEmpty())) {
            return LocalResponse.error(415, "Unsupported Media Type", "INVALID_REQUEST", "Use UTF-8 JSON.")
        }
        val document = try {
            BoundedJson.read(request.body)
        } catch (_: IOException) {
            return rpcError(JSONObject.NULL, -32700, "Parse error.")
        } catch (_: IllegalStateException) {
            return rpcError(JSONObject.NULL, -32700, "Parse error.")
        } catch (_: IllegalArgumentException) {
            return rpcError(JSONObject.NULL, -32700, "Parse error.")
        } catch (_: JSONException) {
            return rpcError(JSONObject.NULL, -32700, "Parse error.")
        }
        if (document !is JSONObject || document.opt("jsonrpc") != "2.0" ||
            !document.hasOnly("jsonrpc", "id", "method", "params")
        ) return rpcError(JSONObject.NULL, -32600, "Invalid request.")
        val method = document.opt("method") as? String
        val id = document.opt("id")
        if (method.isNullOrEmpty() || (id != null && id !is String && id !is Long)) {
            return rpcError(JSONObject.NULL, -32600, "Invalid request.")
        }
        if (method != "initialize" && version != protocol) {
            return LocalResponse.error(400, "Bad Request", "INVALID_REQUEST", "Missing MCP protocol version.")
        }
        val params = document.optJSONObject("params") ?: if (document.has("params")) {
            return if (id == null) LocalResponse.invalid() else invalidParams(id)
        } else JSONObject()
        if (params.has("_meta") && params.optJSONObject("_meta") == null) {
            return if (id == null) LocalResponse.invalid() else invalidParams(id)
        }
        if (id == null) return notify(method, params)
        return when (method) {
            "initialize" -> initialize(id, params)
            "ping" -> if (params.hasOnly("_meta")) rpcResult(id, JSONObject()) else invalidParams(id)
            "tools/list" -> if (params.hasOnly("_meta")) rpcResult(id, listedTools) else invalidParams(id)
            "tools/call" -> call(id, params)
            else -> rpcError(id, -32601, "Method not found.")
        }
    }

    private fun notify(method: String, params: JSONObject): LocalResponse = when (method) {
        "initialize" -> LocalResponse.invalid()
        "notifications/initialized" -> if (params.hasOnly("_meta")) LocalResponse.accepted() else LocalResponse.invalid()
        "notifications/cancelled" -> {
            val requestId = params.opt("requestId")
            if ((requestId is String || requestId is Long) && params.hasOnly("requestId", "reason", "_meta") &&
                (!params.has("reason") || params.opt("reason") is String)
            ) LocalResponse.accepted() else LocalResponse.invalid()
        }
        else -> LocalResponse.accepted()
    }

    private fun initialize(id: Any, params: JSONObject): LocalResponse {
        val client = params.optJSONObject("clientInfo") ?: return invalidParams(id)
        if (!params.hasOnly("protocolVersion", "capabilities", "clientInfo", "_meta") ||
            params.opt("protocolVersion") !is String || params.optJSONObject("capabilities") == null ||
            client.opt("name") !is String || client.opt("version") !is String
        ) return invalidParams(id)
        return rpcResult(id, JSONObject().put("protocolVersion", protocol)
            .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
            .put("serverInfo", JSONObject().put("name", "andhub-sms-fixture").put("version", "1.0.0")))
    }

    private suspend fun call(id: Any, params: JSONObject): LocalResponse {
        val name = params.opt("name") as? String ?: return invalidParams(id)
        val tool = tools.firstOrNull { it.name == name } ?: return rpcError(id, -32602, "Unknown tool.")
        if (!params.hasOnly("name", "arguments", "_meta")) return invalidParams(id)
        val args = params.optJSONObject("arguments") ?: if (params.has("arguments")) {
            return invalidParams(id)
        } else JSONObject()
        val response = try {
            val query = args.keys().asSequence().filter { it != "messageId" || tool.operation != FixtureRead.DETAIL }
                .associateWith { key -> fixtureArgumentValues(key, args.get(key)) }
            val messageId = args.opt("messageId") as? String
            execute(tool.operation, query, messageId)
        } catch (_: IllegalArgumentException) {
            LocalResponse.invalid()
        }
        val body = checkNotNull(response.body)
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", body.toString()))
        val result = JSONObject().put("content", content)
        if (response.status == 200) result.put("structuredContent", body) else result.put("isError", true)
        return rpcResult(id, result)
    }

    private fun acceptedType(value: String): String? {
        val parts = value.split(';', limit = 3).map { it.trim().lowercase() }
        if (parts.size == 1) return parts.first()
        if (parts.size != 2 || !parts[1].startsWith("q=")) return null
        val quality = parts[1].substringAfter('=').toDoubleOrNull() ?: return null
        return parts.first().takeIf { quality > 0 && quality <= 1 }
    }

    private fun invalidParams(id: Any) = rpcError(id, -32602, "Invalid params.")
    private fun rpcError(id: Any, code: Int, message: String) = LocalResponse.ok(
        envelope(id).put("error", JSONObject().put("code", code).put("message", message)),
    )
    private fun rpcResult(id: Any, result: JSONObject) = LocalResponse.ok(envelope(id).put("result", result))
    private fun envelope(id: Any) = JSONObject().put("jsonrpc", "2.0").put("id", id)

    private companion object {
        const val protocol = "2025-11-25"
        val jsonContentType = Regex("application/json(?:; *charset=(?:utf-8|\"utf-8\"))?", RegexOption.IGNORE_CASE)
    }
}

internal fun fixtureArgumentValues(key: String, value: Any): List<String> = when (key) {
        "limit" -> listOf(when (value) {
            is Long -> value.toString()
            is BigDecimal -> value.toLongExactString()
            else -> throw IllegalArgumentException()
        })
        "fields", "senderIds", "senders" -> {
            require(value is JSONArray)
            List(value.length()) { index -> value.get(index) as? String ?: throw IllegalArgumentException() }
        }
        else -> listOf(value as? String ?: throw IllegalArgumentException())
    }

private fun BigDecimal.toLongExactString(): String = try {
        longValueExact().toString()
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException()
    }

private fun JSONObject.hasOnly(vararg names: String) = keys().asSequence().all { it in names }

/** Limit nesting and reject duplicate keys before building an object. */
internal class BoundedJson(private val reader: JsonReader) {
    private var remaining = 512

    private fun value(depth: Int): Any {
        require(depth <= 16 && remaining-- > 0)
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val result = JSONObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    require(!result.has(key))
                    result.put(key, value(depth + 1))
                }
                reader.endObject()
                result
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                val result = JSONArray()
                while (reader.hasNext()) result.put(value(depth + 1))
                reader.endArray()
                result
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString().let {
                require(it.length <= 64)
                it.toLongOrNull() ?: it.toBigDecimal()
            }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NULL -> {
                reader.nextNull()
                JSONObject.NULL
            }
            else -> throw IllegalArgumentException()
        }
    }

    companion object {
        fun read(bytes: ByteArray): Any = JsonReader(InputStreamReader(
            ByteArrayInputStream(bytes), Charsets.UTF_8.newDecoder(),
        )).use { reader ->
            reader.strictness = Strictness.STRICT
            val result = BoundedJson(reader).value(0)
            require(reader.peek() == JsonToken.END_DOCUMENT)
            result
        }
    }
}
