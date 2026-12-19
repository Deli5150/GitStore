package com.deltaapps.gitstore.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class GoogleAccount(val email: String, val name: String? = null, val photo: String? = null)

/** Everything Google Sync keeps: GitStore's settings and the followed apps. */
@Serializable
data class SyncData(
    /** When these settings last changed, in epoch millis. The newer copy wins. */
    val updatedAt: Long = 0,
    val owner: String? = null,
    val githubToken: String? = null,
    val includePrereleases: Boolean = true,
    val selfBetas: Boolean = true,
    val followed: List<String> = emptyList(),
)

/** Google needs the user to pick an account or grant access; launch [intent]. */
class SyncConsentRequired(val intent: PendingIntent) : Exception("Google sign-in required")

class SyncException(message: String) : IOException(message)

/**
 * Backs GitStore's settings up to a single private file in the user's Google Drive
 * app-data folder (hidden from Drive; GitStore can't see any other files).
 */
class GoogleSync(context: Context, private val json: Json) {
    private val app = context.applicationContext
    private val client = Identity.getAuthorizationClient(app)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val request = AuthorizationRequest.builder()
        .setRequestedScopes(
            listOf(
                Scope("https://www.googleapis.com/auth/drive.appdata"),
                Scope("https://www.googleapis.com/auth/userinfo.email"),
                Scope("https://www.googleapis.com/auth/userinfo.profile"),
            ),
        )
        .build()

    /** An access token, or [SyncConsentRequired] if the user has to approve first. */
    suspend fun token(): String {
        val result = try {
            client.authorize(request).await()
        } catch (e: ApiException) {
            throw SyncException(describe(e))
        }
        if (result.hasResolution()) throw SyncConsentRequired(result.pendingIntent!!)
        return result.accessToken ?: throw SyncException("Google didn't return an access token.")
    }

    /** The token from the consent screen's result. */
    fun tokenFrom(data: Intent?): String {
        val result = try {
            client.getAuthorizationResultFromIntent(data)
        } catch (e: ApiException) {
            throw SyncException(describe(e))
        }
        return result.accessToken ?: throw SyncException("Google didn't return an access token.")
    }

    private fun describe(e: ApiException) = when (e.statusCode) {
        CommonStatusCodes.DEVELOPER_ERROR ->
            "Google Sync isn't set up for this build of GitStore yet (no OAuth client for its signing key)."
        CommonStatusCodes.NETWORK_ERROR -> "Couldn't reach Google. Check your connection."
        CommonStatusCodes.CANCELED -> "Sign-in was cancelled."
        else -> "Google sign-in failed (${e.statusCode})."
    }

    suspend fun account(token: String): GoogleAccount {
        val body = call(token, Request.Builder().url("https://www.googleapis.com/oauth2/v3/userinfo"))
            ?: throw SyncException("Couldn't read your Google account.")
        val info = json.decodeFromString<UserInfo>(body)
        return GoogleAccount(info.email ?: "Google account", info.name, info.picture)
    }

    /** The synced file's id and contents, or (null, null) if nothing was backed up yet. */
    suspend fun download(token: String): Pair<String?, SyncData?> {
        val list = call(
            token,
            Request.Builder().url(
                "$DRIVE/files?spaces=appDataFolder&pageSize=10&fields=files(id,modifiedTime)" +
                    "&orderBy=modifiedTime%20desc&q=name%3D%27$FILE_NAME%27",
            ),
        ) ?: return null to null
        val id = json.decodeFromString<DriveList>(list).files.firstOrNull()?.id ?: return null to null
        val content = call(token, Request.Builder().url("$DRIVE/files/$id?alt=media")) ?: return null to null
        return id to runCatching { json.decodeFromString<SyncData>(content) }.getOrNull()
    }

    /** Writes [data]; returns the file id. */
    suspend fun upload(token: String, fileId: String?, data: SyncData): String {
        val content = json.encodeToString(SyncData.serializer(), data)
        val jsonType = "application/json; charset=utf-8".toMediaType()
        if (fileId != null) {
            val updated = call(
                token,
                Request.Builder()
                    .url("$UPLOAD/files/$fileId?uploadType=media&fields=id")
                    .patch(content.toRequestBody(jsonType)),
            )
            if (updated != null) return fileId
            // The file was deleted (e.g. the user removed GitStore's Drive data); create it again.
        }
        val metadata = """{"name":"$FILE_NAME","parents":["appDataFolder"]}"""
        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadata.toRequestBody(jsonType))
            .addPart(content.toRequestBody(jsonType))
            .build()
        val created = call(token, Request.Builder().url("$UPLOAD/files?uploadType=multipart&fields=id").post(body))
            ?: throw SyncException("Couldn't save to Google Drive.")
        return json.decodeFromString<DriveFile>(created).id
    }

    /** Revokes GitStore's access so the next sign-in asks for an account again. */
    suspend fun signOut(token: String?) = withContext(Dispatchers.IO) {
        if (token == null) return@withContext
        runCatching {
            http.newCall(
                Request.Builder().url("https://oauth2.googleapis.com/revoke")
                    .post(FormBody.Builder().add("token", token).build()).build(),
            ).execute().close()
        }
        runCatching { GoogleAuthUtil.clearToken(app, token) }
    }

    /** Body of a successful response, null on 404. Throws for other failures. */
    private suspend fun call(token: String, builder: Request.Builder): String? = withContext(Dispatchers.IO) {
        val req = builder.header("Authorization", "Bearer $token").build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            when {
                r.isSuccessful -> text
                r.code == 404 -> null
                r.code == 401 -> {
                    // Expired or revoked: drop it so the next token() call gets a fresh one.
                    runCatching { GoogleAuthUtil.clearToken(app, token) }
                    throw SyncException("Google sign-in expired. Try again.")
                }
                r.code == 403 && ("accessNotConfigured" in text || "SERVICE_DISABLED" in text) ->
                    throw SyncException("The Google Drive API isn't enabled for GitStore's Google Cloud project.")
                else -> throw SyncException("Google Drive error ${r.code}.")
            }
        }
    }

    @Serializable
    private data class UserInfo(val email: String? = null, val name: String? = null, val picture: String? = null)

    @Serializable
    private data class DriveFile(val id: String, @SerialName("modifiedTime") val modified: String? = null)

    @Serializable
    private data class DriveList(val files: List<DriveFile> = emptyList())

    companion object {
        private const val DRIVE = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FILE_NAME = "gitstore-sync.json"
    }
}
