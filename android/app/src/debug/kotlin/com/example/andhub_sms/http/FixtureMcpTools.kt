package com.example.andhub_sms.http

import org.json.JSONArray
import org.json.JSONObject

internal class FixtureTool(
    val operation: FixtureRead,
    val name: String,
    description: String,
    input: JSONObject,
    output: JSONObject,
) {
    val descriptor = JSONObject().put("name", name).put("description", description)
        .put("inputSchema", input).put("outputSchema", output)
        .put("annotations", JSONObject().put("readOnlyHint", true).put("openWorldHint", false))
}

private fun schema(type: String) = JSONObject().put("type", type)
private fun stringEnum(vararg values: String) = schema("string").put("enum", JSONArray(values.toList()))
private fun arrayOfItems(items: JSONObject, max: Int) = schema("array").put("items", items).put("maxItems", max)
private fun objectSchema(properties: Map<String, JSONObject> = emptyMap(), required: Set<String> = properties.keys) =
    schema("object").put("properties", JSONObject(properties)).put("additionalProperties", false).apply {
        if (required.isNotEmpty()) put("required", JSONArray(required.toList()))
    }

private val emptyInput = objectSchema()
private val uuid = schema("string").put("format", "uuid")
private val instant = schema("string").put("format", "date-time").put("pattern", "Z$")
private val queryInstant = schema("string").put("format", "date-time")
    .put("pattern", "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,3})?Z$")
private val direction = stringEnum("incoming", "outgoing")
private val requestedFields = arrayOfItems(stringEnum("timestamp", "direction", "sender", "conversation", "body"), 5)
    .put("minItems", 1).put("uniqueItems", true)
private val message = objectSchema(mapOf("id" to uuid, "timestamp" to instant, "direction" to direction), setOf("id"))

/** Wire schemas describe the enabled fixture subset of the versioned planning catalog. */
internal val fixtureTools = listOf(
    FixtureTool(FixtureRead.STATUS, "sms_status", "Report the synthetic service status.", emptyInput,
        objectSchema(mapOf("apiMajor" to schema("integer").put("const", 1), "platform" to stringEnum("android"),
            "state" to stringEnum("running"), "features" to arrayOfItems(stringEnum("sms_read"), 1)))),
    FixtureTool(FixtureRead.PERMISSIONS, "sms_permission_status", "Report permission applicability for fixture reads.",
        emptyInput, objectSchema(mapOf("permissions" to arrayOfItems(objectSchema(mapOf(
            "name" to stringEnum("READ_SMS"), "state" to stringEnum("not_applicable"),
        )), 1)))),
    FixtureTool(FixtureRead.CLIENT, "sms_current_client", "Report this fixture credential's client and expiry.", emptyInput,
        objectSchema(mapOf("clientId" to uuid, "kind" to stringEnum("authenticated"), "expiresAt" to instant))),
    FixtureTool(FixtureRead.ACCESS, "sms_access", "Report the effective fixture access scope.", emptyInput,
        objectSchema(mapOf("scopes" to arrayOfItems(schema("string"), 5),
            "fields" to arrayOfItems(stringEnum("timestamp", "direction"), 2), "from" to instant, "until" to instant,
            "expiresAt" to instant, "revision" to uuid, "senderRestriction" to stringEnum("allowlist"),
            "approvalMode" to stringEnum("disabled")))),
    FixtureTool(FixtureRead.LIST, "sms_list_messages", "List projected synthetic messages in an authorized UTC window.",
        objectSchema(mapOf("from" to queryInstant, "until" to queryInstant,
            "limit" to schema("integer").put("minimum", 1).put("maximum", 50).put("default", 25), "cursor" to uuid,
            "direction" to direction, "senderIds" to arrayOfItems(uuid, 10).put("uniqueItems", true),
            "fields" to requestedFields), setOf("from", "until")), objectSchema(mapOf(
            "items" to arrayOfItems(message, 50), "nextCursor" to JSONObject()
                .put("anyOf", JSONArray(listOf(uuid, schema("null")))),
        ))),
    FixtureTool(FixtureRead.DETAIL, "sms_get_message", "Read authorized projected fields of one synthetic message.",
        objectSchema(mapOf("messageId" to uuid, "fields" to requestedFields), setOf("messageId")), message),
)

private val scopedFieldValues = stringEnum("timestamp", "direction", "sender", "simId", "body")
private val scopedFields = arrayOfItems(scopedFieldValues, 5).put("minItems", 1).put("uniqueItems", true)
private val scopedMessage = objectSchema(mapOf(
    "id" to uuid, "timestamp" to instant, "direction" to direction, "sender" to schema("string"),
    "simId" to uuid, "body" to schema("string"),
), setOf("id"))
private val scopedPage = objectSchema(mapOf("items" to arrayOfItems(scopedMessage, 50),
    "nextCursor" to JSONObject().put("anyOf", JSONArray(listOf(uuid, schema("null"))))))
private val scopedQuery = mapOf("from" to queryInstant, "until" to queryInstant, "direction" to direction,
    "limit" to schema("integer").put("minimum", 1).put("maximum", 50), "cursor" to uuid,
    "simId" to uuid, "senders" to arrayOfItems(schema("string"), 10), "fields" to scopedFields)

internal val scopedFixtureTools = fixtureTools.take(3) + listOf(
    FixtureTool(FixtureRead.ACCESS, "sms_access", "Report this connection's synthetic read grant.", emptyInput,
        objectSchema(mapOf("scopes" to arrayOfItems(schema("string"), 5),
            "fields" to arrayOfItems(scopedFieldValues, 5).put("uniqueItems", true), "from" to instant,
            "until" to instant, "expiresAt" to instant,
            "revision" to uuid, "senderRestriction" to stringEnum("allowlist", "all"),
            "approvalMode" to stringEnum("disabled"), "verificationMessages" to schema("boolean"),
            "senders" to arrayOfItems(schema("string"), 10), "directions" to arrayOfItems(direction, 2),
            "operations" to arrayOfItems(stringEnum("list", "detail", "search"), 3),
            "sims" to arrayOfItems(objectSchema(mapOf("slot" to schema("integer"), "id" to uuid)), 2)))),
    FixtureTool(FixtureRead.LIST, "sms_list_messages", "List authorized synthetic messages.",
        objectSchema(scopedQuery, setOf("from", "until")), scopedPage),
    FixtureTool(FixtureRead.DETAIL, "sms_get_message", "Look up a visible synthetic message.",
        objectSchema(mapOf("messageId" to uuid, "simId" to uuid, "fields" to scopedFields), setOf("messageId")), scopedMessage),
    FixtureTool(FixtureRead.SEARCH, "sms_search_messages", "Search the authorized text of synthetic messages.",
        objectSchema(scopedQuery + ("query" to schema("string").put("minLength", 2).put("maxLength", 128)),
            setOf("from", "until", "query")), scopedPage),
)
