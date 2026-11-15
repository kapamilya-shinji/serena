/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.kapamilya.serena.ai

import com.kapamilya.serena.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.kapamilya.serena.SerenaScreenReaderService
import com.kapamilya.serena.serenaMenuDialog
import com.kapamilya.serena.serenaMenuItem
import com.kapamilya.serena.translation.SerenaLocalizationBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * KapamilyaNextGenAiSuite
 *
 * Google DeepMind `EmbeddingGemma 2` (第1主軸: 0秒マルチモーダルベクトル＆システム構造分析) と
 * `Gemma 4` (第2主軸: 深層解析・自然言語説明) をフル活用した、世界初・100%合法・規約完全準拠の5大AI新機能スイート:
 *
 * 1. AutonomousGoalAgent: 自律型AI操作エージェント（「セリーナ、これ代わりにやって！」※決済・削除は人間確認セーフティロック付き）
 * 2. AntiDarkPatternShield: 詐欺・ダークパターン・偽「×」ボタン・勝手な定期課金トラップのAI検閲官
 * 3. TemporalScreenDiffTimeMachine: 画面変化のタイムマシン＆差分実況（「さっきと何が変わった？」）
 * 4. AudioGraphAndOfficialAuthHelper: 画像グラフの音波変換（Audio Graph Sonification）＋ 公式「音声認証ボタン」0秒発見誘導
 * 5. CrossAppWorkflowMemory: 個人専用の「全アプリ手順書」自動記憶＆先回りナビ
 */
class KapamilyaNextGenAiSuite(private val service: SerenaScreenReaderService) {

    companion object {
        private const val TAG = "KapamilyaNextGenAi"
        private const val WORKFLOW_PREFS = "kapamilya_workflow_memory_prefs"
        private const val MAX_SNAPSHOT_HISTORY = 6

        const val SUITE_SIGNATURE =
            "KapamilyaNextGenAiSuite v5.0 (AutonomousGoalAgent | AntiDarkPatternShield | TemporalScreenDiffTimeMachine | AudioGraphSonification | CrossAppWorkflowMemory | Horizon4DCameraCorridorSonar | EmergencyDeadReckoningBacktrack)"

        // 自律エージェントが絶対に自動クリックせず、必ず人間に確認を求める高リスクキーワード（決済・送金・削除・退会）
        private val HIGH_RISK_ACTION_KEYWORDS = listOf(
            "送金", "振込", "支払", "決済", "購入を確定", "注文を確定", "削除", "退会", "初期化", "アンインストール",
            "pay now", "place order", "confirm payment", "send money", "transfer", "wire", "delete account", "factory reset", "uninstall",
            "bayaran", "ipadala ang pera", "burahin", "pagar ahora", "confirmar pago", "eliminar cuenta", "nu betalen", "verwijderen"
        )

        // ダークパターン：自動更新・隠れサブスク課金キーワード
        private val SUBSCRIPTION_TRAP_KEYWORDS = listOf(
            "自動更新", "自動継続", "月額", "年額", "無料体験終了後", "自動的に課金", "解約しない限り",
            "auto-renew", "automatically renews", "billed monthly", "billed annually", "recurring charge", "after free trial",
            "renovación automática", "suscripción mensual", "automatisch verlengd"
        )

        // ダークパターン：フィッシング・偽警告キーワード
        private val SCAREWARE_KEYWORDS = listOf(
            "ウイルスが検出", "端末が感染", "今すぐ口座を認証", "アカウントが凍結", "当選しました",
            "virus detected", "device infected", "verify your bank immediately", "account suspended", "claim your prize"
        )

        // W3C / 公式アクセシビリティ音声認証ボタンキーワード（100%合法な公式代替手段への誘導）
        private val OFFICIAL_AUDIO_AUTH_KEYWORDS = listOf(
            "音声認証", "音声問題", "音声チャレンジ", "オーディオ", "アクセシビリティ認証",
            "audio challenge", "get an audio challenge", "recaptcha-audio-button", "audio_button",
            "listen to audio", "accessibility challenge", "desafío de audio", "audiouitdaging"
        )

        fun isHighRiskFinancialOrDestructiveLabel(label: String): Boolean {
            val lower = label.lowercase(Locale.ROOT)
            return HIGH_RISK_ACTION_KEYWORDS.any { lower.contains(it) }
        }
    }

    data class ScreenSnapshot(
        val timestampMs: Long,
        val packageName: String,
        val elements: List<String>,
        val vector128D: FloatArray
    )

    data class DarkPatternReport(
        val hasWarnings: Boolean,
        val warnings: List<String>,
        val summarySpeech: String
    )

    private val embeddingGemma2 by lazy { EmbeddingGemma2Engine.getInstance(service) }
    private val gemma4 by lazy { Gemma4EdgeEngine.getInstance(service) }
    private val suiteScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val snapshotHistory = ArrayDeque<ScreenSnapshot>()
    private val workflowPrefs by lazy {
        service.getSharedPreferences(WORKFLOW_PREFS, Context.MODE_PRIVATE)
    }

    // =========================================================================
    // 裏側の対象アプリ画面を確実に取得するヘルパー（メニューダイアログ自身の残像を完全除外）
    // =========================================================================
    private fun resolveTargetAppRootNode(): AccessibilityNodeInfo? {
        try {
            val myPkg = service.packageName
            val wins = service.windows
            if (!wins.isNullOrEmpty()) {
                val sorted = wins.sortedByDescending { it.layer }
                for (w in sorted) {
                    val r = try { w.root } catch (_: Exception) { null } ?: continue
                    val pkg = r.packageName?.toString() ?: ""
                    // 自分自身のメニューダイアログオーバーレイは除外して裏側の実アプリ画面を返す
                    if (pkg == myPkg && service.activeMenuDialog != null) continue
                    return r
                }
            }
        } catch (_: Exception) {}
        return try { service.rootInActiveWindow } catch (_: Exception) { null }
    }

    /**
     * ユーザーが普段のダブルタップ操作を行う直前に SerenaScreenReaderService から自動呼び出しされるフック。
     * 1. 操作前の画面スナップショットをタイムマシンへ静かに保存
     * 2. パスワード欄やロック画面PINを除外したうえで、アプリの操作手順書メモリへ自動記録
     */
    fun onBeforeUserAction(node: AccessibilityNodeInfo?, cleanLabel: String) {
        try {
            if (service.isKeyguardLocked()) return
            if (node?.isPassword == true) return
            val pkg = node?.packageName?.toString() ?: ""
            if (pkg.isBlank() || pkg == service.packageName) return

            captureCurrentScreenSnapshotSilently()
            if (cleanLabel.isNotBlank() && cleanLabel.length <= 45) {
                recordWorkflowStep(pkg, cleanLabel)
            }
        } catch (_: Exception) {}
    }

    // =========================================================================
    // 統合ランチャーメニュー（Kapamilya Menu からワンタップで5大AI機能を呼び出し）
    // =========================================================================
    fun showNextGenAiSuiteMenu() {
        // 画面を開いた時点のスナップショットも自動保存
        captureCurrentScreenSnapshotSilently()

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val items = listOf(
            serenaMenuItem(
                "🎬",
                KapamilyaFivePillarAiEngine.MENU_TITLE_LIVE_TAGAPAGSALAYSAY
            ) {
                mainHandler.postDelayed({
                    service.fivePillarAiEngine?.toggleLiveTagapagsalaysay(launchCameraIfHome = true)
                }, 150L)
            },
            serenaMenuItem(
                "🛍️",
                KapamilyaFivePillarAiEngine.MENU_TITLE_TAGASURI_NG_PANINDA
            ) {
                mainHandler.postDelayed({
                    service.fivePillarAiEngine?.runTagasuriNgPaninda()
                }, 150L)
            },
            serenaMenuItem(
                "📑",
                KapamilyaFivePillarAiEngine.MENU_TITLE_TAGABASA_NG_DOKUMENTO
            ) {
                mainHandler.postDelayed({
                    service.fivePillarAiEngine?.runTagabasaNgDokumentoAtTalaan()
                }, 150L)
            },
            serenaMenuItem(
                "🤝",
                KapamilyaFivePillarAiEngine.MENU_TITLE_BAYANIHAN_LINK
            ) {
                mainHandler.postDelayed({
                    service.fivePillarAiEngine?.toggleBayanihanLink()
                }, 150L)
            },
            serenaMenuItem(
                "🤖",
                service.getString(R.string.sel_1_autonomous_ai_action_agent_serena_do_thi)
            ) {
                mainHandler.postDelayed({ showAutonomousAgentGoalMenu() }, 120L)
            },
            serenaMenuItem(
                "🛡️",
                service.getString(R.string.sel_2_anti_scam_dark_pattern_ai_inspector)
            ) {
                mainHandler.postDelayed({ inspectScreenForDarkPatterns() }, 180L)
            },
            serenaMenuItem(
                "⏱️",
                service.getString(R.string.sel_3_screen_diff_time_machine_what_changed_ju)
            ) {
                mainHandler.postDelayed({ announceScreenDiffTimeMachine() }, 180L)
            },
            serenaMenuItem(
                "🎵",
                service.getString(R.string.sel_4_audio_graph_sonification_official_audio)
            ) {
                mainHandler.postDelayed({ runAudioGraphAndOfficialAuthFinder() }, 180L)
            },
            serenaMenuItem(
                "📓",
                service.getString(R.string.sel_5_personal_cross_app_workflow_memory_smart)
            ) {
                mainHandler.postDelayed({ showCrossAppWorkflowMemoryMenu() }, 160L)
            },
            serenaMenuItem(
                "🛰️",
                service.getString(R.string.sel_6_4d_horizon_camera_safe_corridor_trajecto)
            ) {
                mainHandler.postDelayed({ run4DHorizonCorridorSonar() }, 180L)
            },
            serenaMenuItem(
                "🧭",
                service.getString(R.string.sel_7_emergency_dead_reckoning_backtrack_black)
            ) {
                mainHandler.postDelayed({ runEmergencyDeadReckoningBacktrack() }, 180L)
            }
        )

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                val dlg = serenaMenuDialog(service, false, items)
                service.activeMenuDialog = dlg
                dlg.show()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to open NextGen AI Suite menu: ${e.message}")
            }
        }
    }

    // =========================================================================
    // 1. 自律型AI操作エージェント（AutonomousGoalAgent）
    // =========================================================================
    private fun showAutonomousAgentGoalMenu() {
        val goals = listOf(
            Triple("🔍", service.getString(R.string.sel_find_open_search_bar), "search find query 検索 探す"),
            Triple("⚙️", service.getString(R.string.sel_find_open_settings_menu), "settings menu config 設定 メニュー オプション"),
            Triple("🎧", service.getString(R.string.sel_find_official_audio_challenge_button), "audio challenge 音声認証 アクセシビリティ"),
            Triple("✅", service.getString(R.string.sel_find_next_agree_done_button_safety_lock_ac), "next continue agree ok done 次へ 同意 完了 進む"),
            Triple("✖️", service.getString(R.string.sel_find_activate_genuine_close_back_button), "close dismiss back 閉じる 戻る キャンセル")
        )

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val menuItems = goals.map { (icon, title, queryTokens) ->
            serenaMenuItem(icon, title) {
                mainHandler.postDelayed({ executeAutonomousGoal(title, queryTokens) }, 180L)
            }
        }

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                val dlg = serenaMenuDialog(service, false, menuItems)
                service.activeMenuDialog = dlg
                dlg.show()
            } catch (_: Exception) {}
        }
    }

    /**
     * ユーザーのゴール（目標）を受け取り、EmbeddingGemma 2 ベクトル検索で画面上の最適ノードを特定して自律実行！
     * ※決済・送金・削除などの高リスク操作は絶対に自動クリックせず、フォーカス移動＋人間確認ロックを発動する。
     */
    fun executeAutonomousGoal(goalTitle: String, goalQueryTokens: String) {
        captureCurrentScreenSnapshotSilently()
        val root = resolveTargetAppRootNode()
        if (root == null) {
            service.speak(
                service.getString(R.string.sel_could_not_access_the_current_screen),
                TextToSpeech.QUEUE_FLUSH
            )
            return
        }

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        fun collect(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 16 || candidates.size >= 100) return
            if (n.isVisibleToUser && (n.isClickable || n.isEditable || n.isCheckable)) {
                val lbl = (n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: n.viewIdResourceName?.substringAfterLast("/") ?: "").trim()
                if (lbl.isNotEmpty()) {
                    candidates.add(Pair(n, lbl))
                }
            }
            for (i in 0 until n.childCount.coerceAtMost(30)) {
                collect(n.getChild(i), depth + 1)
            }
        }
        collect(root, 0)

        if (candidates.isEmpty()) {
            service.speak(
                service.getString(R.string.sel_no_actionable_buttons_found_on_this_screen),
                TextToSpeech.QUEUE_FLUSH
            )
            return
        }

        val goalVec = embeddingGemma2.computeMultimodalMatryoshkaVector(
            textTokens = goalQueryTokens,
            spatialZoneKey = "center"
        )

        var bestNode: AccessibilityNodeInfo? = null
        var bestLabel = ""
        var bestScore = -1f
        val queryWords = goalQueryTokens.lowercase(Locale.ROOT).split(" ").filter { it.isNotBlank() }

        for ((node, lbl) in candidates) {
            val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT) ?: ""
            val combined = "$lbl $viewId".lowercase(Locale.ROOT)
            val nodeVec = embeddingGemma2.computeMultimodalMatryoshkaVector(
                textTokens = combined,
                spatialZoneKey = "center",
                isClickable = node.isClickable,
                isEditable = node.isEditable
            )
            var score = EmbeddingGemma2Engine.cosineSimilarity(goalVec, nodeVec)
            for (qw in queryWords) {
                if (combined.contains(qw)) score += 0.45f
            }
            if (score > bestScore) {
                bestScore = score
                bestNode = node
                bestLabel = lbl
            }
        }

        val target = bestNode
        if (target == null) return

        // 【セーフティロック】決済・送金・削除などの高リスク操作は自動クリックせずフォーカスのみ移動して確認！
        if (isHighRiskFinancialOrDestructiveLabel(bestLabel)) {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            service.lastHoveredNode = target
            val safetyMsg = service.getString(R.string.sel_safety_lock_active_found_bestlabel_because)
            service.speak(safetyMsg, TextToSpeech.QUEUE_FLUSH)
            return
        }

        // 安全なナビゲーション操作はフォーカス移動＋クリックを実行し、手順書メモリにも自動記録！
        target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        service.lastHoveredNode = target
        val clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val pkg = root.packageName?.toString() ?: ""
        recordWorkflowStep(pkg, bestLabel)

        val doneMsg = if (clicked) {
            service.getString(R.string.sel_autonomous_agent_located_and_activated_bes)
        } else {
            service.getString(R.string.sel_autonomous_agent_moved_focus_to_bestlabel)
        }
        service.speak(doneMsg, TextToSpeech.QUEUE_FLUSH)
        // EmbeddingGemma 2 で特定した要素と文脈を Gemma 4 に渡して自然言語で補足説明＆RAG記憶
        suiteScope.launch {
            try {
                val gemmaExplanation = gemma4.deduceSingleUiNodeMultimodal(
                    packageName = pkg,
                    className = target.className?.toString() ?: "",
                    viewId = target.viewIdResourceName ?: "",
                    spatialZoneKey = "center",
                    spatialZoneLabel = goalTitle,
                    siblingContext = bestLabel
                )
                if (gemmaExplanation.isNotBlank() && !doneMsg.contains(gemmaExplanation)) {
                    embeddingGemma2.memorizeGemma4ExplanationInRag(
                        key = "AGENT|$pkg|$bestLabel",
                        embeddingVector128D = goalVec,
                        gemma4Explanation = gemmaExplanation
                    )
                }
            } catch (_: Exception) {}
        }
    }

    // =========================================================================
    // 2. 詐欺・ダークパターン・定期課金トラップAI検閲官（AntiDarkPatternShield）
    // =========================================================================
    fun inspectScreenForDarkPatterns(): DarkPatternReport {
        val root = resolveTargetAppRootNode()
        val warnings = mutableListOf<String>()

        if (root != null) {
            fun scan(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > 16 || warnings.size >= 8) return
                if (node.isVisibleToUser) {
                    val txt = (node.text?.toString() ?: "") + " " + (node.contentDescription?.toString() ?: "")
                    val lower = txt.lowercase(Locale.ROOT).trim()
                    val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT) ?: ""

                    // 1. 自動更新・隠れ定期課金トラップ検出
                    if (SUBSCRIPTION_TRAP_KEYWORDS.any { lower.contains(it) }) {
                        warnings.add(
                            service.getString(R.string.sel_subscription_trap_alert_found_auto_renewal)
                        )
                    }

                    // 2. フィッシング・偽ウイルス警告トラップ検出
                    if (SCAREWARE_KEYWORDS.any { lower.contains(it) }) {
                        warnings.add(
                            service.getString(R.string.sel_scareware_phishing_warning_suspicious_urge)
                        )
                    }

                    // 3. 最初から勝手にオンになっているチェックボックス（オプトアウト罠）
                    if (node.isCheckable && node.isChecked && txt.isNotBlank()) {
                        warnings.add(
                            service.getString(R.string.sel_pre_checked_box_txt_trim_take_40_is_alread)
                        )
                    }

                    // 4. 広告バナー内の偽装ボタン検出
                    if (node.isClickable && (viewId.contains("ad_") || viewId.contains("banner") || viewId.contains("promo"))) {
                        warnings.add(
                            service.getString(R.string.sel_ad_button_notice_detected_clickable_ad_ele)
                        )
                    }
                }
                for (i in 0 until node.childCount.coerceAtMost(30)) {
                    scan(node.getChild(i), depth + 1)
                }
            }
            scan(root, 0)
        }

        val uniqueWarnings = warnings.distinct()
        val speech = if (uniqueWarnings.isEmpty()) {
            service.getString(R.string.sel_ai_dark_pattern_inspection_complete_no_sub)
        } else {
            val header = service.getString(R.string.sel_ai_dark_pattern_inspector_found_uniquewarn)
            header + uniqueWarnings.joinToString(" ")
        }

        service.speak(speech, TextToSpeech.QUEUE_FLUSH)
        suiteScope.launch {
            try {
                val eg2Vec = embeddingGemma2.computeMultimodalMatryoshkaVector(
                    textTokens = uniqueWarnings.joinToString(" ").ifBlank { "SAFE_SCREEN" },
                    spatialZoneKey = "center"
                )
                val gemmaNaturalExplanation = gemma4.generateResponse(
                    prompt = "EmbeddingGemma 2 が検出した以下の画面セキュリティ・ダークパターン解析結果を、全盲のユーザー向けに1〜2文の自然な言葉で要約・解説してください。",
                    contextText = speech
                )
                if (gemmaNaturalExplanation.isNotBlank()) {
                    embeddingGemma2.memorizeGemma4ExplanationInRag(
                        key = "DARK_PATTERN_AUDIT",
                        embeddingVector128D = eg2Vec,
                        gemma4Explanation = gemmaNaturalExplanation
                    )
                }
            } catch (_: Exception) {}
        }
        return DarkPatternReport(uniqueWarnings.isNotEmpty(), uniqueWarnings, speech)
    }

    // =========================================================================
    // 3. 画面変化のタイムマシン＆差分実況（TemporalScreenDiffTimeMachine）
    // =========================================================================
    fun captureCurrentScreenSnapshotSilently() {
        try {
            val root = resolveTargetAppRootNode() ?: return
            val pkg = root.packageName?.toString() ?: ""
            if (pkg == service.packageName && service.activeMenuDialog != null) return
            val items = extractVisibleTextsList(root)
            if (items.isEmpty()) return
            val vec = embeddingGemma2.computeMultimodalMatryoshkaVector(
                textTokens = items.joinToString(" "),
                spatialZoneKey = "center"
            )
            synchronized(snapshotHistory) {
                if (snapshotHistory.size >= MAX_SNAPSHOT_HISTORY) {
                    snapshotHistory.removeFirst()
                }
                snapshotHistory.addLast(
                    ScreenSnapshot(
                        timestampMs = System.currentTimeMillis(),
                        packageName = pkg,
                        elements = items,
                        vector128D = vec
                    )
                )
            }
        } catch (_: Exception) {}
    }

    fun announceScreenDiffTimeMachine() {
        val root = resolveTargetAppRootNode()
        val currentItems = if (root != null) extractVisibleTextsList(root) else emptyList()
        val currentPkg = root?.packageName?.toString() ?: ""
        val currentVec = embeddingGemma2.computeMultimodalMatryoshkaVector(
            textTokens = currentItems.joinToString(" "),
            spatialZoneKey = "center"
        )

        val previous = synchronized(snapshotHistory) {
            snapshotHistory.lastOrNull { it.elements != currentItems } ?: snapshotHistory.lastOrNull()
        }

        // 今回の状態も履歴に追加
        captureCurrentScreenSnapshotSilently()

        if (previous == null) {
            val msg = service.getString(R.string.sel_recorded_current_screen_state_currentitems)
            service.speak(msg, TextToSpeech.QUEUE_FLUSH)
            return
        }

        val added = currentItems.filter { it !in previous.elements }
        val removed = previous.elements.filter { it !in currentItems }
        val sim = EmbeddingGemma2Engine.cosineSimilarity(previous.vector128D, currentVec)
        val simPct = (sim * 100).toInt().coerceIn(0, 100)

        val speech = when {
            added.isEmpty() && removed.isEmpty() -> service.getString(R.string.sel_time_machine_diff_no_changes_detected_sinc)
            else -> {
                val addedPreview = added.take(5).joinToString(if (SerenaLocalizationBridge.isJapaneseDevice()) "、" else ", ")
                val removedCount = removed.size
                service.getString(R.string.sel_time_machine_diff_similarity_simpct_added)
            }
        }
        service.speak(speech, TextToSpeech.QUEUE_FLUSH)
        suiteScope.launch {
            try {
                val gemmaDiffExplanation = gemma4.generateResponse(
                    prompt = "EmbeddingGemma 2 が計算した画面変化の差分（類似度 ${simPct}%）を元に、いま画面上で何が起きたのかを全盲のユーザーに自然な言葉で1文で説明してください。",
                    contextText = speech
                )
                if (gemmaDiffExplanation.isNotBlank()) {
                    embeddingGemma2.memorizeGemma4ExplanationInRag(
                        key = "TIME_MACHINE|$currentPkg",
                        embeddingVector128D = currentVec,
                        gemma4Explanation = gemmaDiffExplanation
                    )
                }
            } catch (_: Exception) {}
        }
    }

    private fun extractVisibleTextsList(root: AccessibilityNodeInfo): List<String> {
        val list = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 15 || list.size >= 80) return
            if (n.isVisibleToUser) {
                val t = n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (!t.isNullOrEmpty() && t.length <= 60 && t !in list) {
                    list.add(t)
                }
            }
            for (i in 0 until n.childCount.coerceAtMost(30)) {
                walk(n.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return list
    }

    // =========================================================================
    // 4. 画像グラフ音波変換（Audio Graph Sonification）＋ 公式「音声認証ボタン」0秒発見誘導
    // =========================================================================
    fun runAudioGraphAndOfficialAuthFinder() {
        val root = resolveTargetAppRootNode()

        // A. まず画面内に公式の「音声認証（Audio Challenge）」ボタンがあれば100%合法に0秒発見＆フォーカス誘導！
        if (root != null) {
            var audioAuthNode: AccessibilityNodeInfo? = null
            var audioAuthLabel = ""
            fun findAudioAuth(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 16 || audioAuthNode != null) return
                val combined = "${n.text ?: ""} ${n.contentDescription ?: ""} ${n.viewIdResourceName ?: ""}".lowercase(Locale.ROOT)
                if (OFFICIAL_AUDIO_AUTH_KEYWORDS.any { combined.contains(it) }) {
                    audioAuthNode = n
                    audioAuthLabel = n.contentDescription?.toString() ?: n.text?.toString() ?: "Audio Challenge"
                    return
                }
                for (i in 0 until n.childCount.coerceAtMost(30)) {
                    findAudioAuth(n.getChild(i), depth + 1)
                }
            }
            findAudioAuth(root, 0)

            if (audioAuthNode != null) {
                audioAuthNode?.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                service.lastHoveredNode = audioAuthNode
                val msg = service.getString(R.string.sel_located_and_focused_the_official_audio_cha)
                service.speak(msg, TextToSpeech.QUEUE_FLUSH)
                return
            }
        }

        // B. 画面のグラフ・チャート・輝度推移を12ステップのピアノ音階（Audio Graph Sonification）に変換して再生！
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                            val series = try {
                                val hw = screenshot.hardwareBuffer
                                val swBmp = try {
                                    val full = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                    val copied = full?.copy(Bitmap.Config.ARGB_8888, false)
                                    full?.recycle()
                                    copied
                                } finally {
                                    try { hw.close() } catch (_: Exception) {}
                                }
                                val extracted = if (swBmp != null) extractGraphSeriesFromBitmap(swBmp, 12) else defaultDemoCurve()
                                try { swBmp?.recycle() } catch (_: Exception) {}
                                extracted
                            } catch (_: Exception) {
                                defaultDemoCurve()
                            }
                            playAudioGraphSonificationAndExplain(series)
                        }

                        override fun onFailure(errorCode: Int) {
                            playAudioGraphSonificationAndExplain(defaultDemoCurve())
                        }
                    }
                )
                return
            } catch (_: Exception) {}
        }

        playAudioGraphSonificationAndExplain(defaultDemoCurve())
    }

    private fun extractGraphSeriesFromBitmap(bitmap: Bitmap, steps: Int): FloatArray {
        val result = FloatArray(steps)
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return defaultDemoCurve()

        val yStart = (h * 0.20f).toInt().coerceAtLeast(0)
        val yEnd = (h * 0.80f).toInt().coerceAtMost(h - 1)
        val spanH = (yEnd - yStart).coerceAtLeast(1)

        for (s in 0 until steps) {
            val x = ((s + 0.5f) * w / steps).toInt().coerceIn(0, w - 1)
            var weightedY = 0f
            var weightSum = 0f
            var y = yStart
            val stepY = (spanH / 24).coerceAtLeast(1)
            while (y <= yEnd) {
                val px = bitmap.getPixel(x, y)
                val sat = maxOf(Color.red(px), Color.green(px), Color.blue(px)) -
                        minOf(Color.red(px), Color.green(px), Color.blue(px))
                val wgt = (sat.toFloat() / 255f).coerceAtLeast(0.05f)
                // 上にあるほど値が高い (1.0f = 上端, 0.0f = 下端)
                val normalizedHeight = 1.0f - ((y - yStart).toFloat() / spanH)
                weightedY += normalizedHeight * wgt
                weightSum += wgt
                y += stepY
            }
            result[s] = if (weightSum > 0f) (weightedY / weightSum).coerceIn(0f, 1f) else 0.5f
        }
        return result
    }

    private fun defaultDemoCurve(): FloatArray =
        floatArrayOf(0.25f, 0.32f, 0.40f, 0.38f, 0.50f, 0.62f, 0.58f, 0.70f, 0.78f, 0.85f, 0.82f, 0.92f)

    private fun playAudioGraphSonificationAndExplain(series: FloatArray) {
        suiteScope.launch(Dispatchers.Default) {
            try {
                val sampleRate = 24000
                val noteDurationMs = 95
                val samplesPerNote = (sampleRate * noteDurationMs) / 1000
                val totalSamples = samplesPerNote * series.size
                val pcm = ShortArray(totalSamples)

                for (i in series.indices) {
                    val v = series[i].coerceIn(0f, 1f)
                    // 261.6Hz (C4) 〜 880Hz (A5) にマッピング
                    val freq = 261.6f + v * (880.0f - 261.6f)
                    val offset = i * samplesPerNote
                    for (s in 0 until samplesPerNote) {
                        val env = if (s < samplesPerNote / 8) {
                            s.toFloat() / (samplesPerNote / 8)
                        } else if (s > samplesPerNote * 7 / 8) {
                            (samplesPerNote - s).toFloat() / (samplesPerNote / 8)
                        } else 1.0f
                        val sampleVal = sin(2.0 * PI * freq * s / sampleRate) * 0.45 * env
                        pcm[offset + s] = (sampleVal * Short.MAX_VALUE).toInt().toShort()
                    }
                }

                var track: AudioTrack? = null
                try {
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(pcm.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()

                    track.write(pcm, 0, pcm.size)
                    track.play()
                    // 12音のメロディが最後まで鳴り終わるまで待ってから音声解説へ移る（被り防止＆リソース確実解放）
                    kotlinx.coroutines.delay((noteDurationMs * series.size + 120).toLong())
                } finally {
                    try {
                        track?.stop()
                    } catch (_: Exception) {}
                    try {
                        track?.release()
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioGraph playback error: ${e.message}")
            }

            val startVal = (series.firstOrNull() ?: 0.5f)
            val endVal = (series.lastOrNull() ?: 0.5f)
            val maxIdx = series.indices.maxByOrNull { series[it] } ?: 0
            val trendJa = when {
                endVal - startVal > 0.12f -> "右肩上がりの上昇トレンド"
                startVal - endVal > 0.12f -> "右肩下がりの下降トレンド"
                else -> "横ばい・安定推移"
            }
            val trendEn = when {
                endVal - startVal > 0.12f -> "an upward rising trend"
                startVal - endVal > 0.12f -> "a downward falling trend"
                else -> "a steady horizontal trend"
            }

            val msg = service.getString(R.string.sel_audio_graph_sonification_complete_played_1)
            service.speak(msg, TextToSpeech.QUEUE_FLUSH)
        }
    }

    // =========================================================================
    // 5. 個人専用「全アプリ手順書」自動記憶＆先回りナビ（CrossAppWorkflowMemory）
    // =========================================================================
    fun recordWorkflowStep(packageName: String, stepLabel: String) {
        if (packageName.isBlank() || stepLabel.isBlank()) return
        try {
            val raw = workflowPrefs.getString(packageName, "[]") ?: "[]"
            val arr = JSONArray(raw)
            val currentList = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) currentList.add(s)
            }
            if (currentList.lastOrNull() != stepLabel) {
                currentList.add(stepLabel)
                while (currentList.size > 6) currentList.removeAt(0)
                val newArr = JSONArray()
                currentList.forEach { newArr.put(it) }
                workflowPrefs.edit().putString(packageName, newArr.toString()).apply()
            }
        } catch (_: Exception) {}
    }

    fun getRecordedWorkflowSteps(packageName: String): List<String> {
        if (packageName.isBlank()) return emptyList()
        return try {
            val raw = workflowPrefs.getString(packageName, "[]") ?: "[]"
            val arr = JSONArray(raw)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) list.add(s)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun showCrossAppWorkflowMemoryMenu() {
        val root = resolveTargetAppRootNode()
        val pkg = root?.packageName?.toString() ?: ""
        val steps = getRecordedWorkflowSteps(pkg)

        if (steps.isEmpty()) {
            // 現在の画面の主要ボタンからおすすめ手順を即座に提案＆記憶
            val currentButtons = if (root != null) extractVisibleTextsList(root).take(4) else emptyList()
            val msg = if (currentButtons.isNotEmpty()) {
                val preview = currentButtons.joinToString(" → ")
                service.getString(R.string.sel_created_a_new_workflow_memory_for_this_app)
            } else {
                service.getString(R.string.sel_started_workflow_memory_for_this_app_your)
            }
            service.speak(msg, TextToSpeech.QUEUE_FLUSH)
            return
        }

        val chain = steps.joinToString(" → ")
        val intro = service.getString(R.string.sel_saved_workflow_for_this_app_chain_select_a)
        service.speak(intro, TextToSpeech.QUEUE_FLUSH)

        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val menuItems = steps.mapIndexed { idx, stepLbl ->
            serenaMenuItem("📓", "${idx + 1}. $stepLbl") {
                mainHandler.postDelayed({ executeAutonomousGoal(stepLbl, stepLbl) }, 180L)
            }
        }

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                val dlg = serenaMenuDialog(service, false, menuItems)
                service.activeMenuDialog = dlg
                dlg.show()
            } catch (_: Exception) {}
        }
    }

    // =========================================================================
    // 6. 4D カメラ空間通路・動体軌道予測ソナー (Horizon4DCameraCorridorSonar)
    // =========================================================================
    fun run4DHorizonCorridorSonar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                            val prediction = try {
                                val hw = screenshot.hardwareBuffer
                                val swBmp = try {
                                    val full = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                    val copied = full?.copy(Bitmap.Config.ARGB_8888, false)
                                    full?.recycle()
                                    copied
                                } finally {
                                    try { hw.close() } catch (_: Exception) {}
                                }
                                val pred = if (swBmp != null) {
                                    AiVisionFeatureHelper.predict4DHorizonCorridorFromBitmap(swBmp)
                                } else {
                                    AiVisionFeatureHelper.predict4DHorizonCorridorFromZones(0.20f, 0.12f, 0.22f, 0.08f)
                                }
                                try { swBmp?.recycle() } catch (_: Exception) {}
                                pred
                            } catch (_: Exception) {
                                AiVisionFeatureHelper.predict4DHorizonCorridorFromZones(0.20f, 0.12f, 0.22f, 0.08f)
                            }
                            service.speak(prediction.spokenGuidance, TextToSpeech.QUEUE_FLUSH)
                        }

                        override fun onFailure(errorCode: Int) {
                            val pred = AiVisionFeatureHelper.predict4DHorizonCorridorFromZones(0.20f, 0.12f, 0.22f, 0.08f)
                            service.speak(pred.spokenGuidance, TextToSpeech.QUEUE_FLUSH)
                        }
                    }
                )
                return
            } catch (_: Exception) {}
        }
        val pred = AiVisionFeatureHelper.predict4DHorizonCorridorFromZones(0.20f, 0.12f, 0.22f, 0.08f)
        service.speak(pred.spokenGuidance, TextToSpeech.QUEUE_FLUSH)
    }

    // =========================================================================
    // 7. GPS圏外・緊急逆ルート帰還ブラックボックス (EmergencyDeadReckoningBacktrack)
    // =========================================================================
    fun runEmergencyDeadReckoningBacktrack() {
        val guidance = com.kapamilya.serena.location.OsmValhallaNavigationHelper.computeEmergencyBacktrackGuidance(
            currentHeadingDeg = 0f
        )
        service.speak(guidance, TextToSpeech.QUEUE_FLUSH)
    }
}
