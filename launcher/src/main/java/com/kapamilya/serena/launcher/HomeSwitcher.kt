package com.kapamilya.serena.launcher

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build

/**
 * Becoming the phone's home screen, and going back.
 *
 * The part of the app that can act as a home screen (.HomeAlias) is switched off until the user asks
 * for it. Switching it off again is therefore a sure way back: Android can no longer choose it.
 */
object HomeSwitcher {
    private const val ALIAS = "com.kapamilya.serena.launcher.HomeAlias"
    private const val SETTINGS_PACKAGE = "com.android.settings" // has only an empty stand-in home

    data class ReturnResult(val homeName: String, val androidMayAsk: Boolean)

    private fun alias(context: Context) = ComponentName(context.packageName, ALIAS)

    fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_HOME)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isEnabled(context: Context): Boolean = quietly {
        context.packageManager.getComponentEnabledSetting(alias(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } ?: false

    fun isDefault(context: Context): Boolean {
        if (!isEnabled(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val held = quietly { context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) }
            if (held != null) return held // Android's own answer; the next check is for older versions.
        }
        return currentHomePackage(context) == context.packageName
    }

    fun currentHomePackage(context: Context): String? = quietly {
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
    }

    fun otherHomes(context: Context): List<ResolveInfo> = quietly {
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        ).filter {
            val pkg = it.activityInfo?.packageName
            pkg != null && pkg != context.packageName && pkg != SETTINGS_PACKAGE && it.priority >= 0
        }
    } ?: emptyList()

    /** The home app a "back to the original home" would lead to, or null when there is none. */
    fun returnTarget(context: Context): ResolveInfo? {
        val others = otherHomes(context)
        val original = Prefs(context).originalHome
        return others.firstOrNull { it.activityInfo.packageName == original }
            ?: others.firstOrNull { isSystem(it) }
            ?: others.firstOrNull()
    }

    fun nameOf(context: Context, home: ResolveInfo): String =
        quietly { home.activityInfo.applicationInfo.loadLabel(context.packageManager).toString() }
            ?.takeIf { it.isNotBlank() } ?: home.activityInfo.packageName

    fun currentHomeName(context: Context): String? {
        val pkg = currentHomePackage(context) ?: return null
        return otherHomes(context).firstOrNull { it.activityInfo.packageName == pkg }?.let { nameOf(context, it) }
    }

    fun rememberOriginal(context: Context) {
        val now = currentHomePackage(context) ?: return
        if (otherHomes(context).any { it.activityInfo.packageName == now }) Prefs(context).originalHome = now
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            alias(context),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    /**
     * Hands the phone back to the original home and opens it.
     * Returns null, and changes nothing, when no other home screen exists on this phone.
     */
    fun giveBack(context: Context): ReturnResult? {
        val target = returnTarget(context) ?: return null
        val result = ReturnResult(nameOf(context, target), otherHomes(context).size > 1)
        setEnabled(context, false)
        quietly {
            context.startActivity(
                homeIntent().setComponent(ComponentName(target.activityInfo.packageName, target.activityInfo.name))
            )
        } ?: quietly { context.startActivity(homeIntent()) }
        return result
    }

    private fun isSystem(info: ResolveInfo): Boolean =
        ((info.activityInfo.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
}
