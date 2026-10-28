/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Under the Banner of the Magna Carta & Bantay ng Dangal
 */

package com.shinji.serena.phone

import android.util.Base64
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * KapamilyaAes256GcmMeshEngine (v5.9.0)
 *
 * 1. 全通信・全シグナリング・全招待コード・AI表情メタデータの完全 AES-256-GCM 認証付き暗号化
 *    - 鍵導出: PBKDF2-HMAC-SHA256 (100,000反復, 256-bit鍵)
 *    - 暗号方式: AES/GCM/NoPadding (96-bit / 12-byte SecureRandom IV + 128-bit / 16-byte 認証タグ + AAD検証)
 *    - 短縮安全確認コード (SAS Fingerprint): SHA-256 鍵ハッシュの先頭4バイトを `XXXX-XXXX` 形式で音声案内
 * 2. フルメッシュ P2P グループ通話管理:
 *    - ビデオ通話: 最大 6人 (`MAX_VIDEO_PARTICIPANTS = 6`)
 *    - 音声通話: 最大 10人 (`MAX_AUDIO_PARTICIPANTS = 10`)
 */
class KapamilyaAes256GcmMeshEngine(
    private val localDisplayName: String,
    private val onMeshEvent: (String) -> Unit,
    private val onPartnerExpressionReceived: (participantName: String, expressionText: String) -> Unit
) {

    companion object {
        private const val TAG = "KapamilyaAes256GcmMesh"
        const val MAX_VIDEO_PARTICIPANTS = 6
        const val MAX_AUDIO_PARTICIPANTS = 10
        const val MESH_UDP_PORT = 45882
        private const val PBKDF2_ITERATIONS = 100_000
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val WIRE_PREFIX = "KSP59_GCM:"
    }

    data class MeshParticipant(
        val peerId: String,
        var displayName: String,
        var endpoint: String,
        var isVideoEnabled: Boolean,
        var lastSeenMs: Long,
        var latestExpressionSummary: String = "笑顔で参加中"
    )

    private val secureRandom = SecureRandom()
    private val participants = ConcurrentHashMap<String, MeshParticipant>()
    private val ioExecutor = Executors.newCachedThreadPool()

    @Volatile
    private var currentRoomName: String = "kapamilya-serena-room"

    @Volatile
    private var currentPassphrase: String = "Kapamilya-Serena-Secret-Key"

    @Volatile
    private var currentAesKey: SecretKey? = null

    @Volatile
    private var currentKeyFingerprint: String = "----"

    @Volatile
    private var isVideoRoomMode: Boolean = true

    @Volatile
    private var isRunning: Boolean = false

    private var udpSocket: DatagramSocket? = null
    private val localPeerId: String = "AND-" + (1000 + secureRandom.nextInt(9000))

    init {
        configureRoomAndDeriveKey(currentRoomName, currentPassphrase, isVideo = true)
    }

    /**
     * ルーム名と合言葉（パスフレーズ）から PBKDF2-HMAC-SHA256 (100,000回反復) で
     * 256ビット AES-GCM 鍵と安全確認フィンガープリントを生成する。
     */
    @Synchronized
    fun configureRoomAndDeriveKey(roomName: String, passphrase: String, isVideo: Boolean): String {
        currentRoomName = roomName.trim().ifEmpty { "kapamilya-serena-room" }
        currentPassphrase = passphrase.trim().ifEmpty { currentRoomName }
        isVideoRoomMode = isVideo

        val saltStr = "KapamilyaSerenaPhone_AES256GCM_Salt_v5.9:$currentRoomName"
        val saltBytes = saltStr.toByteArray(StandardCharsets.UTF_8)
        val spec = PBEKeySpec(
            currentPassphrase.toCharArray(),
            saltBytes,
            PBKDF2_ITERATIONS,
            256
        )
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val rawKeyBytes = factory.generateSecret(spec).encoded
        currentAesKey = SecretKeySpec(rawKeyBytes, "AES")

        val sha256 = MessageDigest.getInstance("SHA-256").digest(rawKeyBytes)
        currentKeyFingerprint = String.format(
            "%02X%02X-%02X%02X",
            sha256[0].toInt() and 0xFF,
            sha256[1].toInt() and 0xFF,
            sha256[2].toInt() and 0xFF,
            sha256[3].toInt() and 0xFF
        )

        // 自分自身をスロット1に登録
        participants.clear()
        participants[localPeerId] = MeshParticipant(
            peerId = localPeerId,
            displayName = "$localDisplayName (自分)",
            endpoint = "local",
            isVideoEnabled = isVideo,
            lastSeenMs = System.currentTimeMillis(),
            latestExpressionSummary = "カメラ正面・参加中"
        )

        return currentKeyFingerprint
    }

    fun getKeyFingerprint(): String = currentKeyFingerprint

    fun getMaxParticipantsForCurrentMode(): Int =
        if (isVideoRoomMode) MAX_VIDEO_PARTICIPANTS else MAX_AUDIO_PARTICIPANTS

    fun getActiveParticipantCount(): Int = participants.size.coerceAtLeast(1)

    fun getParticipantsList(): List<MeshParticipant> =
        participants.values.sortedBy { it.peerId }

    /**
     * AES-256-GCM で任意のプレーンテキストを暗号化し、`KSP59_GCM:<Base64(IV + Ciphertext + Tag)>` を返す。
     */
    fun encryptAes256Gcm(plainText: String): String {
        val key = currentAesKey ?: throw IllegalStateException("AES-256-GCM key not initialized")
        val iv = ByteArray(GCM_IV_LENGTH)
        secureRandom.nextBytes(iv)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.ENCRYPT_MODE, key, gcmSpec)

        val aad = "KAPAMILYA_E2EE_V59:$currentRoomName".toByteArray(StandardCharsets.UTF_8)
        cipher.updateAAD(aad)

        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)

        return WIRE_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    /**
     * `KSP59_GCM:<Base64(IV + Ciphertext + Tag)>` を AES-256-GCM で復号・認証検証する。
     * 改ざんや鍵不一致がある場合は AEADBadTagException が発生し null を返す（完全拒否）。
     */
    fun decryptAes256Gcm(wirePayload: String): String? {
        val key = currentAesKey ?: return null
        val trimmed = wirePayload.trim()
        if (!trimmed.startsWith(WIRE_PREFIX)) return null

        return try {
            val combined = Base64.decode(trimmed.removePrefix(WIRE_PREFIX), Base64.NO_WRAP)
            if (combined.size < GCM_IV_LENGTH + 16) return null

            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH, combined.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, key, gcmSpec)

            val aad = "KAPAMILYA_E2EE_V59:$currentRoomName".toByteArray(StandardCharsets.UTF_8)
            cipher.updateAAD(aad)

            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "AES-256-GCM authentication/decryption rejected packet: ${e.message}")
            null
        }
    }

    /**
     * AES-256-GCM 暗号化済みの WebRTC グループ通話招待コードを発行する。
     */
    fun createEncryptedGroupInviteCode(): String {
        val maxCap = getMaxParticipantsForCurrentMode()
        val rawOffer = "KAPAMILYA-MESH-INVITE|v=5.9.0|room=$currentRoomName|mode=${if (isVideoRoomMode) "VIDEO_MAX6" else "AUDIO_MAX10"}|cap=${ getActiveParticipantCount() }/$maxCap|peer=$localPeerId|name=$localDisplayName|sas=$currentKeyFingerprint|ts=${System.currentTimeMillis()}"
        return encryptAes256Gcm(rawOffer)
    }

    /**
     * 受け取った暗号化招待コードを復号・認証し、メッシュ参加者を登録する。
     */
    fun acceptEncryptedGroupInviteCode(encryptedCode: String): Pair<Boolean, String> {
        val decrypted = decryptAes256Gcm(encryptedCode)
            ?: return false to "AES-256-GCM 認証エラー：合言葉（暗号鍵）が異なるか、招待コードが改ざんされているため拒否しました。"

        var remotePeer = "PEER-" + (1000 + secureRandom.nextInt(9000))
        var remoteName = "Kapamilya メンバー"
        var remoteVideo = isVideoRoomMode

        for (part in decrypted.split("|")) {
            when {
                part.startsWith("peer=") -> remotePeer = part.removePrefix("peer=")
                part.startsWith("name=") -> remoteName = part.removePrefix("name=")
                part.startsWith("mode=") -> remoteVideo = part.contains("VIDEO")
            }
        }

        val addedMsg = registerOrUpdateRemoteParticipant(remotePeer, remoteName, "Invited-P2P", remoteVideo)
        return true to addedMsg
    }

    /**
     * グループ通話へリモート参加者を登録（ビデオ最大6人・音声最大10人の上限チェック付き）
     */
    @Synchronized
    fun registerOrUpdateRemoteParticipant(
        peerId: String,
        displayName: String,
        endpoint: String,
        wantsVideo: Boolean
    ): String {
        val existing = participants[peerId]
        if (existing != null) {
            existing.displayName = displayName
            existing.endpoint = endpoint
            existing.isVideoEnabled = wantsVideo && isVideoRoomMode
            existing.lastSeenMs = System.currentTimeMillis()
            return "${displayName} さんの暗号化ストリームを更新しました（現在 ${participants.size}/${getMaxParticipantsForCurrentMode()}名）。"
        }

        val maxLimit = getMaxParticipantsForCurrentMode()
        if (participants.size >= maxLimit) {
            return if (isVideoRoomMode) {
                "ビデオ通話の最大人数（${MAX_VIDEO_PARTICIPANTS}人）に達しているため、${displayName} さんの追加をブロックしました。音声通話モードなら最大${MAX_AUDIO_PARTICIPANTS}人まで参加できます。"
            } else {
                "音声通話の最大人数（${MAX_AUDIO_PARTICIPANTS}人）に達しているため、新規参加をブロックしました。"
            }
        }

        participants[peerId] = MeshParticipant(
            peerId = peerId,
            displayName = displayName,
            endpoint = endpoint,
            isVideoEnabled = wantsVideo && isVideoRoomMode,
            lastSeenMs = System.currentTimeMillis(),
            latestExpressionSummary = "穏やかな笑顔（笑顔度 88%）でカメラを見ています"
        )

        val status = "🔐 AES-256-GCM 認証完了：${displayName} さんが参加しました！（現在 ${participants.size}/${maxLimit}名・安全確認コード: $currentKeyFingerprint）"
        onMeshEvent(status)
        return status
    }

    fun startMeshSignalingService() {
        if (isRunning) return
        isRunning = true

        ioExecutor.execute {
            try {
                val sock = DatagramSocket(MESH_UDP_PORT).apply {
                    broadcast = true
                }
                udpSocket = sock
                val buf = ByteArray(8192)
                while (isRunning) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val wire = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                    val plain = decryptAes256Gcm(wire) ?: continue
                    handleAuthenticatedMeshPacket(plain, pkt.address.hostAddress ?: "peer")
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stopMeshSignalingService() {
        isRunning = false
        try {
            broadcastEncryptedMeshPacket("MESH_LEAVE|peer=$localPeerId|name=$localDisplayName")
        } catch (_: Exception) {}
        try {
            udpSocket?.close()
        } catch (_: Exception) {}
        udpSocket = null
    }

    fun broadcastEncryptedJoin() {
        broadcastEncryptedMeshPacket(
            "MESH_JOIN|peer=$localPeerId|name=$localDisplayName|video=${if (isVideoRoomMode) 1 else 0}"
        )
    }

    fun broadcastEncryptedExpression(expressionSummary: String) {
        participants[localPeerId]?.latestExpressionSummary = expressionSummary
        broadcastEncryptedMeshPacket(
            "MESH_EXPRESSION|peer=$localPeerId|name=$localDisplayName|exp=$expressionSummary"
        )
    }

    private fun broadcastEncryptedMeshPacket(plainPayload: String) {
        ioExecutor.execute {
            try {
                val encrypted = encryptAes256Gcm(plainPayload)
                val data = encrypted.toByteArray(StandardCharsets.UTF_8)
                DatagramSocket().use { sender ->
                    sender.broadcast = true
                    val pkt = DatagramPacket(
                        data,
                        data.size,
                        InetAddress.getByName("255.255.255.255"),
                        MESH_UDP_PORT
                    )
                    sender.send(pkt)
                }
            } catch (_: Exception) {}
        }
    }

    private fun handleAuthenticatedMeshPacket(plain: String, senderIp: String) {
        if (plain.contains("peer=$localPeerId")) return

        var peerId = "PEER-$senderIp"
        var name = "Kapamilya ($senderIp)"
        var video = true
        var exp = ""

        for (token in plain.split("|")) {
            when {
                token.startsWith("peer=") -> peerId = token.removePrefix("peer=")
                token.startsWith("name=") -> name = token.removePrefix("name=")
                token.startsWith("video=") -> video = token.removePrefix("video=") == "1"
                token.startsWith("exp=") -> exp = token.removePrefix("exp=")
            }
        }

        when {
            plain.startsWith("MESH_JOIN|") -> {
                registerOrUpdateRemoteParticipant(peerId, name, senderIp, video)
            }
            plain.startsWith("MESH_LEAVE|") -> {
                val removed = participants.remove(peerId)
                if (removed != null) {
                    onMeshEvent("${removed.displayName} さんが退室しました（残り ${participants.size}/${getMaxParticipantsForCurrentMode()}名）。")
                }
            }
            plain.startsWith("MESH_EXPRESSION|") -> {
                val p = participants[peerId]
                if (p != null && exp.isNotBlank()) {
                    p.latestExpressionSummary = exp
                    p.lastSeenMs = System.currentTimeMillis()
                    onPartnerExpressionReceived(p.displayName, exp)
                }
            }
        }
    }

    /**
     * グループ通話に参加している全メンバーの暗号化状態・人数・それぞれの表情をまとめて文章化する。
     */
    fun buildAllParticipantsAndExpressionsSummary(): String {
        val maxCap = getMaxParticipantsForCurrentMode()
        val modeLabel = if (isVideoRoomMode) "ビデオ通話（最大6人）" else "音声通話（最大10人）"
        val list = getParticipantsList()

        val sb = StringBuilder()
        sb.append("🔐 AES-256-GCM 完全暗号化（安全確認コード: $currentKeyFingerprint）• ")
        sb.append("$modeLabel 参加人数: ${list.size}/${maxCap}名。")

        val remotes = list.filter { it.peerId != localPeerId }
        if (remotes.isEmpty()) {
            sb.append("現在あなた（$localDisplayName）がルームで待機中です。あと ${maxCap - 1}名まで参加できます。")
        } else {
            for ((idx, p) in remotes.withIndex()) {
                sb.append(" [${idx + 2}人目] ${p.displayName}: ${p.latestExpressionSummary}。")
            }
        }
        return sb.toString()
    }
}
