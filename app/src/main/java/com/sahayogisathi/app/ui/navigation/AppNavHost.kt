package com.sahayogisathi.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.sahayogisathi.app.ui.main.MainScreen
import com.sahayogisathi.app.ui.setup.ContactAliasScreen
import com.sahayogisathi.app.ui.setup.PermissionScreen
import com.sahayogisathi.app.ui.setup.SetupScreen

object Routes {
    const val SETUP = "setup"
    const val PERMISSIONS = "permissions"
    const val ALIASES = "aliases"
    const val MAIN = "main"
}

@Composable
fun AppNavHost(startDestination: String = Routes.MAIN) {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = startDestination) {
        composable(Routes.MAIN) {
            MainScreen(onOpenSettings = { nav.navigate(Routes.SETUP) })
        }
        composable(Routes.SETUP) {
            SetupScreen(
                onContinue = { nav.navigate(Routes.PERMISSIONS) },
            )
        }
        composable(Routes.PERMISSIONS) {
            PermissionScreen(
                onContinue = { nav.navigate(Routes.ALIASES) },
            )
        }
        composable(Routes.ALIASES) {
            ContactAliasScreen(
                onDone = { nav.popBackStack(Routes.MAIN, inclusive = false) },
            )
        }
    }
}
