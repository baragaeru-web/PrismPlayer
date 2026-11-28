package com.prism.player.playback

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * 画面オフ中も再生を続けるための補助。
 *
 * 基本は PlaybackService(フォアグラウンドサービス + ウェイクロック)だけで止まらないが、
 * 一部メーカー(Xiaomi / OPPO / Huawei など)は省電力機能でアプリを強制終了することがある。
 * その対策として「電池の最適化」の対象外にしてもらう。
 */
object BackgroundPlayback {

    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    /** 「電池の最適化を無効にしますか?」のダイアログを出す。出せない機種では設定画面を開く */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(ctx: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(direct)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    /** アプリ情報画面(メーカー独自の「自動起動」「バックグラウンド制限」はここから辿れる) */
    fun openAppDetails(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
