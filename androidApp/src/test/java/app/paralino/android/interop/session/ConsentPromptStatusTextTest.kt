package app.paralino.android.interop.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段44-1 申请方状态文案锁定：已送达/提醒已弹出/提醒没能
 * 弹出/划掉未处理/再次提醒/超时未处理必须分开明示，
 * 对方未点击时提醒申请方去提醒对方，不冒充已看到。
 */
class ConsentPromptStatusTextTest {

    @Test fun deliveredDoesNotClaimPeerSawIt() {
        val text = ConsentPromptStatusText.waitingDetail(
            "DELIVERED", "", ageMs = 5_000L, screenScope = false,
        )
        assertTrue(text.contains("已送达对方手机"))
        assertTrue(text.contains("对方暂未同意，请等待"))
        assertFalse(text.contains("还没点同意"))
        assertFalse(text.contains("拒绝"))
    }

    @Test fun fullscreenAndHeadsUpDistinguished() {
        assertTrue(
            ConsentPromptStatusText.waitingDetail(
                "WOKEN", "prompt_fullscreen", 5_000L, false,
            ).contains("全屏/横幅"),
        )
        assertTrue(
            ConsentPromptStatusText.waitingDetail(
                "WOKEN", "prompt_heads_up", 5_000L, false,
            ).contains("顶部横幅"),
        )
    }

    @Test fun suppressedAndNoPermissionTellRequesterToNudge() {
        val suppressed = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "prompt_suppressed_setting", 45_000L, false,
        )
        assertTrue(suppressed.contains("关了互通请求通知"))
        assertTrue(suppressed.contains("请提醒对方"))
        val noPermission = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "prompt_no_permission", 45_000L, false,
        )
        assertTrue(noPermission.contains("没给通知权限"))
        assertTrue(noPermission.contains("打开应用"))
    }

    @Test fun dismissedIsNotRejection() {
        val text = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "prompt_dismissed", 10_000L, false,
        )
        assertTrue(text.contains("划掉了提醒"))
        assertTrue(text.contains("不等于拒绝"))
    }

    @Test fun remindedAndQueuedAndStandingAuto() {
        assertTrue(
            ConsentPromptStatusText.waitingDetail(
                "WOKEN", "prompt_reminded_60s", 70_000L, false,
            ).contains("再次提醒"),
        )
        assertTrue(
            ConsentPromptStatusText.waitingDetail(
                "WOKEN", "prompt_queued", 10_000L, false,
            ).contains("排队"),
        )
        val auto = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "standing_auto", 200_000L, false,
        )
        assertTrue(auto.contains("长期授权"))
        assertFalse(auto.contains("请提醒对方"))
        assertFalse(auto.contains("暂未同意"))
    }

    @Test fun longWaitEscalatesHintAndScreenScopeNoted() {
        val text = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "prompt_heads_up", 150_000L, screenScope = true,
        )
        assertTrue(text.contains("已等约 2 分 30 秒"))
        assertTrue(text.contains("请直接提醒对方"))
        assertTrue(text.contains("安卓系统确认"))
    }

    @Test fun oldVersionDetailHonestlyLabelled() {
        val text = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "", 5_000L, false,
        )
        assertTrue(text.contains("旧版本不回告"))
    }

    @Test fun timedOutDistinguishesCauses() {
        assertTrue(
            ConsentPromptStatusText.timedOutDetail(
                "consent_prompt_timed_out:prompt_no_permission",
            ).contains("没给通知权限"),
        )
        assertTrue(
            ConsentPromptStatusText.timedOutDetail(
                "consent_prompt_timed_out:prompt_dismissed",
            ).contains("不是对方明确拒绝"),
        )
        assertTrue(
            ConsentPromptStatusText.timedOutDetail(
                "consent_prompt_queued_timed_out",
            ).contains("排队到过期"),
        )
        assertTrue(
            ConsentPromptStatusText.timedOutDetail(
                "consent_prompt_timed_out:prompt_fullscreen",
            ).contains("已收到提醒"),
        )
        // 未选择/超时不是拒绝：只说暂未同意、请求过期，
        // 不出现「按拒绝」；明确拒绝才由 REJECTED 文案展示。
        for (detail in listOf(
            null,
            "consent_prompt_timed_out:prompt_no_permission",
            "consent_prompt_timed_out:prompt_dismissed",
            "consent_prompt_queued_timed_out",
            "consent_prompt_timed_out:prompt_fullscreen",
        )) {
            val text = ConsentPromptStatusText.timedOutDetail(detail)
            assertTrue(text.contains("暂未同意"))
            assertTrue(text.contains("不是对方明确拒绝"))
            assertFalse(text.contains("按拒绝"))
        }
        val longWait = ConsentPromptStatusText.waitingDetail(
            "WOKEN", "prompt_heads_up", 150_000L, false,
        )
        assertTrue(longWait.contains("对方暂未同意，请等待"))
        assertFalse(longWait.contains("按拒绝"))
    }
}
