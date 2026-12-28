package radio

import io.vaxcer.data.DatabaseClient
import io.vaxcer.test.TestClient
import io.vaxcer.test.TestWebSocket
import io.vaxcer.test.VaxcerTest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import radio.ai.ReprocessJob
import radio.auth.Users

private const val PASSWORD = "correct horse"

@VaxcerTest(App::class, configurer = TestSetup::class)
class AppTest(
    private val client: TestClient,
    private val users: Users,
    private val db: DatabaseClient,
    private val job: ReprocessJob,
) {
    private class Account(val id: Long, val cookie: String)

    private fun account(role: Role = Role.MEMBER): Account = runBlocking {
        val loginId = "user-${UUID.randomUUID()}"
        val user = users.create(CreateUserRequest(loginId, "이름$loginId", "개발", PASSWORD, role))!!
        Account(user.id, radio.auth.Sessions(db).create(user.id))
    }

    private fun channel(vararg members: Account): Long = runBlocking {
        radio.channel.Channels(db).run {
            create("채널 ${UUID.randomUUID()}")!!.id.also { id -> setMembers(id, members.map { it.id }.toSet()) }
        }
    }

    private fun upload(
        account: Account,
        channelId: Long,
        clipId: UUID = UUID.randomUUID(),
        text: String? = "남풍 완료",
        startedAt: Long = System.currentTimeMillis(),
        type: String = "audio/webm;codecs=opus",
    ) = client.post("/channels/$channelId/clips") {
        header("Origin", ORIGIN)
        cookie("session", account.cookie)
        multipart {
            field("clipId", clipId.toString())
            field("startedAt", startedAt.toString())
            field("durationMs", "1500")
            text?.let { field("textV1", it) }
            file("file", "../../evil.webm", AUDIO, type)
        }
    }

    private fun get(path: String, account: Account) = client.get(path) { cookie("session", account.cookie) }

    private fun ticket(account: Account, channelId: Long) = client.post("/channels/$channelId/ticket") {
        header("Origin", ORIGIN)
        cookie("session", account.cookie)
    }

    private fun connect(
        account: Account,
        channelId: Long,
        origin: String = ORIGIN,
        ticket: String = ticket(account, channelId).body<TicketDto>().ticket,
    ): TestWebSocket = client.webSocket("/ws/channels/$channelId?ticket=$ticket", mapOf("Origin" to origin))

    private fun TestWebSocket.next() = wsJson.decodeFromString(ServerMessage.serializer(), receiveText())
    private fun TestWebSocket.say(message: ClientMessage) =
        send(wsJson.encodeToString(ClientMessage.serializer(), message))

    @Test
    fun `sign in sets a protected cookie and sign out ends the session`() {
        val loginId = "login-${UUID.randomUUID()}"
        runBlocking { users.create(CreateUserRequest(loginId, "이름", "", PASSWORD, Role.MEMBER)) }
        client.post("/auth/login", LoginRequest(loginId, "wrong password")) { header("Origin", ORIGIN) }.expectStatus(401)
        client.post("/auth/login", LoginRequest(loginId, PASSWORD)) { header("Origin", "https://evil.test") }
            .expectStatus(403)
        val signedIn = client.post("/auth/login", LoginRequest(loginId, PASSWORD)) { header("Origin", ORIGIN) }
            .expectStatus(204)
        for (attribute in listOf("HttpOnly", "Secure", "SameSite=Lax")) {
            assertContains(signedIn.header("Set-Cookie")!!, attribute)
        }
        val cookie = signedIn.cookies.getValue("session")
        client.get("/me") { cookie("session", cookie) }.expectStatus(200).expectJson("/name", "이름")
        client.post("/auth/logout") { header("Origin", ORIGIN); cookie("session", cookie) }.expectStatus(204)
        client.get("/me") { cookie("session", cookie) }.expectStatus(401)
    }

    @Test
    fun `errors keep CORS headers so the browser can read them`() {
        client.get("/me") { header("Origin", ORIGIN) }.expectStatus(401)
            .expectHeader("Access-Control-Allow-Origin", ORIGIN)
            .expectHeader("Access-Control-Allow-Credentials", "true")
    }

    @Test
    fun `only administrators manage accounts`() {
        val admin = account(Role.ADMIN)
        val member = account()
        for (path in listOf("/admin/users", "//admin/users", "/admin//users/", "/admin/channels")) {
            get(path, member).expectStatus(403)
            get(path, admin).expectStatus(200)
        }
        client.request("PATCH", "/admin/users/${admin.id}", UpdateUserRequest(active = false)) {
            header("Origin", ORIGIN); cookie("session", admin.cookie)
        }.expectStatus(400)
        client.request("PATCH", "/admin/users/${member.id}", UpdateUserRequest(active = false)) {
            header("Origin", ORIGIN); cookie("session", admin.cookie)
        }.expectStatus(204)
        get("/me", member).expectStatus(401)
    }

    @Test
    fun `losing membership closes the live connection`() {
        val admin = account(Role.ADMIN)
        val member = account()
        val channelId = channel(member)
        connect(member, channelId).use { socket ->
            assertIs<ServerMessage.Welcome>(socket.next())
            client.put("/admin/channels/$channelId/members", ChannelMembersRequest(emptyList())) {
                header("Origin", ORIGIN); cookie("session", admin.cookie)
            }.expectStatus(204)
            assertEquals(1000, socket.awaitClose())
        }
    }

    @Test
    fun `clips are visible to channel members only`() {
        val speaker = account()
        val outsider = account()
        val channelId = channel(speaker)
        val id = UUID.randomUUID()
        upload(speaker, channelId, id).expectStatus(200).expectJson("/status", "UPLOADED")
        upload(outsider, channelId).expectStatus(403)
        for (path in listOf("/channels/$channelId/clips", "/channels/$channelId/members", "/clips/$id/audio")) {
            get(path, speaker).expectStatus(200)
            get(path, outsider).expectStatus(403)
            client.get(path).expectStatus(401)
        }
    }

    @Test
    fun `a live connection needs an unused ticket of a member`() {
        val member = account()
        val outsider = account()
        val channelId = channel(member)
        ticket(outsider, channelId).expectStatus(403)
        val otherChannel = ticket(outsider, channel(outsider)).body<TicketDto>().ticket
        assertFails { connect(outsider, channelId, ticket = otherChannel) }
        assertFails { connect(member, channelId, origin = "https://evil.test") }
        assertFails { connect(member, channelId, ticket = "made-up") }
        val ticket = ticket(member, channelId).body<TicketDto>().ticket
        connect(member, channelId, ticket = ticket).close()
        assertFails { connect(member, channelId, ticket = ticket) }
    }

    @Test
    fun `uploading twice keeps one clip and another user cannot reuse its id`() {
        val speaker = account()
        val other = account()
        val channelId = channel(speaker, other)
        val id = UUID.randomUUID()
        upload(speaker, channelId, id, text = "처음").expectStatus(200)
        upload(speaker, channelId, id, text = "다시").expectStatus(200).expectJson("/textV1", "처음")
        upload(other, channelId, id).expectStatus(409)
        assertEquals(1, get("/channels/$channelId/clips", speaker).json.size())
        upload(speaker, channelId, type = "text/html").expectStatus(400)
    }

    @Test
    fun `audio supports ranges and downloads under a readable name`() {
        val speaker = account()
        val channelId = channel(speaker)
        val id = UUID.randomUUID()
        upload(speaker, channelId, id)
        val full = get("/clips/$id/audio", speaker).expectHeader("Content-Type", "audio/webm")
        assertContentEquals(AUDIO, full.bytes)
        assertNull(full.header("Content-Disposition"))
        val part = client.get("/clips/$id/audio") { cookie("session", speaker.cookie); header("Range", "bytes=0-1") }
        part.expectStatus(206)
        assertContentEquals(AUDIO.copyOf(2), part.bytes)
        assertContains(get("/clips/$id/audio?download=1", speaker).header("Content-Disposition")!!, "attachment")
    }

    @Test
    fun `history filters by day, speaker and text, and pages without gaps`() {
        val a = account()
        val b = account()
        val channelId = channel(a, b)
        val start = 1_700_000_000_000
        repeat(PAGE_SIZE + 3) { upload(a, channelId, startedAt = start, text = "점검 $it") }
        val marked = UUID.randomUUID()
        upload(b, channelId, marked, startedAt = start + 5_000, text = "50% 할인")
        fun ids(query: String) = get("/channels/$channelId/clips?$query", a).expectStatus(200).body<List<ClipDto>>().map { it.id }

        val first = ids("")
        assertEquals(PAGE_SIZE, first.size)
        assertEquals(marked.toString(), first.first())
        val second = ids("before=${first.last()}")
        assertEquals(PAGE_SIZE + 4, (first + second).toSet().size)
        assertEquals(listOf(marked.toString()), ids("userId=${b.id}"))
        assertEquals(listOf(marked.toString()), ids("q=50%25"))
        assertEquals(listOf(marked.toString()), ids("from=${start + 1}&to=${start + 5_001}"))
        assertTrue(ids("to=$start").isEmpty())
    }

    @Test
    fun `talking, text and signals reach the other member live`() {
        val a = account()
        val b = account()
        val channelId = channel(a, b)
        connect(a, channelId).use { first ->
            val self = assertIs<ServerMessage.Welcome>(first.next())
            connect(b, channelId).use { second ->
                val welcome = assertIs<ServerMessage.Welcome>(second.next())
                assertEquals(listOf(self.selfId), welcome.peers.map { it.id })
                assertEquals(welcome.selfId, assertIs<ServerMessage.PeerJoined>(first.next()).peer.id)

                second.say(ClientMessage.Signal(self.selfId, "offer"))
                assertEquals(ServerMessage.Signal(welcome.selfId, "offer"), first.next())

                first.say(ClientMessage.FloorRequest)
                assertEquals(ServerMessage.Floor(self.selfId), first.next())
                assertEquals(ServerMessage.Floor(self.selfId), second.next())
                second.say(ClientMessage.FloorRequest)
                assertEquals(ServerMessage.FloorDenied, second.next())
                first.say(ClientMessage.FloorRelease)
                assertEquals(ServerMessage.Floor(null), second.next())

                val id = UUID.randomUUID()
                first.say(ClientMessage.ClipText(id.toString(), 0, 1000, "남풍 완료"))
                val pending = assertIs<ServerMessage.Clip>(second.next()).clip
                assertEquals(ClipStatus.PENDING to a.id, pending.status to pending.userId)
                upload(a, channelId, id)
                assertEquals(ClipStatus.UPLOADED, assertIs<ServerMessage.Clip>(second.next()).clip.status)
            }
        }
    }

    // One test, because the job works through every unprocessed clip in the shared database.
    @Test
    fun `reprocessing corrects clips, retries failures and survives rate limits`() = runBlocking<Unit> {
        val speaker = account()
        val channelId = channel(speaker)
        db.sql("UPDATE clip SET status = 'DONE', text_v2 = ''").execute()
        fun clip(id: UUID) = get("/channels/$channelId/clips", speaker).body<List<ClipDto>>().first { it.id == id.toString() }

        val corrected = UUID.randomUUID()
        upload(speaker, channelId, corrected, text = "남풍 완료")
        FakeFoundry.reset(heard = "납품 완료")
        connect(speaker, channelId).use { socket ->
            socket.next()
            job.run()
            assertEquals(ClipStatus.DONE, assertIs<ServerMessage.Clip>(socket.next()).clip.status)
        }
        assertEquals("교정: 납품 완료", clip(corrected).textV2)
        assertEquals("남풍 완료", clip(corrected).textV1)
        assertEquals("요약", clip(corrected).summary)
        val (speech, text) = FakeFoundry.requests
        assertEquals("/speechtotext/transcriptions:transcribe?api-version=2025-10-15", speech.path)
        assertEquals("test-key", speech.apiKey)
        assertContains(speech.body, "name=\"audio\"; filename=\"$corrected.webm\"")
        assertContains(speech.body, "ko-KR")
        assertEquals("/anthropic/v1/messages", text.path)
        assertEquals("test-key", text.apiKey)
        assertContains(text.body, "남풍 완료")

        val silent = UUID.randomUUID()
        upload(speaker, channelId, silent, text = null)
        FakeFoundry.reset(heard = "")
        job.run()
        assertEquals("" to ClipStatus.DONE, clip(silent).textV2 to clip(silent).status)
        assertEquals(1, FakeFoundry.requests.size)

        val failing = UUID.randomUUID()
        upload(speaker, channelId, failing, text = "원문")
        for (busy in listOf(429, 529)) {
            FakeFoundry.reset(heard = "x", status = busy)
            repeat(4) { job.run() }
            assertEquals(ClipStatus.UPLOADED, clip(failing).status)
        }
        FakeFoundry.reset(heard = "x", status = 500)
        repeat(4) { job.run() }
        assertEquals(ClipStatus.FAILED to "원문", clip(failing).status to clip(failing).textV1)
        assertEquals(3, FakeFoundry.requests.size)
        assertNotNull(db.sql("SELECT last_error FROM clip WHERE id = :id").bind("id", failing).mapTo<String>().one())

        val refused = UUID.randomUUID()
        upload(speaker, channelId, refused, text = "원문")
        FakeFoundry.reset(heard = "x", stopReason = "refusal")
        repeat(3) { job.run() }
        assertEquals(ClipStatus.FAILED to null, clip(refused).status to clip(refused).textV2)
    }

    private companion object {
        val AUDIO = ByteArray(2_000) { it.toByte() }
    }
}
