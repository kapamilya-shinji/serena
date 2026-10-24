package com.shinji.serena.mail.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shinji.serena.mail.R
import com.shinji.serena.mail.ai.EmbeddingGemma2Engine
import com.shinji.serena.mail.data.AccountPreferences
import com.shinji.serena.mail.data.MailMessage
import com.shinji.serena.mail.service.GmailService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * MailListActivity
 * Kapamilya Serena Mail 蜿嶺ｿ｡繝医Ξ繧､逕ｻ髱｢・医Γ繧､繝ｳ逕ｻ髱｢・・ * 
 * Bayanihan 窶｢ Magna Carta 窶｢ Kapamilya
 * 襍ｷ蜍輔＠縺溽椪髢薙↓縺昴・繧ｹ繝槭・繝医ヵ繧ｩ繝ｳ繧偵梧擲豢九・逵溽匠・・earl of the Orient・峨阪・貂ｩ縺九＞螳ｶ譌上・螳ｶ縺ｸ縺ｨ螟峨∴繧・ * 繧ｿ繧ｬ繝ｭ繧ｰ隱杁TS繧ｦ繧ｧ繝ｫ繧ｫ繝謖ｨ諡ｶ ・・Google EmbeddingGemma 2 繧ｪ繝ｳ繝・ヰ繧､繧ｹ諢丞袖讀懃ｴ｢謳ｭ霈・ */
class MailListActivity : AppCompatActivity() {

    companion object {
        private var hasSpokenSessionGreeting = false
    }

    private lateinit var accountPrefs: AccountPreferences
    private val gmailService = GmailService()
    private lateinit var mailAdapter: MailAdapter

    private lateinit var tvStatus: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnCompose: Button
    private lateinit var btnSettings: Button
    private lateinit var etSearchQuery: EditText
    private lateinit var btnClearSearch: Button
    private lateinit var recyclerViewMails: RecyclerView

    private var allMails: List<MailMessage> = emptyList()
    private var searchJob: Job? = null
    private var kapamilyaTts: TextToSpeech? = null
    private var isKapamilyaTtsReady = false
    private var screenLockUnlockReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mail_list)
        title = getString(R.string.mail_list_title)

        accountPrefs = AccountPreferences(this)
        initKapamilyaTagalogTts()
        registerScreenLockUnlockReceiver()

        tvStatus = findViewById(R.id.tvStatus)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnCompose = findViewById(R.id.btnCompose)
        btnSettings = findViewById(R.id.btnSettings)
        etSearchQuery = findViewById(R.id.etSearchQuery)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        recyclerViewMails = findViewById(R.id.recyclerViewMails)

        mailAdapter = MailAdapter { mail ->
            val intent = Intent(this, MailDetailActivity::class.java).apply {
                putExtra("MAIL_ITEM", mail)
            }
            startActivity(intent)
        }

        recyclerViewMails.layoutManager = LinearLayoutManager(this)
        recyclerViewMails.adapter = mailAdapter

        btnRefresh.setOnClickListener {
            refreshInbox()
        }

        btnCompose.setOnClickListener {
            startActivity(Intent(this, ComposeMailActivity::class.java))
        }

        btnSettings.setOnClickListener {
            startActivity(Intent(this, AccountSettingsActivity::class.java))
        }

        // EmbeddingGemma 2 縺ｫ繧医ｋ繝ｪ繧｢繝ｫ繧ｿ繧､繝諢丞袖讀懃ｴ｢
        etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                performSemanticSearch(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClearSearch.setOnClickListener {
            etSearchQuery.setText("")
        }

        // 襍ｷ蜍墓凾縺ｫ繧ｵ繧､繝ｬ繝ｳ繝医〒繧｢繝・・繝・・繝医ｒ遒ｺ隱阪＠縲∵怙譁ｰ迚医′縺ゅｌ縺ｰ譯亥・繝繧､繧｢繝ｭ繧ｰ繧定｡ｨ遉ｺ
        com.shinji.serena.mail.update.AutoUpdateManager.getInstance(this).checkForUpdate(silent = true) { info ->
            if (!isFinishing && !isDestroyed && info != null && info.isUpdateAvailable) {
                com.shinji.serena.mail.update.AutoUpdateManager.getInstance(this).showUpdateDialog(this, info)
            }
        }
    }

    private fun initKapamilyaTagalogTts() {
        try {
            kapamilyaTts = TextToSpeech(applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val filPh = Locale.forLanguageTag("fil-PH")
                    val tlPh = Locale.forLanguageTag("tl-PH")
                    val ttsEngine = kapamilyaTts
                    if (ttsEngine != null) {
                        when {
                            ttsEngine.isLanguageAvailable(filPh) >= TextToSpeech.LANG_AVAILABLE -> ttsEngine.language = filPh
                            ttsEngine.isLanguageAvailable(tlPh) >= TextToSpeech.LANG_AVAILABLE -> ttsEngine.language = tlPh
                            else -> ttsEngine.language = filPh
                        }
                        isKapamilyaTtsReady = true
                        if (!hasSpokenSessionGreeting) {
                            hasSpokenSessionGreeting = true
                            val welcomeMsg = "Maligayang pagdating sa ating tahanan! Narito na ang iyong Kapamilya Serena Mail. Kahit nasaan ka man, pamilya tayo! Mahal ka namin, ingat lagi at Mabuhay!"
                            ttsEngine.speak(welcomeMsg, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_mail_startup")
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        try {
            if (isFinishing && isKapamilyaTtsReady) {
                val farewell = "Hanggang sa muli, aking Kapamilya! Lagi lang nandito ang Kapamilya Serena Mail para sa iyo. Maraming salamat, mahal kita, at mag-ingat ka palagi!"
                kapamilyaTts?.speak(farewell, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_mail_shutdown")
                hasSpokenSessionGreeting = false
                Thread.sleep(2400)
            }
            screenLockUnlockReceiver?.let {
                try { unregisterReceiver(it) } catch (_: Exception) {}
                screenLockUnlockReceiver = null
            }
            kapamilyaTts?.stop()
            kapamilyaTts?.shutdown()
            kapamilyaTts = null
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        com.shinji.serena.mail.update.AutoUpdateManager.getInstance(this).checkAndResumePendingInstall()
        if (!accountPrefs.hasAccount()) {
            showStatus(getString(R.string.mail_status_no_account))
            startActivity(Intent(this, AccountSettingsActivity::class.java))
        } else {
            refreshInbox()
        }
    }

    private fun refreshInbox() {
        val email = accountPrefs.getEmail()
        val credential = accountPrefs.getAuthCredential()
        val isOAuth = accountPrefs.isOAuth()

        if (email.isEmpty() || credential.isEmpty()) {
            showStatus(getString(R.string.mail_status_no_account))
            return
        }

        showStatus(getString(R.string.mail_status_fetching))

        lifecycleScope.launch {
            val result = gmailService.fetchInbox(email, credential, isOAuth = isOAuth, maxCount = 30)
            result.onSuccess { list ->
                allMails = list
                val currentQuery = etSearchQuery.text.toString().trim()
                if (currentQuery.isNotEmpty()) {
                    performSemanticSearch(currentQuery)
                } else {
                    mailAdapter.submitList(list)
                    showStatus(getString(R.string.mail_status_fetched_fmt, list.size))
                }
            }.onFailure { e ->
                showStatus(getString(R.string.mail_status_error_fmt, e.localizedMessage ?: "Network error"))
            }
        }
    }

    private fun performSemanticSearch(query: String) {
        searchJob?.cancel()
        if (query.isEmpty()) {
            mailAdapter.submitList(allMails)
            showStatus(getString(R.string.mail_status_fetched_fmt, allMails.size))
            return
        }

        searchJob = lifecycleScope.launch {
            delay(150) // 繝・ヰ繧ｦ繝ｳ繧ｹ
            val scored = EmbeddingGemma2Engine.getInstance(this@MailListActivity).searchMails(query, allMails)
            val filtered = scored.filter { it.similarityScore > 0.05f }.map { it.mail }
            mailAdapter.submitList(filtered)
            showStatus(getString(R.string.mail_search_result_fmt, filtered.size))
        }
    }

    private fun showStatus(msg: String) {
        tvStatus.text = msg
        tvStatus.visibility = View.VISIBLE
    }

    private fun registerScreenLockUnlockReceiver() {
        if (screenLockUnlockReceiver != null) return
        screenLockUnlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!isKapamilyaTtsReady) return
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        val lockMsg = "Naka-lock na ang screen, aking Kapamilya. Magpahinga ka muna, bantay lang ako rito!"
                        kapamilyaTts?.speak(lockMsg, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_mail_lock")
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        val unlockMsg = "Na-unlock na ang screen, aking Kapamilya! Maligayang pagbabalik, nandito lang ako para sa iyo!"
                        kapamilyaTts?.speak(unlockMsg, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_mail_unlock")
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenLockUnlockReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(screenLockUnlockReceiver, filter)
            }
        } catch (_: Exception) {}
    }
}