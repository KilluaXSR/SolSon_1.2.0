package com.solson.feature.websearch

import com.solson.core.model.AppLanguage
import com.solson.core.model.WebSearchProviderKind
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebSearchClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `uses Brave Search JSON API when key is provided`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "web": {
                        "results": [
                          {
                            "title": "Qwen3 Release",
                            "url": "https://example.org/qwen3",
                            "description": "<b>Qwen3</b> models run on edge devices."
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
        )

        val client = WebSearchClient(braveEndpoint = server.url("/res/v1/web/search").toString())
        val response = client.search("Qwen3", braveApiKey = "test-key", language = AppLanguage.EN)

        assertEquals(WebSearchProviderKind.BRAVE_API, response.provider)
        assertNull(response.errorMessage)
        assertEquals(1, response.results.size)
        assertEquals("Qwen3 models run on edge devices.", response.results.first().snippet)
        val recorded = server.takeRequest()
        assertEquals("test-key", recorded.getHeader("X-Subscription-Token"))
    }

    @Test
    fun `falls back to Wikipedia JSON API when Brave key is blank`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "query": {
                        "search": [
                          {
                            "title": "Llama.cpp",
                            "snippet": "<span class=\"searchmatch\">Inference</span> engine in C++.",
                            "pageid": 42
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
        )

        val client = WebSearchClient(wikipediaEndpointOverride = server.url("/w/api.php").toString())
        val response = client.search("llama.cpp", braveApiKey = "", language = AppLanguage.EN)

        assertEquals(WebSearchProviderKind.WIKIPEDIA_API, response.provider)
        assertNull(response.errorMessage)
        assertEquals(1, response.results.size)
        assertEquals("Inference engine in C++.", response.results.first().snippet)
    }

    @Test
    fun `returns graceful error on HTTP failure`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429))
        val client = WebSearchClient(braveEndpoint = server.url("/res/v1/web/search").toString())
        val response = client.search("offline test", braveApiKey = "k", language = AppLanguage.EN)

        assertTrue(response.results.isEmpty())
        assertNotNull(response.errorMessage)
    }

    @Test
    fun `filters non-http(s) URLs and sends updated User-Agent`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "web": {
                        "results": [
                          {
                            "title": "Valid",
                            "url": "https://example.org/ok",
                            "description": "Safe link"
                          },
                          {
                            "title": "BlockedJS",
                            "url": "javascript:alert(1)",
                            "description": "Unsafe scheme"
                          },
                          {
                            "title": "BlockedFile",
                            "url": "file:///etc/passwd",
                            "description": "Local scheme"
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
        )

        val client = WebSearchClient(braveEndpoint = server.url("/res/v1/web/search").toString())
        val response = client.search("security", braveApiKey = "k", language = AppLanguage.EN)

        assertEquals(1, response.results.size)
        assertEquals("https://example.org/ok", response.results.first().url)
        val recorded = server.takeRequest()
        assertEquals("SolSon-Android/1.2", recorded.getHeader("User-Agent"))
    }

    @Test
    fun `rejects oversized search response bodies cleanly`() = runTest {
        val oversized = "a".repeat((2 * 1024 * 1024) + 128)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(oversized)
        )

        val client = WebSearchClient(braveEndpoint = server.url("/res/v1/web/search").toString())
        val response = client.search("large", braveApiKey = "k", language = AppLanguage.EN)

        assertTrue(response.results.isEmpty())
        assertNotNull(response.errorMessage)
        assertTrue(response.errorMessage!!.contains("size limit", ignoreCase = true))
    }
}
