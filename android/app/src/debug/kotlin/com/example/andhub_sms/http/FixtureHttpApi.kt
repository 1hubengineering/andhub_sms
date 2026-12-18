package com.example.andhub_sms.http

import com.example.andhub_sms.ScopedQueryCheckpoint
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.andhub.sms.core.access.AccessDecision
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.FixtureEnrollment
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.core.sms.SmsDirection
import org.andhub.sms.core.sms.PeerKey
import org.andhub.sms.core.sms.SmsField
import org.andhub.sms.core.sms.SmsMessage
import org.andhub.sms.core.sms.SmsQuery
import org.andhub.sms.core.sms.SmsReadGrant
import org.andhub.sms.core.sms.SmsReadOperation
import org.andhub.sms.core.sms.SmsReadResult
import org.andhub.sms.core.sms.SmsWindow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal enum class FixtureRead(val path: String) {
    STATUS("/v1/status"), PERMISSIONS("/v1/permissions"), CLIENT("/v1/client"), ACCESS("/v1/access"),
    LIST("/v1/messages"), DETAIL("/v1/messages/"), SEARCH(SEARCH_ENDPOINT),
}

internal class FixtureHttpApi(
    private val access: SyntheticAccess,
    private val enrollment: FixtureEnrollment,
    private val grant: SmsReadGrant,
    private val expiry: Instant,
    bearer: String,
    private val surface: DemoClient? = null,
) {
    private val verifier = digest(bearer)
    private val reader = if (surface == null) access.reader(enrollment.caller) else access.queryReader(enrollment.caller)
    private val reads = MinuteBudget(60)
    private val revision = UUID.randomUUID().toString()
    private val mcp = FixtureMcp(if (surface == null) fixtureTools else scopedFixtureTools, ::execute)

    fun accepts(request: LocalRequest): Boolean {
        val authorization = request.authorization ?: return false
        val compatible = when (surface) {
            DemoClient.REST -> request.target != MCP_ENDPOINT
            DemoClient.MCP -> request.target == MCP_ENDPOINT
            else -> true
        }
        return compatible && authorization.length == 50 && authorization.startsWith("Bearer ", ignoreCase = true) &&
            MessageDigest.isEqual(verifier, digest(authorization.substring(7)))
    }

    fun respond(request: LocalRequest): LocalResponse {
        if (!accepts(request)) return fixtureAuthError(request.authorization == null)
        return runBlocking {
            withTimeoutOrNull(ScopedQueryCheckpoint.timeout(1_500)) {
                val initial = current() ?: return@withTimeoutOrNull fixtureAuthError(false)
                if (!reads.admit()) return@withTimeoutOrNull LocalResponse.error(
                    429, "Too Many Requests", "RATE_LIMITED", "Read budget exhausted.", "Retry-After: 60\r\n",
                )
                val result = if (request.target == MCP_ENDPOINT) mcp.respond(request) else validated {
                    route(request)
                }
                if (result.status == 200 && surface != null && (request.target.startsWith("/v1/messages") ||
                        (surface == DemoClient.MCP && request.body.toString(Charsets.UTF_8).contains("sms_list_messages")))) {
                    ScopedQueryCheckpoint.beforeResponse(surface.name)
                }
                if (current() == initial) result else fixtureAuthError(false)
            } ?: LocalResponse.error(504, "Gateway Timeout", "DEADLINE_EXCEEDED", "Request timed out.")
        }
    }

    private suspend fun current(): SmsReadGrant? {
        val decision = access.decide(enrollment.caller, if (surface == null) SmsReadOperation.LIST else null)
        val liveGrant = (decision as? AccessDecision.Allow)?.grant ?: return null
        return liveGrant.takeIf { surface != null || it == grant }
    }

    private suspend fun route(request: LocalRequest): LocalResponse {
        val path = request.target.substringBefore('?')
        if (path == SEARCH_ENDPOINT) {
            if (surface == null) return if (request.method == "GET") disabled() else LocalResponse.methodNotAllowed("GET")
            if (request.method != "POST") return LocalResponse.methodNotAllowed("POST")
            if (!request.headers["content-type"].orEmpty().matches(Regex("application/json(?:; *charset=utf-8)?", RegexOption.IGNORE_CASE))) {
                return LocalResponse.error(415, "Unsupported Media Type", "INVALID_REQUEST", "Use UTF-8 JSON.")
            }
            val args = try {
                BoundedJson.read(request.body) as? JSONObject ?: return LocalResponse.invalid()
            } catch (_: IOException) {
                return LocalResponse.invalid()
            } catch (_: JSONException) {
                return LocalResponse.invalid()
            } catch (_: IllegalStateException) {
                return LocalResponse.invalid()
            }
            return execute(FixtureRead.SEARCH, args.keys().asSequence()
                .associateWith { fixtureArgumentValues(it, args.get(it)) }, null)
        }
        val query = parameters(request.target.substringAfter('?', ""))
        FixtureRead.entries.firstOrNull { it != FixtureRead.DETAIL && path == it.path }?.let {
            return execute(it, query, null)
        }
        return when (path) {
            "/v1/senders", "/v1/conversations", "/v1/drafts", "/v1/sends" -> disabled()
            else -> when {
                path.startsWith(FixtureRead.DETAIL.path) ->
                    execute(FixtureRead.DETAIL, query, path.removePrefix(FixtureRead.DETAIL.path))
                path.startsWith("/v1/conversations/") || path.startsWith("/v1/drafts/") ||
                    path.startsWith("/v1/sends/") -> disabled()
                Regex("/v[0-9]+(?:/.*)?").matches(path) && !path.startsWith("/v1/") && path != "/v1" ->
                    LocalResponse.error(404, "Not Found", "UNSUPPORTED_VERSION", "Unsupported API version.")
                else -> notFound()
            }
        }
    }

    private suspend fun execute(
        operation: FixtureRead,
        query: Map<String, List<String>>,
        messageId: String?,
    ): LocalResponse = validated {
        when (operation) {
            FixtureRead.STATUS -> withoutQuery(query) {
                JSONObject().put("apiMajor", 1).put("platform", "android").put("state", "running")
                    .put("features", JSONArray(listOf("sms_read")))
            }
            FixtureRead.PERMISSIONS -> withoutQuery(query) {
                JSONObject().put("permissions", JSONArray().put(JSONObject()
                    .put("name", "READ_SMS").put("state", "not_applicable")))
            }
            FixtureRead.CLIENT -> withoutQuery(query) {
                JSONObject().put("clientId", enrollment.caller.principal.toString())
                    .put("kind", "authenticated").put("expiresAt", expiry.toString())
            }
            FixtureRead.ACCESS -> {
                val current = current() ?: return fixtureAuthError(false)
                withoutQuery(query) {
                    JSONObject().put("scopes", JSONArray(scopes))
                        .put("fields", JSONArray(fieldNames.keys.filter { fieldNames[it] in current.fields }))
                        .put("from", Instant.ofEpochMilli(current.window.fromInclusive).toString())
                        .put("until", Instant.ofEpochMilli(current.window.untilExclusive).toString())
                        .put("expiresAt", expiry.toString()).put("revision", if (surface == null) revision else
                            UUID.nameUUIDFromBytes("$revision:${current.revision}".encodeToByteArray()).toString())
                        .put("senderRestriction", if (current.allPeers) "all" else "allowlist").put("approvalMode", "disabled")
                        .apply {
                            if (surface != null) {
                                put("verificationMessages", current.includeVerification)
                                put("senders", JSONArray(current.peers.map(PeerKey::address).sorted()))
                                put("directions", JSONArray(current.directions.map { if (it == SmsDirection.INBOX) "incoming" else "outgoing" }))
                                put("operations", JSONArray(current.operations.map { it.name.lowercase(java.util.Locale.ROOT) }))
                                put("sims", JSONArray((1..2).mapNotNull { slot ->
                                    access.simId(slot)?.takeIf { it in current.subscriptions.orEmpty() }?.let {
                                        JSONObject().put("slot", slot).put("id", it.toString())
                                    }
                                }))
                            }
                        }
                }
            }
            FixtureRead.LIST -> list(query)
            FixtureRead.SEARCH -> if (surface == null) disabled() else list(query, requireNotNull(query.single("query")))
            FixtureRead.DETAIL -> detail(requireNotNull(messageId), query)
        }
    }

    private suspend fun list(parameters: Map<String, List<String>>, literal: String? = null): LocalResponse {
        val allowed = if (surface == null) listParameters else listParameters - "senderIds" + setOf("simId", "senders")
        require(parameters.keys.all { it in allowed || (literal != null && it == "query") })
        val from = millis(requireNotNull(parameters.single("from")))
        val until = millis(requireNotNull(parameters.single("until")))
        val window = SmsWindow(from, until)
        require(until - from <= 90L * 24 * 60 * 60 * 1_000)
        val limit = parameters.single("limit")?.let { requireNotNull(it.toIntOrNull()) } ?: 25
        require(limit in 1..50)
        val direction = parameters.single("direction")?.let { value ->
            when (value) {
                "incoming" -> SmsDirection.INBOX
                "outgoing" -> SmsDirection.SENT
                else -> throw IllegalArgumentException()
            }
        }
        val fields = parameters.fields()
        val cursor = parameters.single("cursor")?.let { value -> uuid(value) ?: return invalidCursor() }
        val senderIds = parameters["senderIds"].orEmpty()
        require(senderIds.size <= 10 && senderIds.toSet().size == senderIds.size && senderIds.all { uuid(it) != null })
        // This fixture does not disclose sender IDs, so a caller-supplied ID cannot match.
        if (senderIds.isNotEmpty()) {
            return if (cursor != null) invalidCursor() else LocalResponse.ok(page(JSONArray(), null))
        }
        val sim = parameters.single("simId")?.let { requireNotNull(uuid(it)) }
        val senders = parameters["senders"].orEmpty()
        require(senders.size <= 10 && senders.size == senders.toSet().size && senders.all { senderName.matches(it) })
        val peers = senders.mapTo(mutableSetOf()) { PeerKey.SenderId(it) }
        val result = reader.list(SmsQuery(window, peers, direction, fields, limit, literal, sim), cursor)
        access.recordRead(enrollment.caller, result is SmsReadResult.Ok)
        return when (result) {
            is SmsReadResult.Ok -> LocalResponse.ok(page(JSONArray(result.value.items.map(::message)), result.value.nextCursor))
            is SmsReadResult.Error -> result.toResponse()
        }
    }

    private suspend fun detail(id: String, parameters: Map<String, List<String>>): LocalResponse {
        require(parameters.keys.all { it == "fields" || (surface != null && it == "simId") })
        val result = reader.get(requireNotNull(uuid(id)), parameters.fields(), parameters.single("simId")?.let { requireNotNull(uuid(it)) })
        access.recordRead(enrollment.caller, result is SmsReadResult.Ok)
        return when (result) {
            is SmsReadResult.Ok -> LocalResponse.ok(message(result.value))
            is SmsReadResult.Error -> result.toResponse()
        }
    }

    private fun message(item: SmsMessage) = JSONObject().put("id", item.id.toString()).apply {
        item.observedAt?.let { put("timestamp", it.toString()) }
        item.direction?.let { put("direction", if (it == SmsDirection.INBOX) "incoming" else "outgoing") }
        (item.peer as? PeerKey.SenderId)?.let { put("sender", it.exact) }
        item.subscription?.let { put("simId", it.toString()) }
        item.body?.let { put("body", it) }
    }

    private fun page(items: JSONArray, cursor: UUID?) = JSONObject().put("items", items)
        .put("nextCursor", cursor?.toString() ?: JSONObject.NULL)

    private fun parameters(raw: String): Map<String, List<String>> {
        if (raw.isEmpty()) return emptyMap()
        val pairs = raw.split('&', limit = 24)
        require(pairs.size < 24)
        return pairs.map { item ->
            val pair = item.split('=', limit = 2)
            require(pair.size == 2 && pair[1].isNotEmpty())
            decode(pair[0]) to decode(pair[1])
        }.groupBy({ it.first }, { it.second })
    }

    private fun decode(value: String): String = URLDecoder.decode(value, "UTF-8").also { decoded ->
        require(decoded.all { it in '!'..'~' })
    }

    private fun Map<String, List<String>>.single(key: String) = get(key)?.let { requireNotNull(it.singleOrNull()) }

    private fun Map<String, List<String>>.fields(): Set<SmsField> {
        val names = get("fields") ?: return fieldNames.values.toSet()
        require(names.isNotEmpty() && names.toSet().size == names.size)
        if (surface != null) require("conversation" !in names)
        return names.mapTo(mutableSetOf()) { requireNotNull(fieldNames[it]) }
    }

    private fun millis(value: String): Long {
        require(utcInstant.matches(value))
        val instant = Instant.parse(value)
        require(instant.nano % 1_000_000 == 0)
        return instant.toEpochMilli()
    }

    private fun uuid(value: String): UUID? {
        if (!uuidText.matches(value)) return null
        return UUID.fromString(value)
    }

    private fun withoutQuery(query: Map<String, List<String>>, body: () -> JSONObject): LocalResponse {
        require(query.isEmpty())
        return LocalResponse.ok(body())
    }

    private fun SmsReadResult.Error.toResponse() = when (this) {
        SmsReadResult.Error.INVALID_QUERY -> LocalResponse.invalid()
        SmsReadResult.Error.INVALID_CURSOR -> invalidCursor()
        SmsReadResult.Error.DENIED -> LocalResponse.denied()
        SmsReadResult.Error.NOT_FOUND -> notFound()
        SmsReadResult.Error.UNAVAILABLE -> LocalResponse.paused()
    }

    private fun invalidCursor() = LocalResponse.error(400, "Bad Request", "INVALID_CURSOR", "Invalid cursor.")
    private fun notFound() = LocalResponse.error(404, "Not Found", "NOT_FOUND", "Resource not found.")
    private fun disabled() = LocalResponse.error(403, "Forbidden", "FEATURE_DISABLED", "Route disabled in this preview.")

    private fun digest(secret: String) = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))

    private inline fun validated(action: () -> LocalResponse): LocalResponse = try {
        action()
    } catch (_: IllegalArgumentException) {
        LocalResponse.invalid()
    } catch (_: DateTimeParseException) {
        LocalResponse.invalid()
    }

    private companion object {
        val scopes = listOf("status:read", "permissions:read", "client:read", "scopes:read", "messages:read")
        val listParameters = setOf("from", "until", "direction", "limit", "cursor", "fields", "senderIds")
        val senderName = Regex("[A-Z0-9-]{1,32}")
        val utcInstant = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,3})?Z")
        val uuidText = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
        val fieldNames = mapOf("timestamp" to SmsField.OBSERVED_AT, "direction" to SmsField.DIRECTION,
            "sender" to SmsField.PEER, "conversation" to SmsField.CONVERSATION, "body" to SmsField.BODY, "simId" to SmsField.SUBSCRIPTION)
    }
}

internal fun fixtureAuthError(missing: Boolean) = LocalResponse.error(
    401, "Unauthorized", if (missing) "AUTH_REQUIRED" else "INVALID_CREDENTIAL", "Authentication failed.",
    "WWW-Authenticate: Bearer realm=\"AndHub fixture\"\r\n",
)
