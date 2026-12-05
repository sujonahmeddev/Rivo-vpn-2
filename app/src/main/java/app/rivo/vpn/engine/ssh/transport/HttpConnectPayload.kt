package app.rivo.vpn.engine.ssh.transport

/**
 * The HTTP request a user configures in the "Payload" field, and the HTTP
 * response that answers it.
 *
 * Both halves are parsed as HTTP rather than treated as opaque text. That
 * matters in two places:
 *
 *  * A payload that is not a valid HTTP request is rejected *before* a socket
 *    is opened. Sending garbage to a proxy gets a garbage answer, and the user
 *    then blames the server.
 *  * A response is accepted only when its status *code* matches what the user
 *    expects. Searching the response for the substring "200" finds it inside
 *    `HTTP/1.1 407 Proxy Authentication Required` followed by a body quoting
 *    the word — that is how a rejected request gets mistaken for a tunnel.
 */
object HttpConnectPayload {

    /** Placeholder values substituted into the payload. */
    data class Targets(
        val sshHost: String,
        val sshPort: Int,
        val proxyHost: String = "",
        val proxyPort: Int = 0,
    ) {
        val hostPort: String get() = "$sshHost:$sshPort"
    }

    /**
     * Replaces `[host_port]`-style placeholders with the real values.
     *
     * Substitution is single-pass over the original text, so a hostname that
     * itself contains a placeholder-looking sequence cannot cause a second
     * substitution round.
     */
    fun substitute(payload: String, targets: Targets): String {
        val map = linkedMapOf(
            "[host_port]" to targets.hostPort,
            "[ssh_host_port]" to targets.hostPort,
            "[host]" to targets.sshHost,
            "[ssh_host]" to targets.sshHost,
            "[port]" to targets.sshPort.toString(),
            "[ssh_port]" to targets.sshPort.toString(),
            "[proxy_host]" to targets.proxyHost,
            "[proxy_port]" to if (targets.proxyPort > 0) targets.proxyPort.toString() else "",
        )
        val out = StringBuilder(payload.length + 64)
        var i = 0
        while (i < payload.length) {
            val ch = payload[i]
            if (ch != '[') {
                out.append(ch)
                i++
                continue
            }
            val close = payload.indexOf(']', i)
            if (close < 0) {
                out.append(ch)
                i++
                continue
            }
            val token = payload.substring(i, close + 1)
            val replacement = map[token.lowercase()]
            if (replacement != null) {
                out.append(replacement)
                i = close + 1
            } else {
                // An unrecognised [...] is left alone here; validate() reports it.
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    /** Placeholders still present after substitution, lower-cased and de-duplicated. */
    fun unresolvedPlaceholders(payload: String): List<String> =
        Regex("\\[[a-z0-9_]+]", RegexOption.IGNORE_CASE)
            .findAll(payload)
            .map { it.value.lowercase() }
            .filter { it !in KNOWN_PLACEHOLDERS }
            .distinct()
            .toList()

    private val KNOWN_PLACEHOLDERS = setOf(
        "[host_port]", "[ssh_host_port]", "[host]", "[ssh_host]",
        "[port]", "[ssh_port]", "[proxy_host]", "[proxy_port]",
    )

    /** Result of a structural check of the payload. */
    sealed interface PayloadCheck {
        data object Valid : PayloadCheck
        data class Invalid(val reason: String) : PayloadCheck
    }

    /**
     * Structural validation of an HTTP request.
     *
     * Deliberately permissive about *which* method and headers are used — the
     * whole point of the field is that the user knows something about their
     * server that we do not. It is strict about *shape*, because a malformed
     * request line is what actually fails.
     */
    fun validate(payload: String, targets: Targets): PayloadCheck {
        val text = payload.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return PayloadCheck.Invalid("Payload is empty")
        if (text.length > MAX_PAYLOAD_BYTES) {
            return PayloadCheck.Invalid("Payload is longer than $MAX_PAYLOAD_BYTES characters")
        }

        val lines = text.split('\n')
        val requestLine = lines.first().trim()
        val parts = requestLine.split(' ').filter { it.isNotEmpty() }
        if (parts.size != 3) {
            return PayloadCheck.Invalid(
                "First line must be \"METHOD target HTTP/1.1\", e.g. " +
                    "\"CONNECT [host_port] HTTP/1.1\""
            )
        }
        val method = parts[0]
        if (!METHOD_TOKEN.matches(method)) {
            return PayloadCheck.Invalid("Method \"$method\" is not a valid HTTP method token")
        }
        if (!parts[2].matches(VERSION_TOKEN)) {
            return PayloadCheck.Invalid("Request must end with an HTTP version such as HTTP/1.1")
        }

        // Unknown [tokens] anywhere in the request — including header lines —
        // are rejected rather than transmitted literally.
        val leftover = unresolvedPlaceholders(text)
        if (leftover.isNotEmpty()) {
            return PayloadCheck.Invalid(
                "Unknown placeholder ${leftover.first()} — use [host_port], [host], [port]"
            )
        }

        for (index in 1 until lines.size) {
            val header = lines[index].trim()
            if (header.isEmpty()) continue
            val colon = header.indexOf(':')
            if (colon <= 0) {
                return PayloadCheck.Invalid("Header line ${index + 1} is missing a colon: \"$header\"")
            }
            val name = header.substring(0, colon).trim()
            if (!HEADER_NAME.matches(name)) {
                return PayloadCheck.Invalid("Header name \"$name\" contains invalid characters")
            }
        }
        return PayloadCheck.Valid
    }

    /**
     * The request actually written to the socket.
     *
     * Line endings are normalised to CRLF because that is what HTTP requires;
     * the user's choice of line breaks is a text-editor detail, not part of
     * their payload. Nothing else is added — the prompt is explicit that we
     * must not append headers the user did not ask for.
     */
    fun build(payload: String, targets: Targets): String {
        val body = substitute(payload.replace("\r\n", "\n"), targets)
            .trim()
            .split('\n')
            .joinToString("\r\n") { it.trimEnd() }
        return body + "\r\n\r\n"
    }

    /**
     * A minimal CONNECT request, used when the user picked an HTTP proxy but
     * left the payload blank.
     */
    fun defaultConnect(targets: Targets): String =
        "CONNECT ${targets.hostPort} HTTP/1.1\r\n" +
            "Host: ${targets.hostPort}\r\n" +
            "Proxy-Connection: Keep-Alive\r\n" +
            "\r\n"

    // ------------------------------------------------------------------
    // Response
    // ------------------------------------------------------------------

    /** A parsed HTTP response head. */
    data class Response(
        val httpVersion: String,
        val statusCode: Int,
        val reason: String,
        val headers: Map<String, String>,
    ) {
        val statusLine: String get() = "$httpVersion $statusCode $reason".trim()
    }

    sealed interface ReadResult {
        data class Parsed(val response: Response, val raw: String) : ReadResult
        data class Malformed(val reason: String, val raw: String) : ReadResult
        data class Incomplete(val reason: String, val raw: String) : ReadResult
    }

    /**
     * The status a user configured, e.g. `"200 Connection established"`.
     *
     * Only the numeric code is treated as significant. Reason phrases vary
     * between proxies (`200 Connection established` / `200 Connection
     * Established` / `200 OK`) and are not part of what the server guarantees,
     * so matching them exactly would reject working proxies. The code is what
     * actually says whether the tunnel opened.
     */
    data class Expected(val code: Int, val text: String)

    fun parseExpected(text: String): Expected? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        // Three shapes are accepted, because all three mean the same thing to
        // the user and appear in real proxy dropdowns: a bare code ("200"), a
        // code with a reason ("200 Connection established") and a full status
        // line ("HTTP/1.1 200 OK").
        val code = (STATUS_LINE.find(trimmed)?.let { it.groupValues[2] })?.toIntOrNull()
            ?: EXPECTED_LEADING_CODE.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        return if (code in 100..599) Expected(code, trimmed) else null
    }

    /**
     * Compares a parsed response against the user's expectation.
     *
     * Returns null when they match, or a message explaining the mismatch.
     */
    fun checkResponse(expected: Expected, actual: Response): String? {
        if (actual.statusCode == expected.code) return null
        return describeRejection(actual, expected)
    }

    /** A user-facing explanation of why a response was not accepted. */
    fun describeRejection(actual: Response, expected: Expected?): String {
        val wanted = expected?.text ?: "a 2xx status"
        return when (actual.statusCode) {
            407 -> "Proxy authentication required (server answered 407) — check the proxy username and password"
            403 -> "Proxy rejected the request (403 ${actual.reason})"
            405 -> "Proxy does not allow CONNECT here (405 ${actual.reason})"
            502, 503, 504 ->
                "Proxy could not reach the SSH server (${actual.statusCode} ${actual.reason}) — " +
                    "check the SSH address and port"
            in 200..299 ->
                "Server answered ${actual.statusLine}, but $wanted was expected"
            else -> "Server answered ${actual.statusLine}, not $wanted"
        }
    }

    /**
     * Reads one HTTP response head from [input], stopping exactly at the blank
     * line that ends it.
     *
     * Byte-at-a-time on purpose. A buffered read would pull part of the SSH
     * handshake — which the server may already have sent into the same TCP
     * stream — into our buffer, and the SSH client would then start mid-packet.
     * The head is a few hundred bytes, so the cost is irrelevant next to
     * corrupting the session.
     */
    fun read(
        input: java.io.InputStream,
        deadlineMs: Long,
        maxBytes: Int = MAX_RESPONSE_BYTES,
    ): ReadResult {
        val buffer = java.io.ByteArrayOutputStream(256)
        val start = System.currentTimeMillis()
        var state = 0 // 0:none 1:CR 2:CRLF 3:CRLFCR
        while (true) {
            if (System.currentTimeMillis() - start > deadlineMs) {
                return ReadResult.Incomplete("No complete HTTP response within ${deadlineMs / 1000}s", buffer.toString("ISO-8859-1"))
            }
            val b = try {
                input.read()
            } catch (e: java.net.SocketTimeoutException) {
                return ReadResult.Incomplete("Timed out waiting for the HTTP response", buffer.toString("ISO-8859-1"))
            } catch (e: java.io.IOException) {
                return ReadResult.Incomplete(
                    "Connection closed while reading the HTTP response",
                    buffer.toString("ISO-8859-1"),
                )
            }
            if (b < 0) {
                val raw = buffer.toString("ISO-8859-1")
                if (raw.isBlank()) return ReadResult.Incomplete("Server closed the connection without answering", raw)
                return ReadResult.Incomplete("Server closed the connection mid-response", raw)
            }
            buffer.write(b)
            if (buffer.size() > maxBytes) {
                return ReadResult.Malformed("Response head is larger than $maxBytes bytes", buffer.toString("ISO-8859-1"))
            }
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && state == 1 -> 2
                b == '\r'.code && state == 3 -> 3
                b == '\n'.code && state == 3 -> {
                    // CRLFCRLF is complete; drop it, the head ends before it.
                    val raw = buffer.toString("ISO-8859-1")
                    return parse(raw.removeSuffix("\r\n\r\n"))
                }
                b == '\n'.code -> state
                else -> 0
            }
        }
    }

    /** Parses a response head that has already been read off the wire. */
    fun parse(raw: String): ReadResult {
        val lines = raw.split("\r\n")
        val statusLine = lines.firstOrNull()?.trim().orEmpty()
        val match = STATUS_LINE.find(statusLine)
            ?: return ReadResult.Malformed(
                "Not an HTTP response: \"${statusLine.take(60)}\"",
                raw,
            )
        val code = match.groupValues[2].toIntOrNull()
            ?: return ReadResult.Malformed("Unreadable HTTP status code", raw)
        if (code !in 100..599) {
            return ReadResult.Malformed("HTTP status $code is out of range", raw)
        }
        val headers = linkedMapOf<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) return ReadResult.Malformed("Malformed header line: \"${line.take(60)}\"", raw)
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return ReadResult.Parsed(
            Response(
                httpVersion = match.groupValues[1],
                statusCode = code,
                reason = statusLine.substring(match.range.last + 1).trim(),
                headers = headers,
            ),
            raw,
        )
    }

    // A status line: HTTP/x.y <code> <reason>
    // HTTP-version TAB version digits such as 1.1/2.0. Group 2 is the status code.
    private val STATUS_LINE = Regex("^HTTP/(\\d+(?:\\.\\d+)?)\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)
    // "200 Connection established": a code with a reason phrase, as proxies write it.
    private val EXPECTED_LEADING_CODE = Regex("^(\\d{3})(?:\\s|$)")
    private val METHOD_TOKEN = Regex("^[A-Za-z][A-Za-z0-9!#$%&'*+.^_`|~-]*$")
    private val VERSION_TOKEN = Regex("^HTTP/\\d(?:\\.\\d)?$", RegexOption.IGNORE_CASE)
    private val HEADER_NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")

    const val MAX_PAYLOAD_BYTES = 8192
    const val MAX_RESPONSE_BYTES = 16384
}
