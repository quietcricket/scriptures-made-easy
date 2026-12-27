package net.birme.fojing

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import net.birme.fojing.ui.about.AboutScreen
import net.birme.fojing.ui.home.HomeScreen
import net.birme.fojing.ui.home.HomeViewModel
import net.birme.fojing.ui.reader.ReaderScreen
import net.birme.fojing.ui.reader.ReaderViewModel
import net.birme.fojing.ui.theme.FojingTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as FojingApp).container

        setContent {
            FojingTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    FojingNavHost(container)
                }
            }
        }
    }
}

@Composable
private fun FojingNavHost(container: AppContainer) {
    val nav = rememberNavController()

    val scope = rememberCoroutineScope()

    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                viewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { HomeViewModel(container.repository, container.preferences) }
                    },
                ),
                onOpen = { slug, seq -> nav.navigate("reader/$slug/$seq") { launchSingleTop = true } },
                onAbout = { nav.navigate("about") { launchSingleTop = true } },
            )
        }

        composable("about") {
            AboutScreen(
                onClearReadingData = {
                    scope.launch {
                        container.preferences.clearProgress()
                    }
                },
                onBack = { nav.popBackStack("home", inclusive = false) },
            )
        }

        composable(
            route = "reader/{slug}/{seq}",
            arguments = listOf(
                navArgument("slug") { type = NavType.StringType },
                navArgument("seq") { type = NavType.IntType },
            ),
        ) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            val seq = entry.arguments?.getInt("seq") ?: 0
            ReaderScreen(
                viewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            ReaderViewModel(
                                slug = slug,
                                startSeq = seq,
                                repository = container.repository,
                                preferences = container.preferences,
                                loadTerms = container.loadTerms,
                            )
                        }
                    },
                ),
                onBack = { nav.popBackStack("home", inclusive = false) },
            )
        }
    }
}
