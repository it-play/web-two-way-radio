package radio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.autoComplete
import org.jetbrains.compose.web.attributes.AutoComplete
import org.jetbrains.compose.web.attributes.disabled
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.attributes.required
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Label
import org.jetbrains.compose.web.dom.Main
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.renderComposable
import radio.ui.RadioScreen

fun main() {
    renderComposable(rootElementId = "root") { App() }
}

private sealed interface Screen {
    data object Loading : Screen
    data class Unreachable(val message: String) : Screen
    data object Login : Screen
    data class Home(val me: MeDto) : Screen
}

@Composable
private fun App() {
    var screen by remember { mutableStateOf<Screen>(Screen.Loading) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        screen = try {
            Screen.Home(Api.me())
        } catch (e: ApiException) {
            if (e.status == 401) Screen.Login else Screen.Unreachable(e.message.orEmpty())
        }
    }
    LaunchedEffect(Unit) { load() }

    when (val current = screen) {
        Screen.Loading -> Unit
        is Screen.Unreachable -> Main({ classes("entry") }) {
            P { Text(current.message) }
            Button({ classes("primary"); onClick { scope.launch { load() } } }) { Text("다시 연결") }
        }
        Screen.Login -> Login(onSignedIn = { load() })
        is Screen.Home -> RadioScreen(current.me, reload = { scope.launch { load() } })
    }
}

@Composable
private fun Login(onSignedIn: suspend () -> Unit) {
    var loginId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Main({ classes("entry") }) {
        H1 { Text("무전기") }
        Form(attrs = {
            onSubmit { event ->
                event.preventDefault()
                busy = true
                problem = null
                scope.launch {
                    try {
                        Api.login(loginId.trim(), password)
                        onSignedIn()
                    } catch (e: ApiException) {
                        problem = e.message
                    }
                    busy = false
                }
            }
        }) {
            Label(forId = "login-id") { Text("아이디") }
            Input(InputType.Text) {
                id("login-id")
                value(loginId)
                required()
                autoComplete(AutoComplete.username)
                attr("autocapitalize", "none")
                onInput { loginId = it.value }
            }
            Label(forId = "password") { Text("비밀번호") }
            Input(InputType.Password) {
                id("password")
                value(password)
                required()
                autoComplete(AutoComplete.currentPassword)
                onInput { password = it.value }
            }
            problem?.let { P({ classes("problem"); attr("role", "alert") }) { Text(it) } }
            Button({ classes("primary"); if (busy) disabled() }) { Text("로그인") }
        }
        P({ classes("note") }) { Text("계정은 관리자가 만들어 드립니다.") }
    }
}
