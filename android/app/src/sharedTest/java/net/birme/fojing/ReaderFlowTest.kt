package net.birme.fojing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.birme.fojing.data.local.ViewMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drives the real activity, database, preferences and bundled seed. Never needs
 * the content host: a failed sync must leave all of this working.
 *
 * One test, because the database and preferences are process-wide singletons.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ReaderFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val container get() = (rule.activity.application as FojingApp).container

    private var hidden = emptySet<String>()

    @Before
    fun resetReaderState() = runBlocking {
        container.preferences.clearProgress()
        container.preferences.setFontSizeStep(2)
        container.preferences.setViewMode(ViewMode.PAIRED)
        hidden = container.preferences.observeHidden().first()
        hidden.forEach { container.preferences.setHidden(it, false) }
    }

    @After
    fun restoreHidden() = runBlocking { hidden.forEach { container.preferences.setHidden(it, true) } }

    @Test
    fun readExplainResumeAndClear() {
        val sutra = runBlocking {
            container.repository.applySeed()
            container.repository.loadSutra("xinjing")
        }
        val last = sutra.chunks.lastIndex
        val original = sutra.chunks[0].original
        val plain = sutra.translations.getValue(sutra.chunks[0].id).getValue("plain")

        // A first visit offers a place to start, and the about page.
        waitFor("从《心经》开始")
        rule.onAllNodesWithText("未读").assertCountEquals(SUTRAS)
        rule.onNodeWithText("关于佛典白话").performScrollTo().performClick()
        waitFor("译文是怎么来的")
        waitFor("github.com/quietcricket/scriptures-made-easy")
        rule.onNodeWithText("‹ 首页").performClick()

        // A sutra can be taken off the opening screen and put back.
        waitFor("管理经文")
        rule.onNodeWithText("管理经文").performScrollTo().performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("show-jingang"), TIMEOUT)
        rule.onNodeWithTag("show-jingang").performClick()
        rule.waitUntil(TIMEOUT) { rule.onAllNodesWithText("未读").fetchSemanticsNodes().size == SUTRAS - 1 }
        rule.onNodeWithTag("show-jingang").performClick()
        rule.waitUntil(TIMEOUT) { rule.onAllNodesWithText("未读").fetchSemanticsNodes().size == SUTRAS }
        Espresso.pressBack()
        rule.waitUntilDoesNotExist(hasTestTag("show-jingang"), TIMEOUT)

        // 对读 shows both texts, and a dotted word explains itself.
        waitFor("从《心经》开始")
        rule.onNodeWithText("从《心经》开始").performScrollTo().performClick()
        waitFor(plain)
        tapCharacter(original, "般若")
        waitFor("bō rě")
        Espresso.pressBack()
        rule.waitUntilDoesNotExist(hasText("bō rě", substring = true), TIMEOUT)

        // 原文 hides the modern text until the line is tapped.
        rule.onNodeWithTag("mode-ORIGINAL").performClick()
        rule.waitUntilDoesNotExist(hasText(plain), TIMEOUT)
        tapCharacter(original, "菩萨")
        waitFor(plain)

        // 白话 hides the original until the line is tapped.
        rule.onNodeWithTag("mode-PLAIN").performClick()
        rule.waitUntilDoesNotExist(hasText(original), TIMEOUT)
        rule.onNodeWithText(plain).performClick()
        waitFor(original)
        rule.onNodeWithTag("mode-PAIRED").performClick()
        waitFor(original)

        // The contents jump to a section, and home then offers that line.
        rule.onNodeWithText("心经 · ", substring = true).performClick()
        waitFor("无智亦无得")
        rule.onAllNodes(hasText("无智亦无得") and hasClickAction())[0].performClick()
        waitFor("第 9 / ${sutra.chunks.size} 句")
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("《心经》第 9 句，上次读到这里")
        rule.onNodeWithText("继续读").performScrollTo().performClick()
        waitFor("第 9 / ${sutra.chunks.size} 句")

        // The end counts as finished.
        rule.onNodeWithTag("lines").performScrollToIndex(last + 1)
        waitFor("第 ${last + 1} / ${sutra.chunks.size} 句")
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("已读完")

        // A second sutra opens on its own first line and keeps its own place.
        rule.onNodeWithText("金刚经").performScrollTo().performClick()
        waitFor("金刚经 · 第 1 / ")
        waitFor("如是我闻")

        // Switching modes changes every line's height but keeps the reader's place.
        rule.onNodeWithTag("lines").performScrollToIndex(63)
        waitFor("第 64 / ")
        listOf("PLAIN", "ORIGINAL", "PAIRED").forEach {
            rule.onNodeWithTag("mode-$it").performClick()
            rule.waitForIdle()
            waitFor("第 64 / ")
        }
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("已读完")

        // Clearing forgets progress.
        rule.onNodeWithText("关于佛典白话").performScrollTo().performClick()
        waitFor("清除阅读记录")
        rule.onNodeWithText("清除阅读记录").performScrollTo().performClick()
        rule.onNodeWithText("清除").performClick()
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("从《心经》开始")
        rule.onAllNodesWithText("未读").assertCountEquals(SUTRAS)
    }

    private fun tapCharacter(line: String, word: String) {
        val node = rule.onNodeWithText(line).performScrollTo()
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val target = layouts.single().getBoundingBox(line.indexOf(word)).center
        node.performTouchInput { click(target) }
    }

    private fun waitFor(text: String) =
        rule.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT)

    private companion object {
        const val TIMEOUT = 10_000L
        const val SUTRAS = 6
    }
}
