package com.orcamobile.core.printer.http

import java.security.MessageDigest
import java.security.SecureRandom
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * HTTP Digest authentication (RFC 7616, MD5, `qop=auth`), as curl's
 * `CURLAUTH_DIGEST` signs desktop OrcaSlicer's PrusaLink and UltiMaker
 * requests: answers the host's 401 challenge once.
 */
internal class DigestAuthenticator(private val user: String, private val password: String) : Authenticator {
    private val random = SecureRandom()

    override fun authenticate(route: Route?, response: Response): Request? {
        // Already answered once: the credentials are wrong.
        if (response.request.header("Authorization") != null) return null
        val challenge = response.headers("WWW-Authenticate").firstOrNull { it.trim().startsWith("Digest", ignoreCase = true) } ?: return null
        val params = parseChallenge(challenge)
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        val algorithm = params["algorithm"] ?: "MD5"
        if (!algorithm.equals("MD5", ignoreCase = true)) return null
        val qop = params["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }

        val url = response.request.url
        val uri = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val ha1 = md5("$user:$realm:$password")
        val ha2 = md5("${response.request.method}:$uri")
        val nc = "00000001"
        val cnonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val digest = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")

        val header = buildString {
            append("Digest username=\"").append(user).append("\", realm=\"").append(realm)
            append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri)
            append("\", algorithm=").append(algorithm).append(", response=\"").append(digest).append('"')
            params["opaque"]?.let { append(", opaque=\"").append(it).append('"') }
            if (qop != null) append(", qop=").append(qop).append(", nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"')
        }
        return response.request.newBuilder().header("Authorization", header).build()
    }

    internal companion object {
        /** `Digest realm="x", nonce="y", qop="auth,auth-int"` → its parameters. */
        fun parseChallenge(header: String): Map<String, String> {
            val body = header.trim().substringAfter(' ', "")
            val out = mutableMapOf<String, String>()
            Regex("""(\w+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^,\s]+))""").findAll(body).forEach { match ->
                out[match.groupValues[1].lowercase()] = match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            return out
        }

        fun md5(text: String): String =
            MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
