package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.viewmodel.BookAnalyzerViewModel
import com.example.viewmodel.WorkspaceViewModel

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    data object Workspace : Screen("workspace", "مكتبة الكتب", Icons.Default.Bookmarks)
    data object Pdf : Screen("pdf", "تحليل PDF", Icons.Default.PictureAsPdf)
    data object ImageOcr : Screen("image", "الصور والتشكيل", Icons.Default.Image)
    data object Chat : Screen("chat", "المساعد الذكي", Icons.AutoMirrored.Filled.Chat)
}

@Composable
fun MainScreen() {
    val viewModel: BookAnalyzerViewModel = viewModel()
    val workspaceViewModel: WorkspaceViewModel = viewModel()
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Workspace) }

    BackHandler(enabled = currentScreen != Screen.Workspace) {
        currentScreen = Screen.Workspace
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                val items = listOf(Screen.Workspace, Screen.Pdf, Screen.ImageOcr, Screen.Chat)
                items.forEach { screen ->
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = screen.title) },
                        label = { Text(screen.title) },
                        selected = currentScreen == screen,
                        onClick = { currentScreen = screen },
                        modifier = Modifier.testTag("nav_tab_${screen.route}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentScreen) {
                is Screen.Workspace -> WorkspaceScreen(workspaceViewModel)
                is Screen.Pdf -> PdfScreen(viewModel)
                is Screen.ImageOcr -> ImageOcrScreen(viewModel)
                is Screen.Chat -> ChatScreen(viewModel)
            }
        }
    }
}
