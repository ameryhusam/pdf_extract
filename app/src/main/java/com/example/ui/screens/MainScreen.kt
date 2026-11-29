package com.example.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.viewmodel.BookAnalyzerViewModel

sealed class Screen(val route: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    object Pdf : Screen("pdf", "تحليل PDF", Icons.Default.PictureAsPdf)
    object ImageOcr : Screen("image", "الصور والتشكيل", Icons.Default.Image)
    object Chat : Screen("chat", "المساعد الذكي", Icons.Default.Chat)
}

@Composable
fun MainScreen() {
    val viewModel: BookAnalyzerViewModel = viewModel()
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Pdf) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                val items = listOf(Screen.Pdf, Screen.ImageOcr, Screen.Chat)
                items.forEach { screen ->
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = screen.title) },
                        label = { Text(screen.title) },
                        selected = currentScreen == screen,
                        onClick = { currentScreen = screen }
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
                is Screen.Pdf -> PdfScreen(viewModel)
                is Screen.ImageOcr -> ImageOcrScreen(viewModel)
                is Screen.Chat -> ChatScreen(viewModel)
            }
        }
    }
}
