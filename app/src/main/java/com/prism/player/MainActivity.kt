package com.prism.player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.prism.player.playback.PlayerViewModel
import com.prism.player.ui.AppSettings
import com.prism.player.ui.PermissionState
import com.prism.player.ui.PrismApp
import com.prism.player.ui.PrismTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: PlayerViewModel by viewModels()
    private lateinit var settings: AppSettings

    private val perms = mutableStateOf(PermissionState())

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPerms()
        lifecycleScope.launch { vm.library.refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = AppSettings(this)
        refreshPerms()

        val needed = buildList {
            if (!perms.value.audio) add(audioPermission())
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray())
        else lifecycleScope.launch { vm.library.refresh() }

        handleIntent(intent)

        setContent {
            PrismTheme {
                PrismApp(
                    vm = vm,
                    settings = settings,
                    perms = perms.value,
                    requestAudio = { permLauncher.launch(arrayOf(audioPermission())) },
                    requestMic = { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
                    requestAllFiles = ::requestAllFilesAccess,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 設定画面で「全ファイルアクセス」などを許可して戻ってきた場合に反映
        val before = perms.value
        refreshPerms()
        if (before != perms.value) lifecycleScope.launch { vm.library.refresh() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** ファイルマネージャー等から「このアプリで開く」 */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        vm.playUris(listOf(uri))
    }

    private fun audioPermission() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun refreshPerms() {
        perms.value = PermissionState(
            audio = granted(audioPermission()),
            mic = granted(Manifest.permission.RECORD_AUDIO),
            allFiles = vm.browser.hasAllFilesAccess(),
        )
    }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:$packageName"))
            runCatching { startActivity(intent) }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            permLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
        }
    }
}
