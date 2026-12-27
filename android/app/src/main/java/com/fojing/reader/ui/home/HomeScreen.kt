package com.fojing.reader.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fojing.reader.ui.theme.Cinnabar
import com.fojing.reader.ui.theme.CinnabarNight

@Composable
fun HomeScreen(viewModel: HomeViewModel, onOpen: (slug: String, seq: Int) -> Unit, onAbout: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HomeScreen(state, onOpen, onAbout, viewModel::refresh)
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpen: (slug: String, seq: Int) -> Unit,
    onAbout: () -> Unit,
    onRetry: () -> Unit,
) {
    LightStatusBarIcons()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hero(state, onOpen)
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            state.rows.forEach { row ->
                SutraRow(row) { onOpen(row.slug, row.seq) }
                HorizontalDivider(Modifier.padding(horizontal = 24.dp))
            }
            if (state.rows.isEmpty()) {
                Text(
                    if (state.loading) "加载中…" else "暂无经文，请检查网络后重试",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
                if (!state.loading) TextButton(onClick = onRetry) { Text("重试") }
            }
            TextButton(onClick = onAbout, modifier = Modifier.padding(vertical = 16.dp)) {
                Text("关于佛典白话", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A first visit leads with a line most people have heard; later visits with the line they stopped at. */
@Composable
private fun Hero(state: HomeUiState, onOpen: (String, Int) -> Unit) {
    val field = if (isSystemInDarkTheme()) CinnabarNight else Cinnabar
    val resume = state.resume
    Column(
        Modifier.fillMaxWidth().background(field).statusBarsPadding().padding(24.dp),
    ) {
        Text("佛典白话", color = Color.White, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
        Text(
            resume?.line ?: "色即是空，\n空即是色。",
            color = Color.White,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 48.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 48.dp),
        )
        Text(
            resume?.let { "《${it.row.title}》第 ${it.row.seq + 1} 句，上次读到这里" }
                ?: "听过很多遍，到底在说什么？一句一句读，每句都有白话。",
            color = Color.White,
            lineHeight = 28.sp,
            modifier = Modifier.padding(top = 14.dp, bottom = 24.dp),
        )
        val target = resume?.row ?: state.rows.firstOrNull()
        if (target != null) {
            Button(
                onClick = { onOpen(target.slug, target.seq) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFA32112)),
                modifier = Modifier.heightIn(min = 52.dp),
            ) { Text(if (resume != null) "继续读" else "从《${target.title}》开始") }
        }
    }
}

@Composable
private fun SutraRow(row: HomeRow, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(row.title, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
            Text(row.status, style = MaterialTheme.typography.bodyMedium, color = muted)
        }
        Text(row.description, modifier = Modifier.padding(top = 4.dp))
        Text(row.lengthNote, style = MaterialTheme.typography.bodyMedium, color = muted)
    }
}

/** The status bar sits on the cinnabar panel here, so its icons must be white even in the light theme. */
@Composable
private fun LightStatusBarIcons() {
    val activity = LocalContext.current as? ComponentActivity ?: return
    val dark = isSystemInDarkTheme()
    DisposableEffect(activity, dark) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = false
        onDispose { controller.isAppearanceLightStatusBars = !dark }
    }
}
