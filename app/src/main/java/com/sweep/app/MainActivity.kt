package com.sweep.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sweep.app.ui.Accent
import com.sweep.app.ui.BestScreen
import com.sweep.app.ui.Bg
import com.sweep.app.ui.BinScreen
import com.sweep.app.ui.HomeScreen
import com.sweep.app.ui.LookalikesScreen
import com.sweep.app.ui.MonthsScreen
import com.sweep.app.ui.PermissionScreen
import com.sweep.app.ui.PickScreen
import com.sweep.app.ui.PileScreen
import com.sweep.app.ui.PullScreen
import com.sweep.app.ui.StatsScreen
import com.sweep.app.ui.SwipeScreen
import com.sweep.app.ui.SweepTheme
import com.sweep.app.ui.ToastHost
import com.sweep.app.ui.UndoBar

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            SweepTheme {
                val vm: MainViewModel = viewModel()
                Root(vm)
            }
        }
    }
}

@Composable
fun Root(vm: MainViewModel) {
    // Android's own confirmation sheets (bin, restore, delete, move) come back through here.
    val sysLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        vm.onSysResult(res.resultCode == Activity.RESULT_OK)
    }
    val req = vm.sysReq
    LaunchedEffect(req) {
        if (req != null && !req.launched) {
            req.launched = true
            try {
                sysLauncher.launch(IntentSenderRequest.Builder(req.sender).build())
            } catch (e: Exception) {
                vm.onSysResult(false)
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.checkPermission()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .safeDrawingPadding(),
    ) {
        when (vm.permission) {
            PermState.UNKNOWN -> {}
            PermState.NONE -> PermissionScreen(vm)
            else -> {
                if (vm.loading) {
                    CircularProgressIndicator(color = Accent, modifier = Modifier.align(Alignment.Center))
                } else {
                    BackHandler(enabled = vm.stack.size > 1) { vm.back() }
                    when (val s = vm.screen) {
                        is Screen.Home -> HomeScreen(vm)
                        is Screen.Swipe -> SwipeScreen(vm, s.deck)
                        is Screen.Pile -> PileScreen(vm, s.type)
                        is Screen.Looks -> LookalikesScreen(vm, s.groupId)
                        is Screen.Months -> MonthsScreen(vm)
                        is Screen.Pick -> PickScreen(vm)
                        is Screen.Pull -> PullScreen(vm, s.anchor)
                        is Screen.Best -> BestScreen(vm)
                        is Screen.Bin -> BinScreen(vm)
                        is Screen.Stats -> StatsScreen(vm)
                    }
                }
            }
        }
        ToastHost(vm, Modifier.align(Alignment.BottomCenter))
        UndoBar(vm, Modifier.align(Alignment.TopCenter))
    }
}
