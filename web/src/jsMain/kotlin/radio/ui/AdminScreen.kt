package radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.browser.window
import kotlinx.coroutines.launch
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.attributes.required
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Fieldset
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Header
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Label
import org.jetbrains.compose.web.dom.Legend
import org.jetbrains.compose.web.dom.Main
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import radio.AdminChannelDto
import radio.Api
import radio.ApiException
import radio.CreateUserRequest
import radio.Role
import radio.UpdateUserRequest
import radio.UserDto

@Composable
fun AdminScreen(close: () -> Unit) {
    var users by remember { mutableStateOf(emptyList<UserDto>()) }
    var channels by remember { mutableStateOf(emptyList<AdminChannelDto>()) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val loaded = Api.users()
        channels = Api.adminChannels()
        users = loaded
    }

    /** Runs [action], reloads the lists and says what happened. */
    fun run(done: String?, action: suspend () -> Unit) {
        scope.launch {
            message = try {
                action()
                load()
                done
            } catch (e: ApiException) {
                e.message
            }
        }
    }
    LaunchedEffect(Unit) { run(null) {} }

    Header({ classes("top") }) {
        H1 { Text("계정과 채널 관리") }
        Button({ classes("plain"); onClick { close() } }) { Text("무전으로 돌아가기") }
    }
    Main({ classes("admin") }) {
        P({ classes("message"); attr("role", "status") }) { Text(message.orEmpty()) }
        // At least this administrator is in the list, so empty means it has not arrived yet.
        if (users.isEmpty()) return@Main
        Section {
            H2 { Text("채널") }
            channels.forEach { channel ->
                key(channel.id) {
                    ChannelMembers(channel, users) { ids ->
                        run("${channel.name} 멤버를 저장했습니다.") { Api.setMembers(channel.id, ids) }
                    }
                }
            }
            // The key empties the form once the list grows, and keeps what was typed when creating fails.
            key(channels.size) {
                NewChannel { name -> run("$name 채널을 만들었습니다.") { Api.createChannel(name) } }
            }
        }
        Section {
            H2 { Text("계정") }
            users.forEach { user ->
                key(user.id) {
                    Div({ classes("user"); if (!user.active) classes("inactive") }) {
                        Span({ classes("name") }) { Text(user.name) }
                        Span({ classes("note") }) {
                            Text(
                                listOfNotNull(
                                    user.loginId,
                                    user.department.ifBlank { null },
                                    if (user.role == Role.ADMIN) "관리자" else null,
                                    if (user.active) null else "중지됨",
                                ).joinToString(", "),
                            )
                        }
                        Button({
                            classes("plain")
                            onClick {
                                val password = window.prompt("${user.name}님의 새 비밀번호 (8자 이상)") ?: return@onClick
                                run("${user.name}님의 비밀번호를 바꿨습니다.") {
                                    Api.updateUser(user.id, UpdateUserRequest(password = password))
                                }
                            }
                        }) { Text("비밀번호 변경") }
                        Button({
                            classes("plain")
                            onClick {
                                run("${user.name}님의 계정을 ${if (user.active) "중지했습니다." else "다시 켰습니다."}") {
                                    Api.updateUser(user.id, UpdateUserRequest(active = !user.active))
                                }
                            }
                        }) { Text(if (user.active) "중지" else "다시 켜기") }
                    }
                }
            }
            key(users.size) {
                NewUser { user -> run("${user.name}님의 계정을 만들었습니다.") { Api.createUser(user) } }
            }
        }
    }
}

@Composable
private fun ChannelMembers(channel: AdminChannelDto, users: List<UserDto>, save: (List<Long>) -> Unit) {
    var selected by remember(channel) { mutableStateOf(channel.memberIds.toSet()) }
    Form(attrs = { onSubmit { it.preventDefault(); save(selected.toList()) } }) {
        Fieldset {
            Legend { Text(channel.name) }
            // Stopped accounts stay listed while they are members, so saving does not drop them silently.
            users.filter { it.active || it.id in channel.memberIds }.forEach { user ->
                Label(attrs = { classes("check") }) {
                    Input(InputType.Checkbox) {
                        checked(user.id in selected)
                        onChange { selected = if (it.value) selected + user.id else selected - user.id }
                    }
                    Text(user.name)
                }
            }
        }
        if (selected != channel.memberIds.toSet()) Button({ classes("primary") }) { Text("멤버 저장") }
    }
}

@Composable
private fun NewChannel(create: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    Form(attrs = { classes("new"); onSubmit { it.preventDefault(); create(name.trim()) } }) {
        Field("새 채널 이름", InputType.Text, name) { name = it }
        Button({ classes("primary") }) { Text("채널 만들기") }
    }
}

@Composable
private fun NewUser(create: (CreateUserRequest) -> Unit) {
    var loginId by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var department by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    Form(attrs = {
        classes("new")
        onSubmit {
            it.preventDefault()
            val role = if (admin) Role.ADMIN else Role.MEMBER
            create(CreateUserRequest(loginId.trim(), name.trim(), department.trim(), password, role))
        }
    }) {
        Field("아이디", InputType.Text, loginId) { loginId = it }
        Field("이름", InputType.Text, name) { name = it }
        Field("부서 (선택)", InputType.Text, department, optional = true) { department = it }
        Field("첫 비밀번호 (8자 이상)", InputType.Password, password) { password = it }
        Label(attrs = { classes("check") }) {
            Input(InputType.Checkbox) { checked(admin); onChange { admin = it.value } }
            Text("관리자 권한")
        }
        Button({ classes("primary") }) { Text("계정 만들기") }
    }
}

@Composable
private fun Field(
    label: String,
    type: InputType<String>,
    value: String,
    optional: Boolean = false,
    change: (String) -> Unit,
) {
    Label {
        Text(label)
        Input(type) {
            value(value)
            if (!optional) required()
            attr("autocomplete", if (type == InputType.Password) "new-password" else "off")
            onInput { change(it.value) }
        }
    }
}
