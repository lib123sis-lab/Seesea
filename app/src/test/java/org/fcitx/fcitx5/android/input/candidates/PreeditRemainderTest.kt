package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.bar.PreeditRemainder
import org.fcitx.fcitx5.android.input.bar.PreeditRemainderTracker
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * m02074: 26 键长拼音的「剩余拼音」视图。
 *
 * 用户反馈：连续输入长串拼音、前几个音节已经上屏后，候选只应针对尚未上屏的部分查询，
 * 而不是把整串（含已上屏部分）再查一次。
 */
class PreeditRemainderTest {

    @Test
    fun partialCommitLeavesOnlyTheRemainingPinyin() {
        val tracker = PreeditRemainderTracker()
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        // 上屏 你好：引擎回给客户端的是剩余串。
        assertEquals("shijie", tracker.update("shijie"))
        // 引擎/宿主又回潮成整串时，仍只交出剩余部分。
        assertEquals("shijie", tracker.update("nihaoshijie"))
    }

    @Test
    fun repeatedEchoCannotConsumeTheSamePrefixTwice() {
        val tracker = PreeditRemainderTracker()
        tracker.update("nihaoshijie")
        repeat(3) {
            assertEquals("shijie", tracker.update("shijie"))
            assertEquals("shijie", tracker.update("nihaoshijie"))
            assertEquals("nihao", tracker.committedCode)
        }
        tracker.reset()
        tracker.update("aaa")
        assertEquals("aa", tracker.update("aa"))
        assertEquals("aa", tracker.update("aa"))
        assertEquals("aai", tracker.update("aai"))
    }

    @Test
    fun repeatedLetterAfterPartialPickRequiresAnActualKey() {
        val tracker = PreeditRemainderTracker()
        tracker.update("aaa")
        tracker.update("aa")
        assertEquals("aa", tracker.update("aaa"))
        tracker.onTypingKey('a')
        assertEquals("aa", tracker.update("aa"))
        assertEquals("aaa", tracker.update("aaa"))
        assertEquals("aaa", tracker.update("aaaa"))
        assertEquals("a", tracker.committedCode)
    }

    @Test
    fun repeatedKeysMayBeAcknowledgedTogetherAndCancelled() {
        val tracker = PreeditRemainderTracker()
        tracker.update("a a a")
        tracker.update("a a")
        tracker.onTypingKey('a')
        tracker.onTypingKey('a')
        assertEquals("a a a a", tracker.update("a a a a"))
        tracker.onTypingKey('a')
        tracker.onTypingKey(null)
        assertEquals("a a a a", tracker.update("a a a a a"))
    }

    @Test
    fun plainCompositionIsNeverTrimmed() {
        val tracker = PreeditRemainderTracker()
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        // 还没上屏时继续键入，整串必须原样保留。
        assertEquals("nihaoshijiea", tracker.update("nihaoshijiea"))
        assertEquals("nihao", tracker.update("nihao"))
    }

    @Test
    fun typingMoreAfterCommitStaysOnTheRemainder() {
        val tracker = PreeditRemainderTracker()
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        assertEquals("shijie", tracker.update("shijie"))
        assertEquals("shijiea", tracker.update("shijiea"))
        assertEquals("shijiea", tracker.update("nihaoshijiea"))
    }

    @Test
    fun committedHanziPrefixIsDroppedFromTheQuery() {
        val tracker = PreeditRemainderTracker()
        assertEquals("shijie", tracker.update("你好shijie"))
        assertEquals("", tracker.update("你好"))
        // 空剩余之后再键入属于新的 composition，不能被旧前缀污染。
        assertEquals("xiang", tracker.update("xiang"))
    }

    @Test
    fun emptyRemainderResetsTheTracker() {
        val tracker = PreeditRemainderTracker()
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        assertEquals("", tracker.update(""))
        assertEquals("wo", tracker.update("wo"))
    }

    @Test
    fun unrelatedCompositionResetsTheTrimmedPrefix() {
        val tracker = PreeditRemainderTracker()
        assertEquals("nihaoshijie", tracker.update("nihaoshijie"))
        assertEquals("shijie", tracker.update("shijie"))
        assertEquals("woyao", tracker.update("woyao"))
        assertEquals("nihao", tracker.update("nihao"))
    }

    @Test
    fun afterLastHanziKeepsOnlyPinyinLetters() {
        assertEquals("shijie", PreeditRemainder.afterLastHanzi("你好shijie"))
        assertEquals("shijie", PreeditRemainder.afterLastHanzi("你好shi jie"))
        assertEquals("", PreeditRemainder.afterLastHanzi("你好"))
        // 没有汉字时原样返回，是否合法由既有拼音查询自行判断。
        assertEquals("nihaoshijie", PreeditRemainder.afterLastHanzi("nihaoshijie"))
    }

    @Test
    fun stripCommittedOnlyRemovesAMatchingPrefix() {
        assertEquals("shijie", PreeditRemainder.stripCommitted("nihaoshijie", "nihao"))
        assertEquals("nihaoshijie", PreeditRemainder.stripCommitted("nihaoshijie", "wo"))
        assertEquals("nihaoshijie", PreeditRemainder.stripCommitted("nihaoshijie", ""))
    }
}
