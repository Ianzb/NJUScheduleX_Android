package cn.ianzb.njuschedulex

import android.os.Bundle
import android.os.SystemClock
import android.graphics.Rect
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleSmokeTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Test fun manualCourseSurvivesActivityReopen() {
        val name = "QA Calculus " + SystemClock.uptimeMillis()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                openTimetable()
                click(node { it.contentDescription?.toString() == "手动添加课程" })
                setText(node { it.className?.toString() == "android.widget.EditText" }, name)
                click(node { it.text?.toString() == "保存" || it.contentDescription?.toString() == "保存" })
                click(node { it.contentDescription?.toString() == "课程列表" })
                node { it.text?.toString() == name }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openTimetable()
                click(node { it.contentDescription?.toString() == "课程列表" })
                node { it.text?.toString() == name }
                click(node { it.contentDescription?.toString() == "返回" })
                click(node { it.contentDescription?.toString() == "搜索课程" })
                setText(node { it.className?.toString() == "android.widget.EditText" }, name)
                click(node { it.text?.toString() == name && it.className?.toString() != "android.widget.EditText" })
                node { it.text?.toString() == "课程详情" || it.text?.toString()?.startsWith("教材") == true }
            }
        } finally {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ScheduleApplication
            runBlocking {
                for (table in app.repository.dao.allTables()) {
                    app.repository.dao.snapshot(table.id).filter { it.course.name == name }.forEach {
                        app.repository.dao.deleteCourse(it.course.id)
                    }
                }
            }
        }
    }

    @Test fun editorConfirmsDiscardFromSystemBackAndCancelIcon() {
        val draft = "Unsaved course draft"
        ActivityScenario.launch(MainActivity::class.java).use {
            openTimetable()
            click(node { it.contentDescription?.toString() == "手动添加课程" })
            val save = node { it.contentDescription?.toString() == "保存" }
            assertTrue("Save action unavailable before editing", !save.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK))
            val editor = node { it.className?.toString() == "android.widget.EditText" }
            setText(editor, draft)
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            node { it.text?.toString() == "修改尚未保存" }
            click(node { it.text?.toString() == "继续编辑" })
            node { it.className?.toString() == "android.widget.EditText" && it.text?.toString() == draft }
            click(node { it.contentDescription?.toString() == "取消" })
            click(node { it.text?.toString() == "放弃修改" })
            node { it.contentDescription?.toString() == "手动添加课程" }
        }
    }

    @Test fun backupAndOpenSourcePagesAreReachable() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val settings = node { it.contentDescription?.toString() in setOf("设置", "Settings") }
            val location = Rect()
            settings.getBoundsInScreen(location)
            gesture(location.exactCenterX(), location.exactCenterY(), location.exactCenterY(), steps = 1)
            node { it.text?.toString() in setOf("主题模式", "Theme Mode") }
            click(node { it.text?.toString() in setOf("应用", "App") || it.contentDescription?.toString() in setOf("应用", "App") })
            click(scrollTo("备份与恢复", "Backup and restore"))
            node { it.text?.toString() == "本地备份" }
            click(node { it.text?.toString() == "导出备份" })
            click(node {
                it.viewIdResourceName?.endsWith("action_menu_save") == true ||
                    it.text?.toString()?.equals("Save", ignoreCase = true) == true ||
                    it.text?.toString() == "保存"
            })
            node { it.text?.toString()?.startsWith("已导出") == true }
            click(node { it.text?.toString() == "从备份恢复" })
            click(node {
                val file = it.text?.toString().orEmpty()
                file.startsWith("NJUScheduleX-") && file.endsWith(".json")
            })
            node { it.text?.toString() == "恢复备份" }
            click(node { it.text?.toString() == "恢复" })
            node { it.text?.toString()?.contains("份相同课表") == true }
            click(node { it.contentDescription?.toString() == "返回" })
            click(scrollTo("关于 NJUScheduleX", "About NJUScheduleX"))
            node { it.text?.toString()?.startsWith("版本 ") == true }
            click(node { it.text?.toString() == "项目许可证" })
            node { it.text?.toString()?.contains("GNU AFFERO GENERAL PUBLIC LICENSE") == true }
            click(node { it.contentDescription?.toString() == "返回" })
            click(node { it.text?.toString() == "第三方许可证与致谢" })
            node { it.text?.toString() == "Miuix" }
        }
    }

    private fun openTimetable() {
        val target = node {
            it.contentDescription?.toString() in setOf("课表", "Timetable") ||
                it.contentDescription?.toString() == "返回"
        }
        click(target)
        node { it.contentDescription?.toString() == "手动添加课程" }
    }

    private fun scrollTo(vararg labels: String): AccessibilityNodeInfo {
        repeat(8) {
            val root = automation.rootInActiveWindow
            if (root != null) {
                find(root) { it.text?.toString() in labels }?.let { return it }
                val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
                gesture(metrics.widthPixels / 2f, metrics.heightPixels * 0.78f, metrics.heightPixels * 0.31f)
            }
            SystemClock.sleep(350)
        }
        return node { it.text?.toString() in labels }
    }

    private fun gesture(x: Float, startY: Float, endY: Float, steps: Int = 14) {
        val down = SystemClock.uptimeMillis()
        for (index in 0..steps) {
            val action = when (index) {
                0 -> MotionEvent.ACTION_DOWN
                steps -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val y = startY + (endY - startY) * index / steps
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            automation.injectInputEvent(event, true)
            event.recycle()
            SystemClock.sleep(20)
        }
    }

    private fun setText(editor: AccessibilityNodeInfo, text: String) {
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        assertTrue("Editable input", editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments))
    }

    private fun node(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            val found = automation.rootInActiveWindow?.let { find(it, matches) }
            if (found != null) return found
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Expected UI node did not appear. Visible UI: " + automation.rootInActiveWindow?.let(::labels))
    }

    private fun find(
        root: AccessibilityNodeInfo,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (matches(root)) return root
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            find(child, matches)?.let { return it }
        }
        return null
    }

    private fun labels(root: AccessibilityNodeInfo): List<String> = buildList {
        root.text?.toString()?.takeIf(String::isNotBlank)?.let(::add)
        root.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(::add)
        for (index in 0 until root.childCount) root.getChild(index)?.let { addAll(labels(it)) }
    }

    private fun click(node: AccessibilityNodeInfo) {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            current = current.parent
        }
        error("UI node was not clickable: " + node.text + " " + node.contentDescription)
    }
}
