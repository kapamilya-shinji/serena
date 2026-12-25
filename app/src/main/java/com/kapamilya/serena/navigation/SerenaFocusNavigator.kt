package com.kapamilya.serena.navigation

import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.kapamilya.serena.SerenaScreenReaderService
import com.kapamilya.serena.SoundAndHapticHelper

/**
 * SerenaFocusNavigator
 * Google TalkBack 100% 準拠のアクセシビリティフォーカスナビゲーション＆探索エンジン
 */
class SerenaFocusNavigator(
    private val service: SerenaScreenReaderService,
    val evaluator: AccessibilityNodeEvaluator = AccessibilityNodeEvaluator()
) {
    companion object {
        private const val TAG = "SerenaFocusNavigator"

        fun isPermissionOrSecurityPackage(pkg: String): Boolean {
            return SystemDialogHelper.isPermissionPackage(pkg)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    var lastFocusedNodeIndex: Int = -1

    fun resetIndex() {
        lastFocusedNodeIndex = -1
    }

    fun getAllRoots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()

        // 1. ロック画面中ならキーガード/Bouncerウィンドウを取得
        if (service.isKeyguardLocked()) {
            try {
                val wins = service.windows
                val keyguardWin = wins?.find { it.type == 4 /* TYPE_KEYGUARD */ || it.root?.packageName?.toString()?.contains("keyguard") == true }
                val r = keyguardWin?.root ?: service.rootInActiveWindow
                if (r != null) return listOf(r)
            } catch (_: Exception) {}
            val root = service.rootInActiveWindow
            return if (root != null) listOf(root) else emptyList()
        }

        // 2. TalkBack 17 WindowEventInterpreter & FocusProcessorForScreenStateChange 準拠：
        // 電源ボタンメニュー (Global Actions)、パスキー・生体認証プロンプト、システム権限ダイアログ、
        // クイック設定パネル・通知シェード・特殊ダイアログ（全OEM対応）を最優先・完全隔離（モーダルトラップ）！
        try {
            val evaluated = TalkBack17SystemWindowBridge.evaluateActiveSystemWindow(service)
            if (evaluated != null && (
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.POWER_MENU_GLOBAL_ACTIONS ||
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.CREDENTIAL_OR_BIOMETRIC_PROMPT ||
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.PERMISSION_OR_ALERT_DIALOG ||
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.QUICK_SETTINGS_PANEL ||
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.NOTIFICATION_SHADE ||
                        evaluated.role == TalkBack17SystemWindowBridge.SystemWindowRole.VOLUME_OR_MEDIA_DIALOG
                    )
            ) {
                val isolated = mutableListOf<AccessibilityNodeInfo>()
                val imeWin = service.windows?.find { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                imeWin?.root?.let { isolated.add(it) }
                isolated.add(evaluated.rootNode)
                return isolated
            }

            val topDialog = SystemDialogHelper.findTopDialogWindow(service)
            if (topDialog != null) {
                val dialogRoot = topDialog.second
                val isolated = mutableListOf<AccessibilityNodeInfo>()
                val imeWin = service.windows?.find { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                imeWin?.root?.let { isolated.add(it) }
                isolated.add(dialogRoot)
                return isolated
            }
        } catch (_: Exception) {}

        val activeWin = try { service.windows?.firstOrNull { it.isActive } } catch (_: Exception) { null }
        val activeIsPip = SystemDialogHelper.isPipWindow(activeWin) && !SystemDialogHelper.focusIsInWindow(service, activeWin)
        // When the small video window is the active one but the user is elsewhere, the screen behind it
        // (the biggest app window, such as the home screen) stands in for the active window.
        val activeRoot = if (!activeIsPip) service.rootInActiveWindow else try {
            service.windows
                ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !SystemDialogHelper.isPipWindow(it) }
                ?.maxByOrNull { w -> val r = android.graphics.Rect(); w.getBoundsInScreen(r); r.width().toLong() * r.height() }
                ?.root
        } catch (_: Exception) { null }
        if (activeRoot != null) {
            val activePkg = activeRoot.packageName?.toString() ?: ""
            if (SystemDialogHelper.isPurePermissionPackage(activePkg) ||
                (SystemDialogHelper.isOemSecurityPackage(activePkg) && (SystemDialogHelper.isGeneralDialog(activeRoot) || SystemDialogHelper.hasDialogIndicators(activeRoot))) ||
                SystemDialogHelper.isSpecialSystemDialogPackage(activePkg) ||
                SystemDialogHelper.isSystemUiDialog(activeRoot) ||
                SystemDialogHelper.isSettingsConfirmationDialog(activeRoot) ||
                SystemDialogHelper.isGeneralDialog(activeRoot)
            ) {
                return listOf(activeRoot)
            }
        }

        try {
            val wins = service.windows
            if (!wins.isNullOrEmpty()) {
                val activePkg = activeRoot?.packageName?.toString()?.lowercase() ?: ""
                val isSystemUiActive = activePkg.contains("systemui") || wins.any { it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused) }

                // Googleアカウント選択ポップアップ / アカウント設定 (com.google.android.gms) やダイアログウィンドウを最優先捕捉
                // 5.15.8: a picture-in-picture video window is never the "top modal"; the user reaches it by touch.
                val pipWins = wins.filter { SystemDialogHelper.isPipWindow(it) }
                val modalWins = wins.filter { w ->
                    if (pipWins.any { it.id == w.id }) return@filter false
                    val r = w.root
                    val pkg = r?.packageName?.toString()?.lowercase() ?: ""
                    val isAccountPicker = pkg.contains("com.google.android.gms") && (w.type == AccessibilityWindowInfo.TYPE_APPLICATION || w.layer > 0)
                    w.type == AccessibilityWindowInfo.TYPE_APPLICATION || isAccountPicker
                }

                // 最前面（最高レイヤー）のダイアログ／ポップアップウィンドウを特定
                val topModalWin = if (modalWins.size > 1) {
                    modalWins.maxByOrNull { it.layer }
                } else null

                // 最前面モーダルが存在する場合、背後画面を隔離してダイアログ内の要素のみを返す（フォーカス抜けを完全防止！）
                if (topModalWin != null && modalWins.size > 1) {
                    val modalRoot = topModalWin.root
                    if (modalRoot != null) {
                        val isolatedRoots = mutableListOf<AccessibilityNodeInfo>()
                        // IME（キーボード）があれば併せて保持
                        val imeWin = wins.find { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        imeWin?.root?.let { isolatedRoots.add(it) }
                        isolatedRoots.add(modalRoot)
                        return isolatedRoots
                    }
                }

                val targetWins = wins.filter { w ->
                    when (w.type) {
                        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> true
                        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> true
                        AccessibilityWindowInfo.TYPE_APPLICATION -> {
                            if (pipWins.any { it.id == w.id }) {
                                // Only stay in the small video window when focus is already there.
                                SystemDialogHelper.focusIsInWindow(service, w)
                            } else if (topModalWin != null) {
                                w.id == topModalWin.id
                            } else {
                                val r = w.root ?: return@filter false
                                val pkg = r.packageName?.toString() ?: ""
                                (activePkg.isNotEmpty() && pkg == activePkg) || w.isActive || w.isFocused
                            }
                        }
                        AccessibilityWindowInfo.TYPE_SYSTEM ->
                            if (pipWins.any { it.id == w.id }) SystemDialogHelper.focusIsInWindow(service, w)
                            else isSystemUiActive || w.isActive || w.isFocused
                        else -> false
                    }
                }.sortedBy { getWindowPriority(it) }

                for (w in targetWins) {
                    val r = w.root ?: continue
                    if (list.none { it == r || it.windowId == r.windowId }) {
                        list.add(r)
                    }
                }
            }
        } catch (_: Exception) {}

        if (list.isEmpty()) {
            if (activeRoot != null) {
                list.add(activeRoot)
            }
        }

        // 5.15.4: when the focus is in the status bar (for example on the clock, reached by touch),
        // its window takes part in swiping too, so a swipe goes on to the next status bar item
        // (notifications, silent mode, signal, battery), as with TalkBack. Before, the status bar was
        // left out and the swipe jumped to the home screen or the app behind.
        try {
            val wid = focusWindowHint
            if (wid != null && list.none { it.windowId == wid }) {
                service.windows?.firstOrNull { it.id == wid && it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
                    ?.root?.let { list.add(it) }
            }
        } catch (_: Exception) {}

        return list
    }

    /** Window of the node that has the focus when a swipe starts (set by navigateLinearFocus). */
    @Volatile private var focusWindowHint: Int? = null

    private fun getWindowPriority(w: AccessibilityWindowInfo): Int {
        // 最前面オーバーレイ（Serena UI等）
        if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
            return 0
        }
        // IME（ソフトウェアキーボード）
        if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
            return 1
        }
        // アクティブまたはフォーカスされたウィンドウ（通知シェード、システムダイアログ含む）は最優先！
        if (w.isActive || w.isFocused) {
            return 5
        }
        // レイヤー値の高いアプリケーションウィンドウ（ダイアログやシート等）
        if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
            return 10 + (100 - w.layer.coerceIn(0, 90))
        }
        // システムウィンドウ（ステータスバー・ナビゲーションバー）
        if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
            return 200
        }
        return 300
    }

    fun collectAccessibleNodes(root: AccessibilityNodeInfo? = null): List<AccessibilityNodeInfo> {
        val roots = if (root != null) listOf(root) else getAllRoots()
        val list = mutableListOf<AccessibilityNodeInfo>()
        dedup.clear(); dedupIds.clear()
        val startedAt = android.os.SystemClock.elapsedRealtime()
        // 5.15.3: while a drawer (like Gmail's navigation drawer) or a bottom sheet is open on top of the
        // screen, swiping stays inside it, as with TalkBack. Before, the swipe left the drawer and went on
        // to the mails behind it. Such panes name themselves with a pane title; full-screen panes are ignored.
        val focusInSystemWindow = focusWindowHint?.let { wid ->
            try { service.windows?.any { it.id == wid && it.type == AccessibilityWindowInfo.TYPE_SYSTEM } == true } catch (_: Exception) { false }
        } == true
        val overlayPane = if (root == null && !service.isKeyguardLocked() && !focusInSystemWindow) findOpenOverlayPane(roots) else null
        if (overlayPane != null) {
            traverseTree(overlayPane, list)
        }
        if (list.isEmpty()) {
            for (r in roots) {
                traverseTree(r, list)
            }
        }

        lastCollectMs = android.os.SystemClock.elapsedRealtime() - startedAt
        lastCollectCount = list.size
        val dm = service.resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

        // 画面上に実際に表示されている（可視領域内にある）要素のみに厳格フィルタリング！
        // （Pixel Launcher等のPagedViewで画面外にある前後のページの要素が混入してフォーカスが戻るのを完全防止）
        val visibleList = list.filter { node ->
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) return@filter false
            // 画面境界外（オフスクリーン要素）を完全排除
            if (rect.right <= 0 || rect.left >= screenW) return@filter false
            if (rect.bottom <= 0 || rect.top >= screenH) return@filter false

            // isVisibleToUser チェック: 画面矩形内に存在する場合、Composeやダイアログの false 誤判定を緩和
            val pkg = node.packageName?.toString() ?: ""
            val isDialogPkg = SystemDialogHelper.isPermissionPackage(pkg) || SystemDialogHelper.isSpecialSystemDialogPackage(pkg)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN && !isDialogPkg) {
                if (!node.isVisibleToUser && (rect.width() < 10 || rect.height() < 10)) return@filter false
            }
            true
        }

        if (service.isKeyguardLocked()) {
            // ロック画面時はPIN/パスワード入力欄を最優先(1050)、メッセージ(1040)、続けてPINキーパッド（1〜9, 削除, 0, 決定）を自然な順序に整列！通知領域は末尾へ隔離
            return visibleList.sortedByDescending { node ->
                val viewId = node.viewIdResourceName?.lowercase() ?: ""
                val className = node.className?.toString() ?: ""
                val text = node.text?.toString()?.trim() ?: ""
                val desc = node.contentDescription?.toString()?.trim() ?: ""
                fun isDigit(d: String): Boolean =
                    viewId.endsWith("key$d") || viewId.endsWith("digit$d") || desc == d || text == d ||
                    desc.startsWith(d) || text.startsWith(d) || viewId.contains("element:pin_key_$d")

                val isPinOrPass = node.isPassword || className.contains("PasswordTextView", ignoreCase = true) ||
                        viewId.contains("pinentry") || viewId.contains("passwordentry") ||
                        viewId.contains("pin_entry") || viewId.contains("password_entry") ||
                        viewId.contains("lockpassword") || viewId.contains("pin_code") ||
                        viewId.contains("element:pin") || viewId.contains("element:bouncer") ||
                        desc.contains("PIN", ignoreCase = true) || desc.contains("パスワード") ||
                        text.contains("PIN", ignoreCase = true) ||
                        (node.isEditable && (viewId.contains("pin") || viewId.contains("password") || viewId.contains("keyguard")))

                when {
                    isPinOrPass -> 1050
                    viewId.contains("message_area") || viewId.contains("bouncer_message") || viewId.contains("keyguard_message") || viewId.contains("element:bouncer_message") -> 1040
                    isDigit("1") -> 1000
                    isDigit("2") -> 990
                    isDigit("3") -> 980
                    isDigit("4") -> 970
                    isDigit("5") -> 960
                    isDigit("6") -> 950
                    isDigit("7") -> 940
                    isDigit("8") -> 930
                    isDigit("9") -> 920
                    viewId.contains("delete") || desc.contains("削除") || text.contains("削除") -> 915
                    isDigit("0") -> 910
                    viewId.contains("enter") || viewId.contains("ok") || desc.contains("決定") || text.contains("決定") || desc.contains("確定") -> 900
                    viewId.contains("emergency") || desc.contains("緊急") || text.contains("緊急") -> 880
                    node.isEditable -> 870
                    viewId.contains("lockscreen") || viewId.contains("lock_icon") || desc.contains("ロック") || text.contains("ロック") || desc.contains("解除") -> 700
                    viewId.contains("notification") || node.className?.contains("Notification", ignoreCase = true) == true -> -1000
                    else -> 0
                }
            }
        }

        // 通常画面: TalkBack標準 読書順序ソート (上から下、左から右)
        return readingOrder(visibleList.map { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) } to n })
    }

    /**
     * 5.15.30 (Shinji: on screens with many items, like YouTube, the focus got lost): the old comparator was not
     * consistent (A before B and B before C, yet C before A), so with 32 or more items Java's sort could throw or give
     * a different order each time. Now the items are sorted by their top, grouped into rows by the same test as before
     * (overlapping by 40% of the smaller height, or tops less than 30 px apart from the row's first item), and each
     * row is read left to right. Every call gives the same order.
     */
    private fun readingOrder(items: List<Pair<android.graphics.Rect, AccessibilityNodeInfo>>): List<AccessibilityNodeInfo> =
        ReadingOrder.sort(items.map { ReadingOrder.Box(it.first.left, it.first.top, it.first.right, it.first.bottom) }).map { items[it].second }
    /** The topmost visible pane with a pane title that covers part, not all, of the screen, or null. */
    private fun findOpenOverlayPane(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val dm = service.resources.displayMetrics
        val screenArea = dm.widthPixels.toLong() * dm.heightPixels.toLong()
        if (screenArea <= 0) return null
        var found: AccessibilityNodeInfo? = null
        var visited = 0
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 30 || visited > 1500) return
            visited++
            val title = n.paneTitle?.toString()?.trim()
            if (!title.isNullOrEmpty() && n.isVisibleToUser) {
                val r = android.graphics.Rect()
                n.getBoundsInScreen(r)
                val area = r.width().toLong().coerceAtLeast(0) * r.height().toLong().coerceAtLeast(0)
                if (area >= screenArea * 15 / 100 && area <= screenArea * 92 / 100) {
                    found = n // later in drawing order = on top
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, depth + 1)
            }
        }
        try {
            for (r in roots) walk(r, 0)
        } catch (_: Exception) { return null }
        return found ?: findOpenDrawer(roots, dm.widthPixels, dm.heightPixels)
    }

    /**
     * 5.15.15 (Shinji: Gmail's drawer still let the swipe out to the mails behind it): a drawer that gives
     * itself no pane title. Found as a DrawerLayout's open side panel (a child after the content, touching the
     * left or right edge, narrower than the screen), or a NavigationView that shows.
     */
    private fun findOpenDrawer(roots: List<AccessibilityNodeInfo>, screenW: Int, screenH: Int): AccessibilityNodeInfo? {
        if (screenW <= 0 || screenH <= 0) return null
        var found: AccessibilityNodeInfo? = null
        var visited = 0
        fun isSidePanel(n: AccessibilityNodeInfo): Boolean {
            if (!n.isVisibleToUser) return false
            val r = android.graphics.Rect()
            n.getBoundsInScreen(r)
            val w = r.width(); val h = r.height()
            if (w <= 0 || h <= 0) return false
            val edge = r.left <= screenW / 50 || r.right >= screenW - screenW / 50
            return edge && w >= screenW * 30 / 100 && w <= screenW * 92 / 100 && h >= screenH * 50 / 100
        }
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 30 || visited > 1500 || found != null) return
            visited++
            val cls = n.className?.toString().orEmpty()
            if (cls.endsWith("DrawerLayout") && n.childCount > 1) {
                for (i in n.childCount - 1 downTo 1) {
                    val c = n.getChild(i) ?: continue
                    if (isSidePanel(c)) { found = c; return }
                }
            }
            if (cls.endsWith("NavigationView") && isSidePanel(n)) { found = n; return }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, depth + 1)
            }
        }
        try {
            for (r in roots) walk(r, 0)
        } catch (_: Exception) { return null }
        return found
    }

    /** Adds only the controls inside [node] (buttons, check boxes, switches), not its plain texts. */
    private fun traverseControlsOnly(node: AccessibilityNodeInfo, list: MutableList<AccessibilityNodeInfo>) {
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (child.isClickable || child.isCheckable || child.isLongClickable || evaluator.isSelfContainedControl(child)) {
                traverseTree(child, list)
            } else if (child.childCount > 0) {
                traverseControlsOnly(child, list)
            }
        }
    }

    // 5.15.30: the duplicate check was a scan of the whole list for every item (slow with hundreds of items). Now an
    // index by window and bounds, plus unique ids; isSameNode still decides within the same window and bounds.
    private val dedup = HashMap<String, MutableList<AccessibilityNodeInfo>>()
    private val dedupIds = HashSet<String>()
    @Volatile var lastCollectMs = 0L; private set
    @Volatile var lastCollectCount = 0; private set

    private fun isNew(node: AccessibilityNodeInfo): Boolean {
        val uid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) node.uniqueId else null
        if (!uid.isNullOrEmpty() && uid in dedupIds) return false
        val r = android.graphics.Rect(); node.getBoundsInScreen(r)
        val key = "${node.windowId}|${r.left},${r.top},${r.right},${r.bottom}"
        val bucket = dedup.getOrPut(key) { mutableListOf() }
        if (bucket.any { it == node || evaluator.isSameNode(it, node) }) return false
        bucket.add(node)
        if (!uid.isNullOrEmpty()) dedupIds.add(uid)
        return true
    }

    private fun traverseTree(node: AccessibilityNodeInfo, list: MutableList<AccessibilityNodeInfo>) {
        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        val className = node.className?.toString() ?: ""

        val isDialogContainer = evaluator.isDialogStructuralContainer(node) ||
                (node.childCount > 0 && className.contains("ScrollView", ignoreCase = true))

        if (isDialogContainer) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                traverseTree(child, list)
            }
            return
        }

        val isPinOrPassField = node.isPassword || className.contains("PasswordTextView", ignoreCase = true) ||
                               viewId.contains("pinentry") || viewId.contains("passwordentry") ||
                               viewId.contains("pin_entry") || viewId.contains("password_entry") ||
                               viewId.contains("lockpassword") || viewId.contains("pin_view") ||
                               viewId.contains("pin_code") || viewId.contains("element:pin") ||
                               node.contentDescription?.contains("PIN", ignoreCase = true) == true

        val isPinKeyNode = isPinOrPassField ||
                           viewId.contains("systemui:id/key") || 
                           viewId.contains("systemui:id/delete_button") ||
                           viewId.contains("systemui:id/emergency_call_button") ||
                           viewId.contains("element:pin_key") ||
                           viewId.contains("pin_pad") ||
                           viewId.contains("numpad")

        // 0. 自己充足コントロール（自身がクリック可能でラベルを持つアカウントボタン、各種アクション、スライダー、プログレスバー等）なら子要素に潜らず即時登録！
        if (evaluator.isSelfContainedControl(node)) {
            if (isNew(node)) {
                list.add(node)
            }
            return
        }

        val isTarget = evaluator.isFocusableTarget(node)

        // 1. 子要素を持たない末端ノード（単一ボタン、テキストラベル、PINキー、入力欄等）なら直接登録して終了
        if (node.childCount == 0) {
            if (isTarget) {
                if (isNew(node)) {
                    list.add(node)
                }
            }
            return
        }

        // 1.5 (5.15.3) 一覧の行（メールの一覧など）で、行そのものに説明がある場合：行を1つのフォーカス対象にし、
        // 行の中のボタン（スターなど）だけを別に登録する。以前は行の中の文字をばらばらに読み、行の説明
        // （Gmail の「未読」など）を一度も読まなかった。
        // 5.15.15 (Shinji: Gmail still skipped "未読", and Claude Duet's task list never said "未読の返信があります"):
        // a row counts whether or not it says it's in a list, and also when only an icon inside it carries a label.
        if (node.isClickable &&
            (!node.contentDescription.isNullOrBlank() ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !node.stateDescription.isNullOrBlank()) ||
                evaluator.iconLabelsInRow(node).isNotEmpty()) &&
            evaluator.hasInteractiveChild(node)
        ) {
            if (isNew(node)) {
                list.add(node)
            }
            traverseControlsOnly(node, list)
            return
        }

        // 2. Jetpack Compose等のクリック可能ボタンで、配下に別のボタンを含まない単一操作要素の場合：
        // 子要素をバラバラに登録せず、ボタン全体を1つのフォーカス対象として登録！（深層テキスト抽出により完全なラベルを読み上げ）
        if (node.isClickable && !evaluator.hasInteractiveChild(node)) {
            if (isNew(node)) {
                list.add(node)
            }
            return
        }

        // 3. 複数要素を含むコンテナ等の場合、全子要素を再帰探索！
        var addedAnyChild = false
        val initialSize = list.size
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            traverseTree(child, list)
        }
        if (list.size > initialSize) {
            addedAnyChild = true
        }

        // 4. 子要素から1つもターゲットが取れなかったが、このノード自体がターゲット（クリック可能行など）ならフォールバック登録
        if (!addedAnyChild && isTarget) {
            if (isNew(node)) {
                list.add(node)
            }
        }
    }

    fun findCurrentNodeIndex(nodes: List<AccessibilityNodeInfo>, currentFocus: AccessibilityNodeInfo?): Int {
        if (currentFocus == null || nodes.isEmpty()) return -1

        val directIndex = nodes.indexOfFirst { evaluator.isSameNode(it, currentFocus) }
        if (directIndex >= 0) return directIndex

        var parent = currentFocus.parent
        while (parent != null) {
            val parentIndex = nodes.indexOfFirst { evaluator.isSameNode(it, parent) }
            if (parentIndex >= 0) return parentIndex
            parent = parent.parent
        }

        val focusRect = Rect()
        currentFocus.getBoundsInScreen(focusRect)
        val focusCenterX = focusRect.centerX()
        val focusCenterY = focusRect.centerY()

        var minDistance = Double.MAX_VALUE
        var bestIndex = -1

        for (i in nodes.indices) {
            val n = nodes[i]
            val r = Rect()
            n.getBoundsInScreen(r)
            val dx = (r.centerX() - focusCenterX).toDouble()
            val dy = (r.centerY() - focusCenterY).toDouble()
            val dist = Math.sqrt(dx * dx + dy * dy)
            if (dist < minDistance) {
                minDistance = dist
                bestIndex = i
            }
        }

        return bestIndex
    }

    fun syncTouchExplorationIndex(targetNode: AccessibilityNodeInfo) {
        val nodes = collectAccessibleNodes()
        val idx = findCurrentNodeIndex(nodes, targetNode)
        if (idx >= 0) {
            lastFocusedNodeIndex = idx
        }
    }

    private fun isHotseatNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        var p: AccessibilityNodeInfo? = node
        var depth = 0
        while (p != null && depth < 6) {
            val viewId = p.viewIdResourceName?.lowercase() ?: ""
            val cls = p.className?.toString()?.lowercase() ?: ""
            if (viewId.contains("hotseat") || cls.contains("hotseat") || viewId.contains("search_container_hotseat") || viewId.contains("qsb") || viewId.contains("dock")) {
                return true
            }
            p = p.parent
            depth++
        }
        return false
    }

    private fun isWorkspaceNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val pkg = node.packageName?.toString()?.lowercase() ?: ""
        if (!pkg.contains("launcher")) return false
        return !isHotseatNode(node)
    }

    // 5.15.39: one page per flick: a second page turn within 1.2 s is refused.
    @Volatile private var lastPageTurnAtMs = 0L
    private fun pageTurnAllowed(): Boolean {
        val n = System.currentTimeMillis()
        if (n - lastPageTurnAtMs < 1200L) { noteHomePaging("second page turn refused"); return false }
        lastPageTurnAtMs = n
        return true
    }
    @Volatile private var lastPagingRecordMs = 0L
    private fun noteHomePaging(what: String) {
        val n = System.currentTimeMillis()
        if (n - lastPagingRecordMs < 3000L) return
        lastPagingRecordMs = n
        try { com.kapamilya.serena.speech.SerenaDiagnostics.record(service, "Paging", null, what) } catch (_: Throwable) {}
    }

    /** The app icon on this home page that comes right after (or before) [cur] by position, or null. */
    private fun nearestWorkspaceIcon(nodes: List<AccessibilityNodeInfo>, cur: AccessibilityNodeInfo, forward: Boolean): AccessibilityNodeInfo? {
        val c = android.graphics.Rect().also { cur.getBoundsInScreen(it) }
        val half = maxOf(c.height() / 2, 10)
        val cand = nodes.filter { n -> isWorkspaceNode(n) && !evaluator.isSameNode(n, cur) && !isWithin(cur, n) && !isWithin(n, cur) }
            .map { n -> n to android.graphics.Rect().also { n.getBoundsInScreen(it) } }
            .filter { (_, r) ->
                val sameRow = kotlin.math.abs(r.centerY() - c.centerY()) < half
                if (forward) (sameRow && r.centerX() > c.centerX()) || r.centerY() >= c.centerY() + half
                else (sameRow && r.centerX() < c.centerX()) || r.centerY() <= c.centerY() - half
            }
        val rowKey = { r: android.graphics.Rect -> r.centerY() / maxOf(half, 1) }
        return if (forward) cand.minWithOrNull(compareBy({ rowKey(it.second) }, { it.second.centerX() }))?.first
        else cand.maxWithOrNull(compareBy({ rowKey(it.second) }, { it.second.centerX() }))?.first
    }

    /** 5.15.22: when the last flick was made, to tell whether a touch came after it. */
    var lastFlickAtMs = 0L
        private set

    fun navigateLinearFocus(forward: Boolean) {
        // 5.15.22 (Shinji: the place he touched and the place a flick went on from didn't match): when a finger
        // touched an item after the last flick, go on from that item, even if the focus didn't stick to it.
        val focused = service.getAccessibilityFocusedNode()
        val touched = service.lastHoveredNode?.takeIf { service.lastHoverAtMs > lastFlickAtMs && try { it.refresh() } catch (_: Exception) { false } }
        lastFlickAtMs = System.currentTimeMillis()
        val currentFocus = if (touched != null && (focused == null || !isWithin(focused, touched))) touched else focused
        focusWindowHint = currentFocus?.windowId?.takeIf { it != -1 }
        val nodes = try { collectAccessibleNodes() } finally { focusWindowHint = null }

        Log.i(TAG, "navigateLinearFocus: forward=$forward, totalNodes=${nodes.size}")
        if (nodes.isEmpty()) {
            service.soundHelper?.playLastItemEdgeSound()
            return
        }

        // 5.15.26 (Shinji: in Settings the focus jumped back to the top while moving on): when the focus was
        // lost (the row was rebuilt as the list moved), go on from the row that had it, found by its words.
        val lostAt = if (currentFocus == null) service.lastFocusIndexIn(nodes) else -1
        val currentIndex = if (currentFocus != null) {
            findCurrentNodeIndex(nodes, currentFocus)
        } else if (lostAt >= 0) {
            lostAt
        } else if (lastFocusedNodeIndex in nodes.indices) {
            lastFocusedNodeIndex
        } else {
            -1
        }

        val targetIndex = if (forward) {
            if (currentIndex < 0) 0 else currentIndex + 1
        } else {
            if (currentIndex < 0) nodes.size - 1 else currentIndex - 1
        }

        // 5.15.22 (Shinji: in Gmail's Drafts or All mail, with more mails than fit, moving on didn't scroll): when
        // the next item is outside the list the focus is in (the compose button or the tabs below it), and that
        // list can still scroll that way, scroll the list and go to its next row. At the list's real end, focus
        // moves on to the button as before. Not on the home screen, which has its own page turning below.
        if (currentFocus != null && !isWorkspaceNode(currentFocus) && !isHotseatNode(currentFocus)) {
            val list = scrollableListOf(currentFocus, forward)
            val target = if (forward) nodes.getOrNull(currentIndex + 1) else nodes.getOrNull(currentIndex - 1)
            if (list != null && (target == null || !isInside(target, list))) {
                if (scrollListAndMoveOn(list, currentFocus, forward)) return
            }
        }

        // ホーム画面のページ境界判定: ワークスペースの末尾アイコン（YouTube等）から右フリックした際、ドック（電話）に行かずに次ページへ進む！
        val isCurrentInWorkspace = currentFocus != null && isWorkspaceNode(currentFocus)
        val isTargetInHotseat = targetIndex in nodes.indices && isHotseatNode(nodes[targetIndex])

        // 5.15.39 (Shinji: on the home screen's 2nd page, a right flick on Teams turned to page 3, though more apps
        // followed it up to YouTube Studio): before turning the page, look on this page for an app icon that comes
        // after the current one by position (a lower row, or further right in the same row). If there is one, go
        // there; the page turns only after the last app on the page. The same going back.
        // On a home page, moving from app to app always goes by position, so the order can't skip or loop.
        if (isCurrentInWorkspace && currentFocus != null) {
            val next = nearestWorkspaceIcon(nodes, currentFocus, forward)
            if (next != null) {
                if (forward && (targetIndex >= nodes.size || isTargetInHotseat)) noteHomePaging("stayed on the page: an app after it, though the list said the page ended (${nodes.size} items)")
                lastFocusedNodeIndex = findCurrentNodeIndex(nodes, next).coerceAtLeast(0)
                currentFocus.performAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
                setFocusAndShowOnScreen(next, showOnScreen = false)
                return
            }
        }

        if (forward && (targetIndex >= nodes.size || (isCurrentInWorkspace && isTargetInHotseat))) {
            if (!pageTurnAllowed()) return
            noteHomePaging("turning forward from item ${currentIndex + 1} of ${nodes.size} (${if (targetIndex >= nodes.size) "last item" else "next is the dock"})")
            val horiz = findHorizontalScrollableNode(forward = true)
            val vert = findScrollableNode(forward = true)
            if (horiz == null && vert == null) {
                // スクロール可能な要素が存在しない（画面末尾）: 端音を鳴らして最後の要素にとどまる！
                service.soundHelper?.playLastItemEdgeSound()
                return
            }

            val isHorizontal = horiz != null && (isCurrentInWorkspace || vert == null)
            val oldFocus = currentFocus
            service.scrollPageForward { success ->
                if (success) {
                    val newNodes = collectAccessibleNodes()
                    if (newNodes.isNotEmpty()) {
                        // 次のページ: 新しいページの最初のワークスペース項目または新規要素へ！
                        val targetNode = service.findBestVisibleNodeAfterScroll(newNodes, forward = true, horizontal = isHorizontal)
                            ?: newNodes.firstOrNull { n -> isWorkspaceNode(n) && (oldFocus == null || !evaluator.isSameNode(n, oldFocus)) }
                            ?: newNodes.firstOrNull { n -> isWorkspaceNode(n) }
                            ?: newNodes.firstOrNull { n -> oldFocus == null || !evaluator.isSameNode(n, oldFocus) }
                            ?: newNodes[0]
                        lastFocusedNodeIndex = findCurrentNodeIndex(newNodes, targetNode).coerceAtLeast(0)
                        setFocusAndShowOnScreen(targetNode)
                        service.announceNode(targetNode, android.speech.tts.TextToSpeech.QUEUE_ADD)
                    }
                } else {
                    service.soundHelper?.playLastItemEdgeSound()
                }
            }
            return
        } else if (!forward && targetIndex < 0) {
            if (!pageTurnAllowed()) return
            noteHomePaging("turning back from the first of ${nodes.size} items")
            val horiz = findHorizontalScrollableNode(forward = false)
            val vert = findScrollableNode(forward = false)
            if (horiz == null && vert == null) {
                // スクロール可能な要素が存在しない（画面先頭）: 端音を鳴らして先頭要素にとどまる！
                service.soundHelper?.playFirstItemEdgeSound()
                return
            }

            val isHorizontal = horiz != null && (isCurrentInWorkspace || vert == null)
            val oldFocus = currentFocus
            service.scrollPageBackward { success ->
                if (success) {
                    val newNodes = collectAccessibleNodes()
                    if (newNodes.isNotEmpty()) {
                        // 前のページ: 前のページの最後のワークスペース項目または新規要素へ！
                        val targetNode = service.findBestVisibleNodeAfterScroll(newNodes, forward = false, horizontal = isHorizontal)
                            ?: newNodes.lastOrNull { n -> isWorkspaceNode(n) && (oldFocus == null || !evaluator.isSameNode(n, oldFocus)) }
                            ?: newNodes.lastOrNull { n -> isWorkspaceNode(n) }
                            ?: newNodes.lastOrNull { n -> oldFocus == null || !evaluator.isSameNode(n, oldFocus) }
                            ?: newNodes[newNodes.size - 1]
                        lastFocusedNodeIndex = findCurrentNodeIndex(newNodes, targetNode).coerceAtLeast(0)
                        setFocusAndShowOnScreen(targetNode)
                        service.announceNode(targetNode, android.speech.tts.TextToSpeech.QUEUE_ADD)
                    }
                } else {
                    service.soundHelper?.playFirstItemEdgeSound()
                }
            }
            return
        }

        val safeTargetIndex = targetIndex.coerceIn(0, nodes.size - 1)
        val targetNode = nodes[safeTargetIndex]

        lastFocusedNodeIndex = safeTargetIndex
        Log.i(TAG, "navigateLinearFocus: moving to index $safeTargetIndex / ${nodes.size - 1} (${evaluator.getNodeText(targetNode)})")

        currentFocus?.performAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
        setFocusAndShowOnScreen(targetNode)

        if (safeTargetIndex == 0) {
            service.soundHelper?.playFirstItemEdgeSound()
        } else if (safeTargetIndex == nodes.size - 1) {
            service.soundHelper?.playLastItemEdgeSound()
        } else {
            val bounds = Rect()
            targetNode.getBoundsInScreen(bounds)
            val displayMetrics = service.resources.displayMetrics
            service.soundHelper?.playSpatialNodeSound(bounds, displayMetrics.widthPixels, displayMetrics.heightPixels)
        }

        val className = targetNode.className?.toString() ?: ""
        val texture = when {
            targetNode.isClickable || className.contains("Button") -> SoundAndHapticHelper.HapticTexture.BUTTON
            className.contains("ImageView") || className.contains("Image") -> SoundAndHapticHelper.HapticTexture.IMAGE
            className.contains("SeekBar") || className.contains("Slider") || className.contains("ProgressBar") -> SoundAndHapticHelper.HapticTexture.SLIDER
            targetNode.isEditable || className.contains("EditText") -> SoundAndHapticHelper.HapticTexture.EDIT_TEXT
            else -> SoundAndHapticHelper.HapticTexture.DEFAULT
        }
        service.soundHelper?.playHapticTexture(texture)

        service.announceNode(targetNode)
    }

    /** True when [a] is [b] or inside it, or [b] is inside [a] (a row and the text in it). */
    private fun isWithin(a: AccessibilityNodeInfo, b: AccessibilityNodeInfo): Boolean = isInside(a, b) || isInside(b, a)

    /** 5.15.22: the vertical list around [node] that can still scroll [forward], or null. */
    private fun scrollableListOf(node: AccessibilityNodeInfo, forward: Boolean): AccessibilityNodeInfo? {
        val std = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val alt = if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
        var p = node.parent
        var depth = 0
        while (p != null && depth < 12) {
            if (canScrollHorizontal(p, forward) && !p.actionList.any { it.id == alt }) return null
            if (p.isScrollable && p.actionList.any { it.id == std || it.id == alt }) return p
            p = p.parent; depth++
        }
        return null
    }

    private fun isInside(node: AccessibilityNodeInfo, container: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = node
        var depth = 0
        while (p != null && depth < 15) {
            if (evaluator.isSameNode(p, container)) return true
            p = p.parent; depth++
        }
        return false
    }

    /** Scrolls [list] one page and focuses the row after (or before) [from]. False when it couldn't scroll. */
    private fun scrollListAndMoveOn(list: AccessibilityNodeInfo, from: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val fromText = evaluator.getNodeText(from)
        val before = collectAccessibleNodes().filter { isInside(it, list) }.map { evaluator.getNodeText(it) }.toSet()
        val std = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val alt = if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
        val scrolled = try { list.performAction(std) || list.performAction(alt) } catch (_: Exception) { false }
        if (!scrolled) return false
        service.soundHelper?.playScroll()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                list.refresh()
                val rows = collectAccessibleNodes().filter { isInside(it, list) }
                if (rows.isEmpty()) return@postDelayed
                val texts = rows.map { evaluator.getNodeText(it) }
                val at = texts.indexOf(fromText)
                val target = when {
                    at >= 0 && forward -> rows.getOrNull(at + 1)
                    at >= 0 && !forward -> rows.getOrNull(at - 1)
                    else -> null
                } ?: (if (forward) rows.firstOrNull { evaluator.getNodeText(it) !in before } ?: rows.first()
                      else rows.lastOrNull { evaluator.getNodeText(it) !in before } ?: rows.last())
                val all = collectAccessibleNodes()
                lastFocusedNodeIndex = findCurrentNodeIndex(all, target).coerceAtLeast(0)
                setFocusAndShowOnScreen(target, showOnScreen = false)
                service.announceNode(target)
            } catch (e: Exception) {
                Log.w(TAG, "focus after list scroll failed: ${e.message}")
            }
        }, 450)
        return true
    }

    fun setFocusAndShowOnScreen(targetNode: AccessibilityNodeInfo, showOnScreen: Boolean = true) {
        // 5.15.38: remember which path moved the focus (the method that called this), for the bug report.
        try { service.lastSerenaFocusCaller = Throwable().stackTrace.getOrNull(1)?.let { "${it.methodName}:${it.lineNumber}" } ?: "?" } catch (_: Throwable) {}
        if (showOnScreen) try {
            // 親ノードを遡ってSHOW_ON_SCREENを連打すると、画面外のタブバーやルート全体がスクロールして誤作動するため、
            // targetNode自身にのみSHOW_ON_SCREENを実行する！
            targetNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        } catch (_: Exception) {}

        val focused = targetNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        if (!focused) {
            var handled = false
            for (i in 0 until targetNode.childCount) {
                val c = targetNode.getChild(i) ?: continue
                if (c.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
                    handled = true
                    syncTouchExplorationIndex(c)
                    break
                }
            }
            if (!handled) {
                var p = targetNode.parent
                while (p != null) {
                    if (p.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
                        syncTouchExplorationIndex(p)
                        break
                    }
                    p = p.parent
                }
            }
        } else {
            syncTouchExplorationIndex(targetNode)
        }
    }

    fun findScrollableNode(forward: Boolean): AccessibilityNodeInfo? {
        val focusNode = service.getAccessibilityFocusedNode() ?: service.rootInActiveWindow ?: return null
        var current: AccessibilityNodeInfo? = focusNode
        while (current != null) {
            if (canScroll(current, forward)) return current
            current = current.parent
        }
        val roots = getAllRoots()
        for (r in roots) {
            val res = findFirstScrollableChild(r, forward)
            if (res != null) return res
        }
        return null
    }

    fun findHorizontalScrollableNode(forward: Boolean): AccessibilityNodeInfo? {
        // 1. フォーカスノードの祖先階層探索 (現在操作中のアプリ・コンテナを最優先！)
        val focusNode = service.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            ?: service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: service.getAccessibilityFocusedNode()
        var current: AccessibilityNodeInfo? = focusNode
        while (current != null) {
            if (canScrollHorizontal(current, forward)) return current
            current = current.parent
        }

        // 2. アクティブウィンドウの直接探索 (Pixel Launcher / アプリ等)
        val activeRoot = service.rootInActiveWindow
        if (activeRoot != null) {
            val pkg = activeRoot.packageName?.toString() ?: ""
            if (pkg.contains("launcher")) {
                val wsById = activeRoot.findAccessibilityNodeInfosByViewId("$pkg:id/workspace")
                if (wsById.isNotEmpty()) return wsById[0]
                val genericWs = activeRoot.findAccessibilityNodeInfosByViewId("com.google.android.apps.nexuslauncher:id/workspace")
                if (genericWs.isNotEmpty()) return genericWs[0]
                val launcher3Ws = activeRoot.findAccessibilityNodeInfosByViewId("com.android.launcher3:id/workspace")
                if (launcher3Ws.isNotEmpty()) return launcher3Ws[0]
            }
            val directNode = findFirstHorizontalScrollableChild(activeRoot, forward)
            if (directNode != null) return directNode
            if (canScrollHorizontal(activeRoot, forward)) return activeRoot
        }

        // 3. 全ウィンドウツリー探索
        val roots = getAllRoots()
        for (root in roots) {
            val directNode = findFirstHorizontalScrollableChild(root, forward)
            if (directNode != null) return directNode
            if (canScrollHorizontal(root, forward)) return root
        }

        return null
    }

    fun canScrollHorizontal(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val pageAction = if (forward) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id
        }
        val scrollAction = if (forward) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id else -1
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id else -1
        }
        if (node.actionList.any { it.id == pageAction || (scrollAction != -1 && it.id == scrollAction) }) return true

        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        val className = node.className?.toString()?.lowercase() ?: ""
        if (viewId.contains("workspace") || className.contains("workspace") || className.contains("pagedview") || className.contains("viewpager") || className.contains("horizontal") || className.contains("tabrow")) return true

        return false
    }

    fun performHorizontalScroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        // Pixel Launcher / ViewPager / Android View システムにおける水平スクロール:
        // forward=true (次ページ/右のコンテンツへ): ACTION_PAGE_RIGHT または ACTION_SCROLL_RIGHT
        // forward=false (前ページ/左のコンテンツへ): ACTION_PAGE_LEFT または ACTION_SCROLL_LEFT
        val pageAction = if (forward) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id
        }
        val fallbackPageAction = if (forward) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id
        }
        val scrollAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
        } else -1

        // 1. 水平専用アクションを最優先実行
        if (node.actionList.any { it.id == pageAction } && node.performAction(pageAction)) return true
        if (scrollAction != -1 && node.actionList.any { it.id == scrollAction } && node.performAction(scrollAction)) return true
        if (node.actionList.any { it.id == fallbackPageAction } && node.performAction(fallbackPageAction)) return true

        if (node.performAction(pageAction)) return true
        if (scrollAction != -1 && node.performAction(scrollAction)) return true
        if (node.performAction(fallbackPageAction)) return true

        // 2. 水平スクロール可能なコンテナに限定した標準スクロール
        val isHorizontalContainer = canScrollHorizontal(node, forward)
        val stdScroll = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (isHorizontalContainer && node.actionList.any { it.id == stdScroll }) {
            if (node.performAction(stdScroll)) return true
        }

        // 3. 親ノード探索（水平コンテナのみ）
        var parent = node.parent
        while (parent != null) {
            if (canScrollHorizontal(parent, forward)) {
                if (parent.performAction(pageAction) || (scrollAction != -1 && parent.performAction(scrollAction)) || parent.performAction(fallbackPageAction) || parent.performAction(stdScroll)) {
                    return true
                }
            }
            parent = parent.parent
        }

        return false
    }

    private fun findFirstHorizontalScrollableChild(node: AccessibilityNodeInfo, forward: Boolean): AccessibilityNodeInfo? {
        if (canScrollHorizontal(node, forward)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val res = findFirstHorizontalScrollableChild(child, forward)
            if (res != null) return res
        }
        return null
    }

    private fun canScroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val actionId = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val altActionId = if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
        val pageActionId = if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id
        if (node.actionList.any { it.id == actionId || it.id == altActionId || it.id == pageActionId }) return true

        if (node.isScrollable) return true
        val className = node.className?.toString()?.lowercase() ?: ""
        return className.contains("scroll") || className.contains("recycler") || className.contains("list") || className.contains("grid") || className.contains("web")
    }

    fun performScroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val altAction = if (forward) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
        }
        val standardAction = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val pageAction = if (forward) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id
        }

        if (node.actionList.any { it.id == altAction } && node.performAction(altAction)) return true
        if (node.actionList.any { it.id == standardAction } && node.performAction(standardAction)) return true
        if (node.actionList.any { it.id == pageAction } && node.performAction(pageAction)) return true
        if (node.performAction(standardAction)) return true
        if (node.performAction(altAction)) return true

        // 親ノードへのフォールバック
        var parent = node.parent
        while (parent != null) {
            if (parent.performAction(altAction) || parent.performAction(standardAction) || parent.performAction(pageAction)) {
                return true
            }
            parent = parent.parent
        }

        // ルートノードへのフォールバック
        val root = service.rootInActiveWindow
        if (root != null && (root.performAction(altAction) || root.performAction(standardAction) || root.performAction(pageAction))) {
            return true
        }

        return false
    }

    private fun findFirstScrollableChild(node: AccessibilityNodeInfo, forward: Boolean): AccessibilityNodeInfo? {
        if (canScroll(node, forward)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val res = findFirstScrollableChild(child, forward)
            if (res != null) return res
        }
        return null
    }
}
