package net.birme.fojing.ui.about

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val PROJECT_URL = "https://github.com/quietcricket/scriptures-made-easy"
private const val CONTRIBUTE = "一起来翻译"

private val SECTIONS = listOf(
    "为什么做这个" to "佛经很难懂，很多译成现代汉语的版本读起来仍然吃力。网上讲经的视频很多，但听别人讲，和自己一句一句读，是两回事。\n\n这里把经文一句一句拆开，原文在上，白话在下，让没有佛学基础的人也能自己读。",
    "怎么读" to "对读：原文和白话一起看。\n白话：只看白话，点一下显示原文。\n原文：只看原文，点一下显示白话。\n\n点带虚线的词，可以看读音和意思。",
    "译文是怎么来的" to "白话译文由人工智能生成，还没有经过专家审校，可能有错漏，仅供理解经文时参考，不能代替法师讲解或正式译本。遇到疑问，请以原文为准。",
    CONTRIBUTE to "这是一个开放的项目，欢迎您一起改进译文：指出看不懂的地方，改正错误，换成自己的译法，或者添加一部新经。不会写程序也可以参与。",
    "经文来源" to """
        原文取自 CBETA 财团法人佛教电子佛典基金会（www.cbeta.org）的电子佛典，底本为《大正新脩大藏经》：
        《心经》T08n0251，唐 玄奘译
        《金刚经》T08n0235，姚秦 鸠摩罗什译（2026-10-29 版）
        《阿弥陀经》T12n0366，姚秦 鸠摩罗什译（2026-08-05 版）
        《普门品》出自《妙法莲华经》T09n0262，姚秦 鸠摩罗什译（2026-08-05 版）
        《八大人觉经》T17n0779，后汉 安世高译（2026-08-05 版）
        《楞严经》T19n0945，唐 般剌蜜帝译（2026-10-29 版）

        为方便阅读，已转为简体字，并调整了标点与分句，个别异体字改为通行写法（如“马瑙”作“玛瑙”）。《心经》咒语用字依通行本（“揭谛”，原书作“揭帝”）。《金刚经》分为三十二段，段名依通行的昭明太子分法，原书没有；其余各经的段名是本应用为方便查找所加。《楞严经》的楞严咒只标音、不翻译，用的是同书所附的四百二十七句本，分为五会。

        CBETA 资料采用“创用 CC 姓名标示－非商业性－相同方式分享 3.0 台湾”授权，仅限非营利使用。本应用的白话译文和词语注释采用“创用 CC 姓名标示－非商业性－相同方式分享 4.0 国际”授权。
    """.trimIndent(),
    "您的阅读记录" to "不需要注册。读到哪里，只保存在这部手机里。",
)

@Composable
fun AboutScreen(onClearReadingData: () -> Unit, onBack: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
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
                if (heading == CONTRIBUTE) {
                    // Opening a link fails on a device without a browser; the address stays readable either way.
                    TextButton(onClick = { runCatching { uriHandler.openUri(PROJECT_URL) } }, contentPadding = PaddingValues(0.dp)) {
                        Text(PROJECT_URL.removePrefix("https://"), textDecoration = TextDecoration.Underline)
                    }
                }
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
            text = { Text("将清除全部阅读进度。字号保留。") },
            confirmButton = {
                TextButton(onClick = { onClearReadingData(); confirming = false }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}
