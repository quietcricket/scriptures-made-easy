package com.fojing.reader

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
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
import com.fojing.reader.data.local.Styles
import com.fojing.reader.data.local.ViewMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

    @Before
    fun resetReaderState() = runBlocking {
        container.preferences.clearProgress()
        container.preferences.setFontSizeStep(2)
        container.preferences.setViewMode(ViewMode.PAIRED)
        container.preferences.setDefaultStyle(Styles.PLAIN)
        container.choiceDao.clearChoices()
    }

    @Test
    fun readExplainResumeAndClear() {
        val sutra = runBlocking {
            container.repository.applySeed()
            container.repository.loadSutra("xinjing")
        }
        val last = sutra.chunks.lastIndex
        fun text(seq: Int, style: String) = sutra.translations.getValue(sutra.chunks[seq].id).getValue(style)

        // A first visit offers a place to start, and the about page.
        waitFor("从《心经》开始")
        rule.onAllNodesWithText("未读").assertCountEquals(2)
        rule.onNodeWithText("关于佛典白话").performScrollTo().performClick()
        waitFor("译文是怎么来的")
        rule.onNodeWithText("‹ 首页").performClick()

        // The first line is unfolded as an example; choosing a reading folds it and keeps the choice.
        waitFor("从《心经》开始")
        rule.onNodeWithText("从《心经》开始").performScrollTo().performClick()
        waitFor(text(0, Styles.LITERAL))
        rule.onNodeWithText(text(0, Styles.GLOSS)).performScrollTo().performClick()
        rule.waitUntilDoesNotExist(hasText(text(0, Styles.LITERAL)), TIMEOUT)
        waitFor(text(0, Styles.GLOSS))

        // Tapping a dotted word explains it; tapping plain characters unfolds the line.
        tapCharacter(sutra.chunks[0].original, "般若")
        waitFor("bō rě")
        Espresso.pressBack()
        rule.waitUntilDoesNotExist(hasText("bō rě", substring = true), TIMEOUT)
        tapCharacter(sutra.chunks[0].original, "菩萨")
        waitFor(text(0, Styles.LITERAL))

        // 原文 hides the modern text, 白话 hides the original.
        rule.onNodeWithTag("mode-ORIGINAL").performClick()
        rule.waitUntilDoesNotExist(hasText(text(0, Styles.GLOSS)), TIMEOUT)
        rule.onNodeWithTag("mode-PLAIN").performClick()
        rule.waitUntilDoesNotExist(hasText(sutra.chunks[0].original), TIMEOUT)
        waitFor(text(0, Styles.GLOSS))
        rule.onNodeWithTag("mode-PAIRED").performClick()
        waitFor(sutra.chunks[0].original)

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
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("已读完")

        // Clearing forgets progress and choices.
        rule.onNodeWithText("关于佛典白话").performScrollTo().performClick()
        waitFor("清除阅读记录")
        rule.onNodeWithText("清除阅读记录").performScrollTo().performClick()
        rule.onNodeWithText("清除").performClick()
        rule.waitUntil(TIMEOUT) { runBlocking { container.choiceDao.observeChoices().first().isEmpty() } }
        rule.onNodeWithText("‹ 首页").performClick()
        waitFor("从《心经》开始")
        rule.onAllNodesWithText("未读").assertCountEquals(2)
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
    }
}
