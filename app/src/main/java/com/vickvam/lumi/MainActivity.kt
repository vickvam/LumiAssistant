package com.vickvam.lumi

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import com.vickvam.lumi.ui.AuroraBackground
import com.vickvam.lumi.ui.ChatScreen
import com.vickvam.lumi.ui.HomeScreen
import com.vickvam.lumi.ui.LumiTheme
import com.vickvam.lumi.ui.MainViewModel
import com.vickvam.lumi.ui.NewChatScreen
import com.vickvam.lumi.ui.ProvidersScreen
import com.vickvam.lumi.ui.SettingsScreen
import com.vickvam.lumi.ui.SkillsScreen

sealed class Screen {
    data object Home : Screen()
    data object NewChat : Screen()
    data class Chat(val id: String) : Screen()
    data object Providers : Screen()
    data object Skills : Screen()
    data object Settings : Screen()
}

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private fun handleIntent(i: android.content.Intent?) {
        i?.getStringExtra("conv")?.let { vm.openRequest.value = it }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        (application as LumiApp).runs.inForeground = true
    }

    override fun onStop() {
        (application as LumiApp).runs.inForeground = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleIntent(intent)
        setContent {
            val settings by vm.store.settings.collectAsState()
            LumiTheme(settings.theme) { AuroraBackground {
                val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
                fun go(s: Screen) { stack.add(s) }
                fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else finish() }

                LaunchedEffect(Unit) {
                    vm.toast.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
                }
                val openReq by vm.openRequest.collectAsState()
                LaunchedEffect(openReq) {
                    val id = openReq ?: return@LaunchedEffect
                    if (vm.store.conversation(id) != null) {
                        stack.clear(); stack.add(Screen.Home); stack.add(Screen.Chat(id))
                    }
                    vm.openRequest.value = null
                }
                BackHandler(enabled = stack.size > 1) { back() }

                when (val s = stack.last()) {
                    Screen.Home -> HomeScreen(
                        vm,
                        onOpen = { go(Screen.Chat(it)) },
                        onNew = { go(Screen.NewChat) },
                        onProviders = { go(Screen.Providers) },
                        onSkills = { go(Screen.Skills) },
                        onSettings = { go(Screen.Settings) },
                    )
                    Screen.NewChat -> NewChatScreen(vm, onBack = { back() }, onCreated = { id ->
                        stack.removeAt(stack.lastIndex); go(Screen.Chat(id))
                    })
                    is Screen.Chat -> ChatScreen(vm, s.id, onBack = { back() })
                    Screen.Providers -> ProvidersScreen(vm, onBack = { back() })
                    Screen.Skills -> SkillsScreen(vm, onBack = { back() })
                    Screen.Settings -> SettingsScreen(vm, onBack = { back() })
                }
            } }
        }
    }
}
