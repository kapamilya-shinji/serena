package com.kapamilya.serena.mail.service

import android.accounts.Account
import android.content.Context
import android.util.Log
import androidx.annotation.WorkerThread
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Gets OAuth access tokens for Gmail IMAP/SMTP (XOAUTH2) with the Google Identity
 * Services AuthorizationClient (play-services-auth).
 *
 * The first request for an account is made from AccountSettingsActivity, where the user
 * can see Google's consent screen. Later requests are silent: once the user has granted
 * access, authorize() returns a valid access token (Google Play services caches it and
 * gets a new one when the old one expires, about every hour) without any screen.
 *
 * This only works when the app's package name and signing certificate SHA-1 are
 * registered as an Android OAuth client in the developer's Google Cloud project.
 */
object GoogleMailAuthorizer {

    private const val TAG = "GoogleMailAuthorizer"

    /** Full Gmail access, required for IMAP and SMTP with XOAUTH2 (a restricted scope). */
    const val GMAIL_SCOPE = "https://mail.google.com/"

    private const val GOOGLE_ACCOUNT_TYPE = "com.google"
    private const val TIMEOUT_SECONDS = 30L

    fun buildRequest(email: String): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(GMAIL_SCOPE)))
            .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
            .build()

    /**
     * Returns an access token without showing anything, or null when the user has to
     * grant access again (the result needs a resolution). Throws when Google refuses the
     * request (for example ApiException with status 10 when the OAuth client is not
     * registered). Blocks: never call on the main thread.
     */
    @WorkerThread
    fun getTokenSilently(context: Context, email: String): String? {
        val client = Identity.getAuthorizationClient(context)
        val result = Tasks.await(client.authorize(buildRequest(email)), TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (result.hasResolution()) return null
        return result.accessToken
    }

    /** Removes a token that Gmail refused from Google Play services' local cache. */
    @WorkerThread
    fun clearCachedToken(context: Context, token: String) {
        if (token.isEmpty()) return
        try {
            val client = Identity.getAuthorizationClient(context)
            Tasks.await(
                client.clearToken(ClearTokenRequest.builder().setToken(token).build()),
                TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not clear cached token: ${e.message}")
        }
    }

    /**
     * Called after Gmail refused [staleToken]: drops it from the cache and asks for a new
     * one silently. Returns null when no new token can be had without the user.
     */
    suspend fun refreshAccessToken(context: Context, email: String, staleToken: String?): String? =
        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                if (!staleToken.isNullOrEmpty()) {
                    clearCachedToken(appContext, staleToken)
                }
                getTokenSilently(appContext, email)
            } catch (e: Exception) {
                // A cancelled Play services task is not a cancelled coroutine; only rethrow
                // when this coroutine itself was cancelled.
                if (e is CancellationException) ensureActive()
                Log.w(TAG, "Silent token refresh failed: ${e.message}")
                null
            }
        }
}
