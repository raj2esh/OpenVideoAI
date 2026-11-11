package app.openvideoai.data.api

import java.net.URI

/** Decides whether a server URL may be used. Plain http is allowed only for hosts that are not on the public internet. */
object ServerUrlPolicy {
    sealed class Result {
        data class Ok(val normalized: String, val isLocal: Boolean) : Result()
        data class Rejected(val reason: String) : Result()
    }

    fun check(raw: String): Result {
        val s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return Result.Rejected("Enter a server address")
        val withScheme = if ("://" in s) s else "http://$s"
        val uri = try { URI(withScheme) } catch (e: Exception) { return Result.Rejected("Not a valid address") }
        val host = uri.host ?: return Result.Rejected("Not a valid address")
        if (uri.scheme != "http" && uri.scheme != "https") return Result.Rejected("Only http:// or https:// is supported")
        if (uri.userInfo != null) return Result.Rejected("Do not put credentials in the URL; use the access token field")
        val local = isLocalHost(host)
        if (uri.scheme == "http" && !local) return Result.Rejected("Plain http is only allowed for servers on your local network. Use https:// for remote servers.")
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return Result.Ok("${uri.scheme}://$host$port${uri.path.orEmpty().trimEnd('/')}", local)
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().removePrefix("[").removeSuffix("]")
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h == "::1") return true
        val p = h.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254)
    }
}
