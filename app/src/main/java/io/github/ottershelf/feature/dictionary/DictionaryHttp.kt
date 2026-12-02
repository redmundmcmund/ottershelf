package io.github.ottershelf.feature.dictionary

import io.github.ottershelf.feature.reader.lookup.LookupHttp
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The HTTP client for dictionary downloads, and nothing else: built from a bare builder (never the
 * account's `Api.client`), no cookies, no cache. [DownloadGuard] runs before every request and on
 * every redirect hop: https only, to the hosts the catalogs live on (this project's GitHub releases,
 * which redirect to githubusercontent.com, and FreeDict), no credential headers, the app's
 * User-Agent. A long read timeout: the English pack is large.
 */
internal object DictionaryHttp {

    val client: OkHttpClient by lazy { newClient() }

    fun newClient(allowHost: (String) -> Boolean = ::isAllowedHost): OkHttpClient {
        val guard = DownloadGuard(LookupHttp.userAgent, allowHost)
        return OkHttpClient.Builder()
            .addInterceptor(guard)
            .addNetworkInterceptor(guard)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val DOMAINS = listOf("github.com", "githubusercontent.com", "freedict.org")

    /** `github.com`, `release-assets.githubusercontent.com`, `download.freedict.org`...: compared on the parsed host. */
    fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return DOMAINS.any { h == it || h.endsWith(".$it") }
    }
}

internal class DownloadGuard(private val userAgent: String, private val allowHost: (String) -> Boolean) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (!url.isHttps) throw IOException("Dictionary downloads only use https")
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || !allowHost(url.host)) {
            throw IOException("Dictionary downloads don't go to ${url.host}")
        }
        val clean = request.newBuilder()
            .removeHeader("Authorization")
            .removeHeader("Proxy-Authorization")
            .removeHeader("Cookie")
            .header("User-Agent", userAgent)
            .build()
        return chain.proceed(clean)
    }
}
