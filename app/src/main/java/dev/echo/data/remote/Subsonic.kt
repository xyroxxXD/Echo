package dev.echo.data.remote

import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class ServerFailure(message: String) : IOException(message)

internal fun digest(algorithm: String, bytes: ByteArray) =
    MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it) }

internal fun fingerprint(text: String) = digest("SHA-256", text.toByteArray())

/** Only this opaque reference may enter Media3, the database, backups and widgets. */
internal fun remoteId(scope: String, id: String): String {
    require(id.isNotBlank() && id.length <= 512)
    return "nav:$scope:" + Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray())
}

internal fun songId(ref: String, scope: String): String {
    if (!ref.startsWith("nav:$scope:"))
        throw ServerFailure("Connect the account that owns this song.")
    return String(Base64.getUrlDecoder().decode(ref.substringAfterLast(':')), Charsets.UTF_8)
}

internal fun serverUrl(raw: String): HttpUrl {
    val url = raw.trim().toHttpUrlOrNull()
    if (
        url == null ||
            !url.isHttps ||
            url.username.isNotEmpty() ||
            url.password.isNotEmpty() ||
            url.query != null ||
            url.fragment != null
    )
        throw ServerFailure("Enter an HTTPS server address without credentials, query or fragment.")
    return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build()
}

internal class Login(val base: HttpUrl, val user: String, val password: String) {
    val scope = fingerprint(base.toString() + "\n" + user)

    // Subsonic 1.13+ token authentication. A new salt is required for every request.
    fun request(method: String, params: Map<String, String>, range: Long = 0): Request {
        val salt =
            ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val token = digest("MD5", (password + salt).toByteArray())
        val builder = base.newBuilder().addPathSegment("rest").addPathSegment("$method.view")
        for ((k, v) in
            mapOf(
                "u" to user,
                "s" to salt,
                "t" to token,
                "v" to "1.16.1",
                "c" to "Echo",
                "f" to "json",
            ) + params) builder.addQueryParameter(k, v)
        return Request.Builder()
            .url(builder.build())
            .header("Accept-Encoding", "identity")
            .apply { if (range > 0) header("Range", "bytes=$range-") }
            .build()
    }

    companion object {
        private val random = SecureRandom()
    }
}

internal fun safeError(e: Throwable): String =
    when (e) {
        is ServerFailure -> e.message ?: "Server request failed."
        is javax.net.ssl.SSLException -> "Secure connection failed. Check the server certificate."
        is java.net.SocketTimeoutException -> "The server timed out. Try again."
        is IOException -> "Cannot reach Navidrome. Check the address and connection."
        else -> "Could not read the server response."
    }

internal fun InputStream.limited(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > max) throw ServerFailure("The server response is too large.")
        out.write(buffer, 0, n)
    }
}

internal fun Response.checked(binary: Boolean = false): Response {
    val mime = header("Content-Type").orEmpty().lowercase()
    val problem =
        when {
            code == 401 || code == 403 -> "Access denied. Check the username and password."
            code in 300..399 -> "Use the final HTTPS address. Redirects are blocked."
            code == 404 -> "Endpoint not found. Check the server address and base path."
            !isSuccessful -> "Server request failed (HTTP $code)."
            mime.contains("html") -> "Expected Navidrome. Check the address and reverse proxy."
            binary && (mime.contains("json") || mime.contains("xml") || mime.startsWith("text/")) ->
                "Server did not return media. Check access or reconnect."
            else -> null
        }
    if (problem != null) {
        close()
        throw ServerFailure(problem)
    }
    return this
}
