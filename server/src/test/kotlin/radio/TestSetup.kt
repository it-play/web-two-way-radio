package radio

import com.sun.net.httpserver.HttpServer
import io.vaxcer.VaxcerBuilder
import io.vaxcer.test.VaxcerTestConfigurer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.CopyOnWriteArrayList

const val ORIGIN = "https://app.test"

/** Stands in for Microsoft Foundry, so tests cover the real HTTP requests. */
object FakeFoundry {
    data class Request(val path: String, val apiKey: String?, val contentType: String, val body: String)

    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var status = 200
    @Volatile var heard = ""
    @Volatile var stopReason = "end_turn"

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = exchange.requestBody.readAllBytes().decodeToString()
            requests += Request(
                exchange.requestURI.toString(),
                exchange.requestHeaders.run { getFirst("x-api-key") ?: getFirst("Ocp-Apim-Subscription-Key") },
                exchange.requestHeaders.getFirst("Content-Type"),
                body,
            )
            val response = if ("/speechtotext/" in exchange.requestURI.path) {
                """{"durationMilliseconds":1500,"combinedPhrases":[${if (heard.isEmpty()) "" else """{"text":"$heard"}"""}]}"""
            } else {
                """{"type":"message","role":"assistant","stop_reason":"$stopReason","content":[
                   {"type":"thinking","thinking":"","signature":"x"},
                   {"type":"text","text":"{\"text\":\"교정: $heard\",\"summary\":\"요약\"}"}]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(status, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"

    fun reset(heard: String, status: Int = 200, stopReason: String = "end_turn") {
        requests.clear()
        this.heard = heard
        this.status = status
        this.stopReason = stopReason
    }
}

/** Runs the application on an empty `radio_test` database. Needs `docker compose up -d db`. */
class TestSetup : VaxcerTestConfigurer {
    override fun configure(builder: VaxcerBuilder) {
        DriverManager.getConnection("jdbc:postgresql://localhost:5433/radio", "radio", "radio").use { connection ->
            connection.createStatement().use {
                it.execute("DROP DATABASE IF EXISTS radio_test WITH (FORCE)")
                it.execute("CREATE DATABASE radio_test")
            }
        }
        builder.properties(
            "vaxcer.data.datasource.url" to "r2dbc:postgresql://localhost:5433/radio_test",
            "vaxcer.server.cors.allowed-origins" to ORIGIN,
            "app.web-origin" to ORIGIN,
            "app.audio-dir" to Files.createTempDirectory("radio-audio").toString(),
            "app.reprocess-cron" to "0 0 1 1 *",
            "app.foundry.endpoint" to FakeFoundry.url,
            "app.foundry.api-key" to "test-key",
            "app.foundry.text-deployment" to "text-model",
        )
    }
}
