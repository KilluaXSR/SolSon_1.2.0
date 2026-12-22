package com.solson.feature.websearch

import com.solson.core.model.AppLanguage
import com.solson.core.model.WebSearchProviderKind
import com.solson.core.model.WebSearchResponse
import com.solson.core.model.WebSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class WebSearchClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build(),
    private val braveEndpoint: String = "https://api.search.brave.com/res/v1/web/search",
    private val wikipediaEndpointOverride: String? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun search(
        query: String,
        braveApiKey: String,
        language: AppLanguage,
        maxResults: Int = 5
    ): WebSearchResponse = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) {
            return@withContext WebSearchResponse(
                query = query,
                provider = WebSearchProviderKind.WIKIPEDIA_API,
                results = emptyList(),
                errorMessage = "Empty search query"
            )
        }

        val trimmedKey = braveApiKey.trim()
        if (trimmedKey.isNotEmpty()) {
            searchBrave(cleaned, trimmedKey, maxResults)
        } else {
            searchWikipedia(cleaned, language, maxResults)
        }
    }

    private fun searchBrave(query: String, apiKey: String, maxResults: Int): WebSearchResponse {
        val url = braveEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("count", maxResults.coerceIn(1, 10).toString())
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", apiKey)
            .header("User-Agent", "SolSon-Android/1.2")
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errorMsg = when (resp.code) {
                        401, 403 -> "Brave Search authentication failed (HTTP ${resp.code})"
                        429 -> "Brave Search rate limit exceeded (HTTP 429)"
                        else -> "Brave Search HTTP ${resp.code}"
                    }
                    return WebSearchResponse(
                        query = query,
                        provider = WebSearchProviderKind.BRAVE_API,
                        results = emptyList(),
                        errorMessage = errorMsg
                    )
                }
                val body = readBodyBounded(resp)
                val decoded = json.decodeFromString<BraveSearchPayload>(body)
                val items = decoded.web?.results.orEmpty()
                    .filter { isSafeWebUrl(it.url) }
                    .take(maxResults)
                    .map { r ->
                        WebSearchResult(
                            title = r.title,
                            url = r.url.trim(),
                            snippet = stripHtml(r.description),
                            source = "Brave Search"
                        )
                    }
                WebSearchResponse(
                    query = query,
                    provider = WebSearchProviderKind.BRAVE_API,
                    results = items
                )
            }
        }.getOrElse { err ->
            WebSearchResponse(
                query = query,
                provider = WebSearchProviderKind.BRAVE_API,
                results = emptyList(),
                errorMessage = err.message ?: "Network error during Brave search"
            )
        }
    }

    private fun searchWikipedia(query: String, language: AppLanguage, maxResults: Int): WebSearchResponse {
        val useArabic = language == AppLanguage.AR || query.any { it in '\u0600'..'\u06FF' }
        val langHost = if (useArabic) "ar" else "en"
        val baseUrl = wikipediaEndpointOverride ?: "https://$langHost.wikipedia.org/w/api.php"
        val articleBase = "https://$langHost.wikipedia.org/wiki/"

        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("list", "search")
            .addQueryParameter("format", "json")
            .addQueryParameter("utf8", "1")
            .addQueryParameter("srlimit", maxResults.coerceIn(1, 10).toString())
            .addQueryParameter("srsearch", query)
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "SolSon-Android/1.2 (local-assistant)")
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errorMsg = if (resp.code == 429) {
                        "Wikipedia rate limit exceeded (HTTP 429)"
                    } else {
                        "Wikipedia API HTTP ${resp.code}"
                    }
                    return WebSearchResponse(
                        query = query,
                        provider = WebSearchProviderKind.WIKIPEDIA_API,
                        results = emptyList(),
                        errorMessage = errorMsg
                    )
                }
                val body = readBodyBounded(resp)
                val decoded = json.decodeFromString<WikipediaSearchPayload>(body)
                val items = decoded.query?.search.orEmpty().take(maxResults).map { entry ->
                    val slug = java.net.URLEncoder.encode(entry.title.replace(' ', '_'), "UTF-8")
                    WebSearchResult(
                        title = entry.title,
                        url = articleBase + slug,
                        snippet = stripHtml(entry.snippet),
                        source = "Wikipedia ($langHost)"
                    )
                }
                WebSearchResponse(
                    query = query,
                    provider = WebSearchProviderKind.WIKIPEDIA_API,
                    results = items
                )
            }
        }.getOrElse { err ->
            WebSearchResponse(
                query = query,
                provider = WebSearchProviderKind.WIKIPEDIA_API,
                results = emptyList(),
                errorMessage = err.message ?: "Offline or network error during Wikipedia search"
            )
        }
    }

    private fun isSafeWebUrl(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    private fun readBodyBounded(resp: okhttp3.Response, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        val body = resp.body ?: return ""
        val declared = body.contentLength()
        if (declared > maxBytes) {
            error("Search response exceeded safe size limit.")
        }
        val stream = body.byteStream()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                error("Search response exceeded safe size limit.")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun stripHtml(raw: String): String =
        raw.replace(Regex("<[^>]+>"), " ")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }

    @Serializable
    private data class BraveSearchPayload(val web: BraveWebBlock? = null)

    @Serializable
    private data class BraveWebBlock(val results: List<BraveResultItem> = emptyList())

    @Serializable
    private data class BraveResultItem(
        val title: String = "",
        val url: String = "",
        val description: String = ""
    )

    @Serializable
    private data class WikipediaSearchPayload(val query: WikipediaQueryBlock? = null)

    @Serializable
    private data class WikipediaQueryBlock(val search: List<WikipediaSearchItem> = emptyList())

    @Serializable
    private data class WikipediaSearchItem(
        val title: String = "",
        val snippet: String = "",
        @SerialName("pageid") val pageId: Long = 0L
    )
}
