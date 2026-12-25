package com.preygle.mangabinder.account

import com.preygle.mangabinder.data.await
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The Firebase project accounts live in, set at build time; without it the app has no account features. */
class FirebaseConfig(val apiKey: String, val projectId: String, testHost: String = "") {
    val enabled = apiKey.isNotEmpty() && projectId.isNotEmpty()
    val authUrl = if (testHost.isEmpty()) "https://identitytoolkit.googleapis.com/v1" else "$testHost/identitytoolkit.googleapis.com/v1"
    val tokenUrl = if (testHost.isEmpty()) "https://securetoken.googleapis.com/v1/token" else "$testHost/securetoken.googleapis.com/v1/token"
    val documentsUrl = (if (testHost.isEmpty()) "https://firestore.googleapis.com" else testHost) +
        "/v1/projects/$projectId/databases/(default)/documents"
}

data class Session(
    val uid: String,
    val username: String,
    val refreshToken: String,
    val idToken: String = "",
    val expiresAt: Long = 0,
)

/** A problem to show the user as it is. */
class AccountException(message: String) : Exception(message)

/** The saved sign-in no longer works (password changed or account removed). */
class SignedOutException : Exception("Please sign in again. Your password may have changed.")

/**
 * Username + password accounts and one stored document per account, over Firebase's REST APIs.
 *
 * A username maps to a synthetic email address; a real email address also works and allows a password
 * reset. The document is users/{uid}; MangaBinder uses its `manga` field only, so another app of the
 * same Firebase project can keep its own data beside it. The project's security rules let an account
 * read and write only its own document.
 */
class FirebaseClient(private val http: OkHttpClient, private val config: FirebaseConfig) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun signIn(username: String, password: String, create: Boolean): Session {
        val name = username.trim().lowercase()
        if ("@" !in name && !USERNAME.matches(name)) {
            throw AccountException("Usernames are 3 to 30 characters: letters, numbers, dots, dashes or underscores.")
        }
        val reply = auth(if (create) "accounts:signUp" else "accounts:signInWithPassword", buildJsonObject {
            put("email", toEmail(name))
            put("password", password)
            put("returnSecureToken", true)
        })
        return Session(reply.text("localId"), name, reply.text("refreshToken"), reply.text("idToken"), expiry(reply.text("expiresIn")))
    }

    suspend fun sendPasswordReset(email: String) {
        auth("accounts:sendOobCode", buildJsonObject {
            put("requestType", "PASSWORD_RESET")
            put("email", email.trim().lowercase())
        })
    }

    /** [session] with an id token that is valid for at least another minute. */
    suspend fun fresh(session: Session): Session {
        if (session.expiresAt > System.currentTimeMillis() + 60_000) return session
        val form = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", session.refreshToken).build()
        http.newCall(Request.Builder().url("${config.tokenUrl}?key=${config.apiKey}").post(form).build()).await().use {
            if (it.code in setOf(400, 401, 403)) throw SignedOutException()
            if (!it.isSuccessful) throw AccountException("Sync failed (${it.code}). Try again later.")
            val reply = json.parseToJsonElement(it.body!!.string()).jsonObject
            return session.copy(
                refreshToken = reply.text("refresh_token"),
                idToken = reply.text("id_token"),
                expiresAt = expiry(reply.text("expires_in")),
            )
        }
    }

    /** The account's data, or null when it has none yet. */
    suspend fun read(session: Session): SyncData? {
        document(session, "").build().let { http.newCall(it).await() }.use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw AccountException("Sync failed (${it.code}). Try again later.")
            val fields = json.parseToJsonElement(it.body!!.string()).jsonObject["fields"]?.jsonObject
            val raw = fields?.get("manga")?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: return null
            // Never write over data in a newer format than this version understands
            val version = json.parseToJsonElement(raw).jsonObject["v"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1
            if (version > SyncData.VERSION) throw AccountException("Update MangaBinder to keep syncing with your other devices.")
            return json.decodeFromString<SyncData>(raw)
        }
    }

    suspend fun write(session: Session, data: SyncData) {
        val body = buildJsonObject {
            putJsonObject("fields") {
                putJsonObject("manga") { put("stringValue", json.encodeToString(data)) }
                putJsonObject("mangaUpdatedAt") { put("integerValue", System.currentTimeMillis().toString()) }
            }
        }
        val request = document(session, "?updateMask.fieldPaths=manga&updateMask.fieldPaths=mangaUpdatedAt")
            .patch(body.toString().toRequestBody(JSON)).build()
        http.newCall(request).await().use {
            if (!it.isSuccessful) throw AccountException("Sync failed (${it.code}). Try again later.")
        }
    }

    private fun document(session: Session, query: String) = Request.Builder()
        .url("${config.documentsUrl}/users/${session.uid}$query")
        .header("Authorization", "Bearer ${session.idToken}")

    private suspend fun auth(path: String, body: JsonObject): JsonObject {
        val request = Request.Builder().url("${config.authUrl}/$path?key=${config.apiKey}").post(body.toString().toRequestBody(JSON)).build()
        http.newCall(request).await().use {
            val reply = runCatching { json.parseToJsonElement(it.body!!.string()).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            if (it.isSuccessful) return reply
            val code = reply["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content ?: it.code.toString()
            throw AccountException(authError(code))
        }
    }

    private fun authError(code: String) = when (code.substringBefore(' ')) {
        "EMAIL_EXISTS" -> "That username is already taken."
        "INVALID_LOGIN_CREDENTIALS", "INVALID_PASSWORD", "EMAIL_NOT_FOUND" -> "Wrong username or password."
        "WEAK_PASSWORD" -> "The password must be at least 6 characters."
        "INVALID_EMAIL" -> "That username or email isn't valid."
        "USER_DISABLED" -> "This account has been disabled."
        "TOO_MANY_ATTEMPTS_TRY_LATER" -> "Too many attempts. Try again in a few minutes."
        else -> "Couldn't sign in ($code)."
    }

    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content ?: throw AccountException("Unexpected reply from the sign-in service.")
    private fun expiry(seconds: String) = System.currentTimeMillis() + (seconds.toLongOrNull() ?: 3600) * 1000

    companion object {
        private val JSON = "application/json".toMediaType()
        private val USERNAME = Regex("[a-z0-9._-]{3,30}")
        /** The same as in the Windows app and KintounTV: account addresses are derived from it, so it can't change. */
        fun toEmail(name: String) = if ("@" in name) name else "$name@users.anilab.app"
    }
}
