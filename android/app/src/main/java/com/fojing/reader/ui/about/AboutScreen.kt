package com.fojing.reader.ui.about

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SECTIONS = listOf(
    "为什么做这个" to "许多人会背《心经》，却说不清每一句在讲什么。这里把经文一句一句拆开，原文在上，白话在下，随时可以往深处看。",
    "每句有三种读法" to "字面：紧贴原文，逐字对应。\n白话：用今天的话说出来。\n详解：在白话里加上简短说明。\n\n点一下经文就能对照。点带虚线的词，可以看读音和意思。",
    "译文是怎么来的" to "白话译文由人工智能生成，可能有错漏，仅供理解经文时参考，不能代替法师讲解或正式译本。遇到疑问，请以原文为准。",
    "经文来源" to """
        原文取自 CBETA 财团法人佛教电子佛典基金会（www.cbeta.org）的电子佛典，底本为《大正新脩大藏经》：
        《心经》T08n0251，唐 玄奘译
        《金刚经》T08n0235，姚秦 鸠摩罗什译（2026-10-29 版）

        为方便阅读，已转为简体字，并调整了标点与分句。《心经》咒语用字依通行本（“揭谛”，原书作“揭帝”）。《金刚经》分为三十二段，段名依通行的昭明太子分法，原书没有。

        CBETA 资料采用“创用 CC 姓名标示－非商业性－相同方式分享 3.0 台湾”授权，仅限非营利使用。
    """.trimIndent(),
    "您的阅读记录" to "不需要注册。读到哪里、选了哪种读法，都只保存在这部手机里。",
)

@Composable
fun AboutScreen(onClearReadingData: () -> Unit, onBack: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 12.dp)) { Text("‹ 首页") }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("关于佛典白话", fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp)
            SECTIONS.forEach { (heading, body) ->
                Text(
                    heading,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 28.dp, bottom = 6.dp),
                )
                Text(body, fontSize = 16.sp, lineHeight = 28.sp)
            }
            TextButton(onClick = { confirming = true }, modifier = Modifier.padding(top = 8.dp)) { Text("清除阅读记录") }
            Text(
                "版本 $version",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 20.dp),
            )
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("清除阅读记录？") },
            text = { Text("将清除全部阅读进度，以及每句选过的读法。字号保留。") },
            confirmButton = {
                TextButton(onClick = { onClearReadingData(); confirming = false }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}
