package radio

import io.vaxcer.core.ConfigurationProperties
import io.vaxcer.runVaxcer
import kotlinx.coroutines.runBlocking
import radio.auth.Users

class App

@ConfigurationProperties("app")
data class AppProperties(
    val webOrigin: String,
    val audioDir: String,
    val reprocessCron: String,
    val admin: Admin,
    val foundry: Foundry,
    val vapid: Vapid,
) {
    data class Admin(val loginId: String, val password: String)

    data class Foundry(
        val endpoint: String,
        val apiKey: String,
        val transcribeDeployment: String,
        val textDeployment: String,
    ) {
        val configured get() = listOf(endpoint, apiKey, transcribeDeployment, textDeployment).all { it.isNotBlank() }
    }

    data class Vapid(val publicKey: String, val privateKey: String, val subject: String) {
        val configured get() = listOf(publicKey, privateKey, subject).all { it.isNotBlank() }
    }
}

fun main() {
    val app = runVaxcer<App>()
    runBlocking { createFirstAdmin(app.container.get(), app.container.get<AppProperties>().admin) }
    app.awaitTermination()
}

/** Sign-up does not exist, so an empty installation needs one account to start from. */
suspend fun createFirstAdmin(users: Users, admin: AppProperties.Admin) {
    if (admin.loginId.isBlank() || admin.password.isBlank() || !users.none()) return
    users.create(CreateUserRequest(admin.loginId, "관리자", "", admin.password, Role.ADMIN))
}
