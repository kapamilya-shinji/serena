package com.shinji.serena.mail.service

import android.content.Context
import android.net.Uri
import android.util.Log
import com.shinji.serena.mail.data.MailAttachment
import com.shinji.serena.mail.data.MailMessage
import com.sun.mail.imap.IMAPFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.io.UnsupportedEncodingException
import java.nio.charset.Charset
import java.util.Properties
import javax.activation.DataHandler
import javax.activation.DataSource
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Part
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Store
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimeUtility

/**
 * GmailService
 * 
 * Gmail (IMAP over SSL: port 993, SMTP over SSL: port 465) による
 * 完全リアルタイム・セキュアなメール送受信＆添付ファイル対応エンジン。
 */
class GmailService {

    companion object {
        private const val TAG = "GmailService"
        private const val IMAP_HOST = "imap.gmail.com"
        private const val IMAP_PORT = "993"
        private const val SMTP_HOST = "smtp.gmail.com"
        private const val SMTP_PORT = "465"
    }

    private fun buildImapProperties(isOAuth: Boolean, timeoutMs: String = "15000"): Properties {
        return Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", IMAP_HOST)
            put("mail.imaps.port", IMAP_PORT)
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.timeout", timeoutMs)
            put("mail.imaps.connectiontimeout", timeoutMs)
            put("mail.imaps.writetimeout", timeoutMs)
            if (isOAuth) {
                put("mail.imaps.sasl.enable", "true")
                put("mail.imaps.sasl.mechanisms", "XOAUTH2")
                put("mail.imaps.auth.login.disable", "true")
                put("mail.imaps.auth.plain.disable", "true")
            }
        }
    }

    private fun decodeMimeHeaderSafely(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return try {
            MimeUtility.decodeText(raw)
        } catch (_: Exception) {
            raw
        }
    }

    /**
     * アカウント接続テスト (アプリパスワード / OAuth2 トークン両対応)
     */
    suspend fun testConnection(
        email: String,
        tokenOrPassword: String,
        isOAuth: Boolean = false
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        var store: Store? = null
        try {
            val props = buildImapProperties(isOAuth = isOAuth, timeoutMs = "10000")
            val session = Session.getInstance(props)
            store = session.getStore("imaps")
            store.connect(IMAP_HOST, email, tokenOrPassword)
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Connection test failed: ${e.message}", e)
            Result.failure(e)
        } finally {
            try { store?.close() } catch (_: Exception) {}
        }
    }

    /**
     * 受信トレイから最新メッセージを取得 (アプリパスワード / OAuth2 トークン両対応)
     */
    suspend fun fetchInbox(
        email: String,
        tokenOrPassword: String,
        isOAuth: Boolean = false,
        maxCount: Int = 30
    ): Result<List<MailMessage>> = withContext(Dispatchers.IO) {
        var store: Store? = null
        var inbox: Folder? = null
        try {
            val props = buildImapProperties(isOAuth = isOAuth, timeoutMs = "15000")
            val session = Session.getInstance(props)
            store = session.getStore("imaps")
            store.connect(IMAP_HOST, email, tokenOrPassword)

            inbox = store.getFolder("INBOX")
            inbox.open(Folder.READ_ONLY)

            val imapFolder = inbox as? IMAPFolder

            val total = inbox.messageCount
            if (total <= 0) {
                return@withContext Result.success(emptyList())
            }

            val startIndex = (total - maxCount + 1).coerceAtLeast(1)
            val rawMessages = inbox.getMessages(startIndex, total)

            val resultList = mutableListOf<MailMessage>()
            // 新しい順（降順）に処理
            for (i in rawMessages.indices.reversed()) {
                ensureActive()
                val msg = rawMessages[i]
                try {
                    val uid = try {
                        if (imapFolder != null) imapFolder.getUID(msg) else msg.messageNumber.toLong()
                    } catch (_: Exception) {
                        msg.messageNumber.toLong()
                    }

                    var senderStr = "Unknown"
                    var senderAddress = ""
                    try {
                        val fromArray = msg.from
                        if (!fromArray.isNullOrEmpty()) {
                            val addr = fromArray[0] as? InternetAddress
                            senderStr = decodeMimeHeaderSafely(addr?.personal)
                                .ifBlank { addr?.address ?: decodeMimeHeaderSafely(fromArray[0].toString()) }
                            senderAddress = addr?.address ?: ""
                        }
                    } catch (_: Exception) {
                        val rawFrom = msg.getHeader("From")?.firstOrNull()
                        if (!rawFrom.isNullOrBlank()) {
                            val decodedFrom = decodeMimeHeaderSafely(rawFrom)
                            senderStr = decodedFrom
                            senderAddress = decodedFrom.substringAfter("<", decodedFrom).substringBefore(">").trim()
                        }
                    }

                    val toList = try {
                        msg.getRecipients(Message.RecipientType.TO)?.map { decodeMimeHeaderSafely(it.toString()) } ?: emptyList()
                    } catch (_: Exception) {
                        msg.getHeader("To")?.map { decodeMimeHeaderSafely(it) } ?: emptyList()
                    }

                    val subject = try {
                        msg.subject?.let { decodeMimeHeaderSafely(it) }
                            ?: msg.getHeader("Subject")?.firstOrNull()?.let { decodeMimeHeaderSafely(it) }
                            ?: "(No Subject)"
                    } catch (_: Exception) {
                        msg.getHeader("Subject")?.firstOrNull()?.let { decodeMimeHeaderSafely(it) } ?: "(No Subject)"
                    }

                    val body = extractBodyText(msg)
                    val isUnread = try { !msg.isSet(Flags.Flag.SEEN) } catch (_: Exception) { false }
                    val date = try { msg.sentDate ?: msg.receivedDate } catch (_: Exception) { null }

                    resultList.add(
                        MailMessage(
                            messageId = msg.messageNumber.toString(),
                            sender = senderStr,
                            senderAddress = senderAddress,
                            recipients = toList,
                            subject = subject,
                            body = body,
                            receivedDate = date,
                            isUnread = isUnread,
                            uid = uid
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Error parsing message $i: ${e.message}")
                }
            }

            Result.success(resultList)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch inbox: ${e.message}", e)
            Result.failure(e)
        } finally {
            try { if (inbox?.isOpen == true) inbox.close(false) } catch (_: Exception) {}
            try { store?.close() } catch (_: Exception) {}
        }
    }

    /**
     * メールを既読化（Gmailサーバー上の SEEN フラグを更新）
     */
    suspend fun markAsRead(
        email: String,
        tokenOrPassword: String,
        uid: Long,
        isOAuth: Boolean = false
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        var store: Store? = null
        var inbox: Folder? = null
        try {
            val props = buildImapProperties(isOAuth = isOAuth, timeoutMs = "10000")
            val session = Session.getInstance(props)
            store = session.getStore("imaps")
            store.connect(IMAP_HOST, email, tokenOrPassword)

            inbox = store.getFolder("INBOX")
            inbox.open(Folder.READ_WRITE)

            val imapFolder = inbox as? IMAPFolder
            val msg = if (imapFolder != null && uid > 0) {
                imapFolder.getMessageByUID(uid)
            } else if (uid in 1..inbox.messageCount.toLong()) {
                inbox.getMessage(uid.toInt())
            } else {
                null
            }

            if (msg != null) {
                msg.setFlag(Flags.Flag.SEEN, true)
                Log.i(TAG, "Successfully marked message (UID=$uid) as SEEN on Gmail server")
            }
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to mark as read (UID=$uid): ${e.message}")
            Result.failure(e)
        } finally {
            try { if (inbox?.isOpen == true) inbox.close(true) } catch (_: Exception) {}
            try { store?.close() } catch (_: Exception) {}
        }
    }

    /**
     * メール送信 ＆ 音声/画像/ファイル添付対応 ＆ 送信トレイ自動同期
     * (.flac, .wav, .mp3, 写真, ドキュメント, ドライブ等あらゆる添付に対応)
     */
    suspend fun sendEmail(
        context: Context,
        fromEmail: String,
        tokenOrPassword: String,
        toEmail: String,
        subject: String,
        bodyText: String,
        attachments: List<MailAttachment> = emptyList(),
        isOAuth: Boolean = false
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        var store: Store? = null
        try {
            val props = Properties().apply {
                for (proto in listOf("smtp", "smtps")) {
                    put("mail.$proto.host", SMTP_HOST)
                    put("mail.$proto.port", SMTP_PORT)
                    put("mail.$proto.auth", "true")
                    put("mail.$proto.ssl.enable", "true")
                    put("mail.$proto.ssl.checkserveridentity", "true")
                    put("mail.$proto.timeout", "30000")
                    put("mail.$proto.connectiontimeout", "30000")
                    put("mail.$proto.writetimeout", "30000")
                    if (isOAuth) {
                        put("mail.$proto.sasl.enable", "true")
                        put("mail.$proto.sasl.mechanisms", "XOAUTH2")
                        put("mail.$proto.auth.login.disable", "true")
                        put("mail.$proto.auth.plain.disable", "true")
                    }
                }
            }

            val session = Session.getInstance(props, object : javax.mail.Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication {
                    return PasswordAuthentication(fromEmail, tokenOrPassword)
                }
            })

            val parsedRecipients = InternetAddress.parse(toEmail.replace(";", ",").trim(), false)
            if (parsedRecipients.isEmpty()) {
                throw IllegalArgumentException("Invalid recipient email address: $toEmail")
            }

            val message = MimeMessage(session).apply {
                setFrom(InternetAddress(fromEmail, "Shinji", "UTF-8"))
                setRecipients(Message.RecipientType.TO, parsedRecipients)
                setSubject(subject, "UTF-8")
                sentDate = java.util.Date()
            }

            if (attachments.isEmpty()) {
                message.setText(bodyText, "UTF-8")
            } else {
                val multipart = MimeMultipart("mixed")

                // テキスト本文パート
                val textPart = MimeBodyPart().apply {
                    setText(bodyText, "UTF-8")
                }
                multipart.addBodyPart(textPart)

                // 各添付ファイルパート (.flac, .wav, .mp3, 写真, ドキュメント等)
                for (att in attachments) {
                    ensureActive()
                    try {
                        val attachPart = MimeBodyPart()
                        val dataSource = UriDataSource(context, att.uri, att.fileName, att.mimeType)
                        attachPart.dataHandler = DataHandler(dataSource)
                        attachPart.fileName = MimeUtility.encodeText(att.fileName, "UTF-8", null)
                        multipart.addBodyPart(attachPart)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to attach file ${att.fileName}: ${e.message}", e)
                    }
                }
                message.setContent(multipart)
            }
            message.saveChanges()

            // SMTP送信
            if (isOAuth) {
                val transport = session.getTransport("smtps")
                try {
                    transport.connect(SMTP_HOST, fromEmail, tokenOrPassword)
                    transport.sendMessage(message, message.allRecipients)
                } finally {
                    try { transport.close() } catch (_: Exception) {}
                }
            } else {
                Transport.send(message)
            }
            Log.i(TAG, "Email successfully sent to $toEmail")

            // 送信済みトレイ（[Gmail]/Sent Mail または Sent）にコピー保存して公式Gmailと完全同期
            var sentFolder: Folder? = null
            try {
                val imapProps = buildImapProperties(isOAuth = isOAuth, timeoutMs = "15000")
                val imapSession = Session.getInstance(imapProps)
                store = imapSession.getStore("imaps")
                store.connect(IMAP_HOST, fromEmail, tokenOrPassword)

                val sentFolderNames = listOf("[Gmail]/Sent Mail", "[Gmail]/送信済みトレイ", "Sent", "Sent Messages")
                for (name in sentFolderNames) {
                    try {
                        val folder = store.getFolder(name)
                        if (folder.exists()) {
                            sentFolder = folder
                            break
                        }
                    } catch (_: Exception) {}
                }

                if (sentFolder != null) {
                    sentFolder.open(Folder.READ_WRITE)
                    message.setFlag(Flags.Flag.SEEN, true)
                    sentFolder.appendMessages(arrayOf(message))
                    Log.i(TAG, "Successfully synced sent email to Gmail sent folder: ${sentFolder.fullName}")
                }
            } catch (sentEx: Exception) {
                Log.w(TAG, "Warning: Could not sync to sent folder: ${sentEx.message}")
            } finally {
                try { if (sentFolder?.isOpen == true) sentFolder.close(false) } catch (_: Exception) {}
            }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send email: ${e.message}", e)
            Result.failure(e)
        } finally {
            try { store?.close() } catch (_: Exception) {}
        }
    }

    /**
     * MimeMessageからプレーンテキスト本文を抽出
     */
    private fun extractBodyText(part: Part): String {
        return try {
            when {
                part.isMimeType("text/plain") -> readPartTextSafely(part)
                part.isMimeType("text/html") -> {
                    val html = readPartTextSafely(part)
                    android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                }
                part.isMimeType("multipart/*") -> {
                    val content = part.content
                    if (content is MimeMultipart) {
                        extractTextFromMultipart(content)
                    } else {
                        ""
                    }
                }
                else -> {
                    val content = part.content
                    when (content) {
                        is String -> content
                        is MimeMultipart -> extractTextFromMultipart(content)
                        else -> ""
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract body text: ${e.message}")
            ""
        }
    }

    private fun readPartTextSafely(part: Part): String {
        return try {
            when (val content = part.content) {
                is String -> content
                is InputStream -> content.use { it.readBytes().toString(Charsets.UTF_8) }
                else -> content?.toString() ?: ""
            }
        } catch (e: UnsupportedEncodingException) {
            try {
                val contentType = part.contentType ?: ""
                val charsetName = Regex("charset=[\"]?([^;\"]+)", RegexOption.IGNORE_CASE)
                    .find(contentType)?.groupValues?.getOrNull(1)?.trim() ?: "UTF-8"
                val resolvedCharset = when (charsetName.lowercase()) {
                    "cp932", "ms932", "windows-31j", "shift_jis", "sjis" -> Charset.forName("Shift_JIS")
                    "iso-2022-jp" -> Charset.forName("ISO-2022-JP")
                    else -> Charsets.UTF_8
                }
                part.inputStream.use { it.readBytes().toString(resolvedCharset) }
            } catch (_: Exception) {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractTextFromMultipart(multipart: MimeMultipart): String {
        var htmlFallback: String? = null
        val count = try { multipart.count } catch (_: Exception) { 0 }
        for (i in 0 until count) {
            val bodyPart = try { multipart.getBodyPart(i) } catch (_: Exception) { continue }
            val disposition = try { bodyPart.disposition } catch (_: Exception) { null }
            if (Part.ATTACHMENT.equals(disposition, ignoreCase = true)) {
                continue
            }
            if (bodyPart.isMimeType("text/plain")) {
                val plain = readPartTextSafely(bodyPart)
                if (plain.isNotBlank()) return plain
            } else if (bodyPart.isMimeType("text/html")) {
                if (htmlFallback.isNullOrBlank()) {
                    val html = readPartTextSafely(bodyPart)
                    htmlFallback = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                }
            } else if (bodyPart.isMimeType("multipart/*")) {
                val nested = try { bodyPart.content as? MimeMultipart } catch (_: Exception) { null }
                if (nested != null) {
                    val text = extractTextFromMultipart(nested)
                    if (text.isNotBlank()) return text
                }
            }
        }
        return htmlFallback ?: ""
    }

    /**
     * Android Content Uri 用の DataSource 実装
     * オーディオ(.flac/.wav/.mp3)、画像、ドキュメント、Googleドライブ等を安全にストリーミング
     */
    private class UriDataSource(
        private val context: Context,
        private val uri: Uri,
        private val name: String,
        private val mime: String
    ) : DataSource {
        override fun getInputStream(): InputStream {
            return context.contentResolver.openInputStream(uri)
                ?: throw java.io.FileNotFoundException("Cannot open stream for URI: $uri")
        }

        override fun getOutputStream(): OutputStream {
            throw UnsupportedOperationException("Writing to attachment URI is not supported")
        }

        override fun getContentType(): String {
            return if (mime.isNotEmpty()) mime else "application/octet-stream"
        }

        override fun getName(): String {
            return name
        }
    }
}
