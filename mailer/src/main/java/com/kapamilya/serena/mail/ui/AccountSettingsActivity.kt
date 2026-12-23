package com.kapamilya.serena.mail.ui

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.kapamilya.serena.mail.R
import com.kapamilya.serena.mail.data.AccountPreferences
import com.kapamilya.serena.mail.service.GmailService
import com.kapamilya.serena.mail.service.GoogleMailAuthorizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * AccountSettingsActivity
 * Serena Mail アカウント設定 ＆ 接続テスト画面
 * 
 * 「Googleでログイン」: the user picks a Google account on the device, then Google's
 * AuthorizationClient asks for Gmail access (https://mail.google.com/) and returns an
 * OAuth2 access token that GmailService uses for IMAP/SMTP with XOAUTH2. The app password
 * section is only opened when the user taps it, or when Google access was cancelled or
 * refused, and the screen then says why.
 */
class AccountSettingsActivity : AppCompatActivity() {

    companion object {
        private const val STATE_PENDING_OAUTH_EMAIL = "pending_oauth_email"
    }

    private lateinit var accountPrefs: AccountPreferences
    private val gmailService = GmailService(this)

    private lateinit var tvSettingsDesc: TextView
    private lateinit var layoutLoggedIn: LinearLayout
    private lateinit var tvLoggedInStatus: TextView
    private lateinit var btnLogout: Button
    private lateinit var btnGoogleSignIn: Button

    private lateinit var btnToggleManual: Button
    private lateinit var layoutManualSettings: LinearLayout
    private lateinit var etEmail: EditText
    private lateinit var etAppPassword: EditText
    private lateinit var btnOpenAppPasswordPage: Button
    private lateinit var btnSave: Button

    private lateinit var tvVersionInfo: TextView
    private lateinit var btnCheckUpdate: Button

    private var pendingOAuthEmail: String? = null

    // Google's Gmail access consent screen (AuthorizationClient resolution)
    private val oauthConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val email = pendingOAuthEmail
        pendingOAuthEmail = null
        if (email.isNullOrEmpty()) {
            btnGoogleSignIn.isEnabled = true
            return@registerForActivityResult
        }
        if (result.resultCode != Activity.RESULT_OK) {
            showOAuthProblem(email, getString(R.string.mail_oauth_cancelled))
            return@registerForActivityResult
        }
        try {
            val authResult = Identity.getAuthorizationClient(this)
                .getAuthorizationResultFromIntent(result.data)
            val token = authResult.accessToken
            if (token.isNullOrEmpty()) {
                showOAuthProblem(email, getString(R.string.mail_oauth_cancelled))
            } else {
                connectWithOAuthToken(email, token)
            }
        } catch (e: ApiException) {
            showOAuthProblem(email, describeAuthorizationError(e))
        }
    }

    // Android's Google account chooser
    private val chooseAccountLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val accountName = if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        } else {
            null
        }
        if (!accountName.isNullOrEmpty()) {
            fetchOAuthTokenForEmail(accountName)
        } else {
            btnGoogleSignIn.isEnabled = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account_settings)
        com.kapamilya.serena.mail.sound.KapamilyaKrisSoundEngine.attachToActivity(this, playStartupSound = false)

        accountPrefs = AccountPreferences(this)
        pendingOAuthEmail = savedInstanceState?.getString(STATE_PENDING_OAUTH_EMAIL)

        initViews()
        updateUiState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_OAUTH_EMAIL, pendingOAuthEmail)
    }

    private fun initViews() {
        tvSettingsDesc = findViewById(R.id.tvSettingsDesc)
        layoutLoggedIn = findViewById(R.id.layoutLoggedIn)
        tvLoggedInStatus = findViewById(R.id.tvLoggedInStatus)
        btnLogout = findViewById(R.id.btnLogout)
        btnGoogleSignIn = findViewById(R.id.btnGoogleSignIn)

        btnToggleManual = findViewById(R.id.btnToggleManual)
        layoutManualSettings = findViewById(R.id.layoutManualSettings)
        etEmail = findViewById(R.id.etEmail)
        etAppPassword = findViewById(R.id.etAppPassword)
        btnOpenAppPasswordPage = findViewById(R.id.btnOpenAppPasswordPage)
        btnSave = findViewById(R.id.btnSave)

        tvVersionInfo = findViewById(R.id.tvVersionInfo)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)

        tvVersionInfo.text = "Kapamilya Serena Mail v${com.kapamilya.serena.mail.BuildConfig.VERSION_NAME} (${com.kapamilya.serena.mail.BuildConfig.REPO_RELEASE_TAG}) • Bayanihan • Magna Carta • Kapamilya"

        // 「Googleでログイン」ボタンクリック
        btnGoogleSignIn.setOnClickListener {
            chooseGoogleAccount()
        }

        // ログアウトボタン
        btnLogout.setOnClickListener {
            val oldToken = if (accountPrefs.isOAuth()) accountPrefs.getAuthCredential() else ""
            accountPrefs.clearAccount()
            if (oldToken.isNotEmpty()) {
                val appContext = applicationContext
                lifecycleScope.launch(Dispatchers.IO) {
                    GoogleMailAuthorizer.clearCachedToken(appContext, oldToken)
                }
            }
            Toast.makeText(this, getString(R.string.mail_logged_out), Toast.LENGTH_SHORT).show()
            updateUiState()
        }

        // 手動設定の開閉トグル
        btnToggleManual.setOnClickListener {
            if (layoutManualSettings.visibility == View.VISIBLE) {
                layoutManualSettings.visibility = View.GONE
            } else {
                layoutManualSettings.visibility = View.VISIBLE
            }
        }

        // Google アプリパスワード生成ページをブラウザで開く
        btnOpenAppPasswordPage.setOnClickListener {
            try {
                val browserIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://myaccount.google.com/apppasswords")
                )
                startActivity(browserIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "https://myaccount.google.com/apppasswords", Toast.LENGTH_LONG).show()
            }
        }

        // 手動保存ボタン（アプリパスワード方式）
        btnSave.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etAppPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, getString(R.string.mail_status_no_account), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            btnSave.isEnabled = false
            Toast.makeText(this, getString(R.string.mail_status_connecting), Toast.LENGTH_SHORT).show()

            lifecycleScope.launch {
                val testResult = gmailService.testConnection(email, password, isOAuth = false)
                btnSave.isEnabled = true

                testResult.onSuccess {
                    accountPrefs.savePasswordAccount(email, password)
                    Toast.makeText(this@AccountSettingsActivity, getString(R.string.mail_status_connected), Toast.LENGTH_LONG).show()
                    updateUiState()
                    finish()
                }.onFailure { e ->
                    Toast.makeText(this@AccountSettingsActivity, getString(R.string.mail_status_error_fmt, e.localizedMessage ?: "Auth failed"), Toast.LENGTH_LONG).show()
                }
            }
        }

        // アップデート確認
        btnCheckUpdate.setOnClickListener {
            btnCheckUpdate.isEnabled = false
            com.kapamilya.serena.mail.update.AutoUpdateManager.getInstance(this).checkForUpdate(silent = false) { info ->
                if (isFinishing || isDestroyed) return@checkForUpdate
                btnCheckUpdate.isEnabled = true
                if (info != null) {
                    if (info.isUpdateAvailable) {
                        com.kapamilya.serena.mail.update.AutoUpdateManager.getInstance(this).showUpdateDialog(this, info)
                    } else {
                        Toast.makeText(this, getString(R.string.update_already_latest, info.currentVersion), Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, getString(R.string.update_download_failed, "Network error"), Toast.LENGTH_SHORT).show()
                }
            }
        }

        // 公式ポータル ＆ 音楽ストリーミングリンク (Indie Artist: Shinji Sakiyama)
        fun openArtistUrl(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                Toast.makeText(this, url, Toast.LENGTH_LONG).show()
            }
        }

        findViewById<Button>(R.id.btnMailArtistPortal)?.setOnClickListener {
            openArtistUrl("https://kapamilya.gitlab.io/")
        }
        findViewById<Button>(R.id.btnMailArtistYouTube)?.setOnClickListener {
            openArtistUrl("https://www.youtube.com/@mate_sachi")
        }
        findViewById<Button>(R.id.btnMailArtistYouTubeMusic)?.setOnClickListener {
            openArtistUrl("https://music.youtube.com/channel/UCcGlNKi4PILBbgWYbpGTO2A")
        }
        findViewById<Button>(R.id.btnMailArtistSpotify)?.setOnClickListener {
            openArtistUrl("https://open.spotify.com/artist/6pS4jqJo9ZW5aKZ2wunsQa")
        }
        findViewById<Button>(R.id.btnMailArtistAmazonMusic)?.setOnClickListener {
            openArtistUrl("https://music.amazon.co.jp/search/Shinji+Sakiyama")
        }
        findViewById<Button>(R.id.btnMailArtistAppleMusic)?.setOnClickListener {
            openArtistUrl("https://music.apple.com/jp/artist/shinji-sakiyama/6785027836")
        }
    }

    /**
     * UIの表示状態（ログイン中／未ログイン）を更新
     */
    private fun updateUiState() {
        if (accountPrefs.hasAccount()) {
            val email = accountPrefs.getEmail()
            layoutLoggedIn.visibility = View.VISIBLE
            tvLoggedInStatus.text = getString(R.string.mail_status_logged_in_as, email)
            btnGoogleSignIn.visibility = View.GONE
            btnToggleManual.visibility = View.GONE
            layoutManualSettings.visibility = View.GONE
        } else {
            layoutLoggedIn.visibility = View.GONE
            btnGoogleSignIn.visibility = View.VISIBLE
            btnToggleManual.visibility = View.VISIBLE
            etEmail.setText("")
            etAppPassword.setText("")
        }
    }

    /**
     * Shows Android's Google account chooser. The chosen account is then asked for Gmail access.
     */
    private fun chooseGoogleAccount() {
        try {
            val intent = AccountManager.newChooseAccountIntent(
                null,
                null,
                arrayOf("com.google"),
                null,
                null,
                null,
                null
            )
            btnGoogleSignIn.isEnabled = false
            chooseAccountLauncher.launch(intent)
        } catch (e: Exception) {
            showOAuthProblem(null, getString(R.string.mail_oauth_failed_fmt, e.localizedMessage ?: e.javaClass.simpleName))
        }
    }

    /**
     * Asks Google for Gmail access for [email] with AuthorizationClient. If the user has not
     * granted it yet, Google's consent screen is shown first.
     */
    private fun fetchOAuthTokenForEmail(email: String) {
        Toast.makeText(this, getString(R.string.mail_oauth_connecting), Toast.LENGTH_SHORT).show()
        btnGoogleSignIn.isEnabled = false

        Identity.getAuthorizationClient(this)
            .authorize(GoogleMailAuthorizer.buildRequest(email))
            .addOnSuccessListener(this) { authResult ->
                if (authResult.hasResolution()) {
                    val pendingIntent = authResult.pendingIntent
                    if (pendingIntent == null) {
                        showOAuthProblem(email, getString(R.string.mail_oauth_cancelled))
                        return@addOnSuccessListener
                    }
                    try {
                        pendingOAuthEmail = email
                        oauthConsentLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        )
                    } catch (e: Exception) {
                        pendingOAuthEmail = null
                        showOAuthProblem(email, getString(R.string.mail_oauth_failed_fmt, e.localizedMessage ?: e.javaClass.simpleName))
                    }
                } else {
                    val token = authResult.accessToken
                    if (token.isNullOrEmpty()) {
                        showOAuthProblem(email, getString(R.string.mail_oauth_cancelled))
                    } else {
                        connectWithOAuthToken(email, token)
                    }
                }
            }
            .addOnFailureListener(this) { e ->
                showOAuthProblem(email, describeAuthorizationError(e))
            }
    }

    /**
     * Tests Gmail IMAP with the access token and saves the account when it works.
     */
    private fun connectWithOAuthToken(email: String, token: String) {
        btnGoogleSignIn.isEnabled = false
        lifecycleScope.launch {
            val testResult = gmailService.testConnection(email, token, isOAuth = true)
            btnGoogleSignIn.isEnabled = true
            testResult.onSuccess {
                accountPrefs.saveOAuthAccount(email, token)
                val msg = getString(R.string.mail_status_connected)
                Toast.makeText(this@AccountSettingsActivity, msg, Toast.LENGTH_LONG).show()
                updateUiState()
                finish()
            }.onFailure { e ->
                showOAuthProblem(
                    email,
                    getString(R.string.mail_oauth_imap_failed_fmt, e.localizedMessage ?: e.javaClass.simpleName)
                )
            }
        }
    }

    private fun describeAuthorizationError(e: Exception): String {
        return when ((e as? ApiException)?.statusCode) {
            CommonStatusCodes.DEVELOPER_ERROR -> getString(R.string.mail_oauth_not_registered)
            CommonStatusCodes.CANCELED -> getString(R.string.mail_oauth_cancelled)
            else -> getString(R.string.mail_oauth_failed_fmt, e.localizedMessage ?: e.javaClass.simpleName)
        }
    }

    /**
     * Google sign-in did not give Gmail access. Says why (on screen and to TalkBack) and
     * opens the app password section so the user can choose that instead.
     */
    private fun showOAuthProblem(email: String?, message: String) {
        btnGoogleSignIn.isEnabled = true
        if (!email.isNullOrEmpty()) {
            accountPrefs.saveSelectedEmailOnly(email)
            etEmail.setText(email)
        }
        tvSettingsDesc.text = message
        layoutManualSettings.visibility = View.VISIBLE
        window.decorView.announceForAccessibility(message)
    }

    override fun onResume() {
        super.onResume()
        com.kapamilya.serena.mail.update.AutoUpdateManager.getInstance(this).checkAndResumePendingInstall()
    }
}
