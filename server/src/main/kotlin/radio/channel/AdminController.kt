package radio.channel

import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PatchMapping
import io.vaxcer.web.annotation.PathVariable
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.annotation.PutMapping
import io.vaxcer.web.annotation.RequestBody
import io.vaxcer.web.annotation.RequestMapping
import io.vaxcer.web.annotation.ResponseStatus
import io.vaxcer.web.error.ResponseStatusException
import io.vaxcer.web.http.HttpStatus
import radio.ChannelMembersRequest
import radio.CreateChannelRequest
import radio.CreateUserRequest
import radio.UpdateUserRequest
import radio.auth.AdminOnly
import radio.auth.Sessions
import radio.auth.Users
import radio.auth.currentUser
import radio.live.Rooms

private const val MIN_PASSWORD_LENGTH = 8

@Controller
@RequestMapping("/admin")
@AdminOnly
class AdminController(
    private val users: Users,
    private val sessions: Sessions,
    private val channels: Channels,
    private val rooms: Rooms,
) {
    @GetMapping("/users")
    suspend fun users() = users.all()

    @PostMapping("/users")
    suspend fun createUser(@RequestBody request: CreateUserRequest) = run {
        if (request.loginId.isBlank() || request.name.isBlank()) badRequest("아이디와 이름을 입력하세요")
        checkPassword(request.password)
        users.create(request) ?: throw ResponseStatusException(HttpStatus.CONFLICT, "이미 있는 아이디입니다")
    }

    @PatchMapping("/users/{id}")
    @ResponseStatus(204)
    suspend fun updateUser(@PathVariable id: Long, @RequestBody request: UpdateUserRequest) {
        request.password?.let {
            checkPassword(it)
            users.setPassword(id, it)
        }
        request.active?.let {
            if (!it && id == currentUser().id) badRequest("자신의 계정은 중지할 수 없습니다")
            users.setActive(id, it)
        }
        if (request.password != null || request.active == false) {
            sessions.deleteAll(id)
            rooms.disconnect { user, _ -> user == id }
        }
    }

    @GetMapping("/channels")
    suspend fun channels() = channels.all()

    @PostMapping("/channels")
    suspend fun createChannel(@RequestBody request: CreateChannelRequest) = run {
        if (request.name.isBlank()) badRequest("채널 이름을 입력하세요")
        channels.create(request.name.trim()) ?: throw ResponseStatusException(HttpStatus.CONFLICT, "이미 있는 채널입니다")
    }

    @PutMapping("/channels/{id}/members")
    @ResponseStatus(204)
    suspend fun setMembers(@PathVariable id: Long, @RequestBody request: ChannelMembersRequest) {
        val members = request.userIds.toSet()
        channels.setMembers(id, members)
        rooms.disconnect { user, channel -> channel == id && user !in members }
    }

    private fun checkPassword(password: String) {
        if (password.length < MIN_PASSWORD_LENGTH) badRequest("비밀번호는 ${MIN_PASSWORD_LENGTH}자 이상이어야 합니다")
    }

    private fun badRequest(message: String): Nothing = throw ResponseStatusException(HttpStatus.BAD_REQUEST, message)
}
