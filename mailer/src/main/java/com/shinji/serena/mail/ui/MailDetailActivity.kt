package com.shinji.serena.mail.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.shinji.serena.mail.R
import com.shinji.serena.mail.ai.Gemma4MailEngine
import com.shinji.serena.mail.data.MailMessage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * MailDetailActivity
 * メール詳細閲覧 ＆ Gemma 4 オンデバイス要約 ＆ AI返信画面
 */
class MailDetailActivity : AppCompatActivity() {

    private var currentMail: MailMessage? = null
    private val gemma4Engine by lazy { Gemma4MailEngine.getInstance(this) }
    private val dateFormat = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault())

    private lateinit var btnSummarizeGemma4: Button
    private lateinit var btnAiReply: Button
    private lateinit var layoutSummaryCard: LinearLayout
    private lateinit var tvSummaryContent: TextView
    private lateinit var tvSubject: TextView
    private lateinit var tvSender: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvBody: TextView
    private lateinit var btnReply: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mail_detail)

        currentMail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra("MAIL_ITEM", MailMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra("MAIL_ITEM") as? MailMessage
        }

        val mail = currentMail
        if (mail == null) {
            finish()
            return
        }

        btnSummarizeGemma4 = findViewById(R.id.btnSummarizeGemma4)
        btnAiReply = findViewById(R.id.btnAiReply)
        layoutSummaryCard = findViewById(R.id.layoutSummaryCard)
        tvSummaryContent = findViewById(R.id.tvSummaryContent)
        tvSubject = findViewById(R.id.tvSubject)
        tvSender = findViewById(R.id.tvSender)
        tvDate = findViewById(R.id.tvDate)
        tvBody = findViewById(R.id.tvBody)
        btnReply = findViewById(R.id.btnReply)

        tvSubject.text = mail.subject
        tvSender.text = getString(R.string.mail_label_from, mail.sender)
        val dateStr = if (mail.receivedDate != null) dateFormat.format(mail.receivedDate) else ""
        tvDate.text = getString(R.string.mail_label_date, dateStr)
        tvBody.text = mail.body

        // アクセシビリティヘッダー設定
        tvSubject.contentDescription = getString(R.string.mail_label_subject, mail.subject)
        tvSender.contentDescription = getString(R.string.mail_label_from, mail.sender)

        // 未読メールの場合、バックグラウンドでGmailサーバーに即座に既読フラグ（SEEN）を同期
        if (mail.isUnread) {
            mail.isUnread = false
            val prefs = com.shinji.serena.mail.data.AccountPreferences(this)
            val email = prefs.getEmail()
            val credential = prefs.getAuthCredential()
            val isOAuth = prefs.isOAuth()
            val uid = mail.uid
            if (email.isNotEmpty() && credential.isNotEmpty() && uid > 0) {
                lifecycleScope.launch {
                    withContext(NonCancellable) {
                        com.shinji.serena.mail.service.GmailService().markAsRead(email, credential, uid, isOAuth)
                    }
                }
            }
        }

        // Gemma 4 で要約ボタン
        btnSummarizeGemma4.setOnClickListener {
            val targetMail = currentMail ?: return@setOnClickListener
            btnSummarizeGemma4.isEnabled = false
            layoutSummaryCard.visibility = View.VISIBLE
            tvSummaryContent.text = getString(R.string.mail_status_summarizing)

            lifecycleScope.launch {
                try {
                    val summary = gemma4Engine.summarizeEmail(targetMail.sender, targetMail.subject, targetMail.body)
                    tvSummaryContent.text = summary
                    layoutSummaryCard.contentDescription = getString(R.string.mail_summary_result_fmt, summary)
                } finally {
                    btnSummarizeGemma4.isEnabled = true
                }
            }
        }

        // AI返信文作成ボタン
        btnAiReply.setOnClickListener {
            val targetMail = currentMail ?: return@setOnClickListener
            val replyIntent = Intent(this, ComposeMailActivity::class.java).apply {
                putExtra("REPLY_TO", targetMail.senderAddress.ifEmpty { targetMail.sender })
                putExtra("REPLY_SUBJECT", if (targetMail.subject.startsWith("Re:", ignoreCase = true)) targetMail.subject else "Re: ${targetMail.subject}")
                putExtra("ORIGINAL_BODY", targetMail.body)
                putExtra("AUTO_GENERATE_AI", true)
            }
            startActivity(replyIntent)
        }

        // 通常返信ボタン
        btnReply.setOnClickListener {
            val targetMail = currentMail ?: return@setOnClickListener
            val replyIntent = Intent(this, ComposeMailActivity::class.java).apply {
                putExtra("REPLY_TO", targetMail.senderAddress.ifEmpty { targetMail.sender })
                putExtra("REPLY_SUBJECT", if (targetMail.subject.startsWith("Re:", ignoreCase = true)) targetMail.subject else "Re: ${targetMail.subject}")
                putExtra("ORIGINAL_BODY", targetMail.body)
            }
            startActivity(replyIntent)
        }
    }
}
