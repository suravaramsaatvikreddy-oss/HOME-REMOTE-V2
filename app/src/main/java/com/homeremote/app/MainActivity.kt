package com.homeremote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.homeremote.app.ui.DeviceManagerScreen
import com.homeremote.app.ui.HomeRemoteTheme
import com.homeremote.app.ui.NetworkScanScreen
import com.homeremote.app.ui.RemoteScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HomeRemoteTheme { AppNav() }
        }
    }
}

@Composable
private fun AppNav() {
    val nav = rememberNavController()
    val vm: AppViewModel = viewModel()
    NavHost(navController = nav, startDestination = "devices") {
        composable("devices") {
            DeviceManagerScreen(vm = vm, onOpenRemote = { nav.navigate("remote") }, onScan = { nav.navigate("scan") })
        }
        composable("scan") {
            NetworkScanScreen(vm = vm, onBack = { nav.popBackStack() })
        }
        composable("remote") {
            RemoteScreen(vm = vm, onBack = { nav.popBackStack() })
        }
    }
}
