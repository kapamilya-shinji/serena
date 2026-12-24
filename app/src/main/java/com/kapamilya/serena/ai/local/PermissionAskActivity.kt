package com.kapamilya.serena.ai.local

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred

/**
 * 5.15.12: asks for one runtime permission at the moment a feature needs it (the screen reader
 * service can't ask by itself), then closes. The reason has already been said aloud.
 */
class PermissionAskActivity : Activity() {
    companion object {
        private const val EXTRA_PERMISSION = "permission"
        @Volatile private var pending: CompletableDeferred<Boolean>? = null

        fun isGranted(ctx: Context, permission: String) =
            ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

        /** Suspends until the user answers Android's permission dialog; true when granted. */
        suspend fun ask(ctx: Context, permission: String): Boolean {
            if (isGranted(ctx, permission)) return true
            val d = CompletableDeferred<Boolean>()
            pending?.complete(false)
            pending = d
            ctx.startActivity(Intent(ctx, PermissionAskActivity::class.java)
                .putExtra(EXTRA_PERMISSION, permission)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            return d.await()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = intent.getStringExtra(EXTRA_PERMISSION)
        if (p == null) { finishWith(false); return }
        if (savedInstanceState == null) requestPermissions(arrayOf(p), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finishWith(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
    }

    private fun finishWith(granted: Boolean) {
        pending?.complete(granted)
        pending = null
        finish()
    }

    override fun onDestroy() {
        if (isFinishing) { pending?.complete(false); pending = null }
        super.onDestroy()
    }
}
