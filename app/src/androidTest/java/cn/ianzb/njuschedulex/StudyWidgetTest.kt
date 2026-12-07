package cn.ianzb.njuschedulex

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import android.widget.FrameLayout
import android.view.accessibility.AccessibilityNodeInfo
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudyWidgetTest {
    @Test fun independentWidgetsPopulateAndOpenTheMatchingPage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as ScheduleApplication
        val manager = AppWidgetManager.getInstance(app)
        val host = AppWidgetHost(app, 2891)
        val ids = mutableListOf<Int>()
        val options = Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140) }
        val name = "桌面组件验证任务"
        val task = runBlocking {
            val active = app.repository.reminderSnapshot(app.getSharedPreferences("appearance", 0).getLong("table", 0))
                ?.timetable?.id ?: app.repository.dao.insertTable(
                    Timetable(source = "", term = "组件测试", firstMonday = currentMonday().toString()),
                )
            app.repository.dao.saveTask(StudyTask(tableId = active, title = name, due = "2001-01-01T09:00"))
            app.repository.dao.tasks(active).last { it.title == name }
        }
        val providers = listOf(
            TodayWidgetProvider::class.java to "今日课程",
            TasksWidgetProvider::class.java to "学习待办",
            ExamWidgetProvider::class.java to "考试倒计时",
        )
        val activity = instrumentation.startActivitySync(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
                instrumentation.runOnMainSync { host.startListening() }
                val views = providers.map { (provider, _) ->
                    val id = host.allocateAppWidgetId()
                    ids += id
                    assertTrue("Binder permission is granted only to the local test app",
                        manager.bindAppWidgetIdIfAllowed(id, ComponentName(app, provider), options))
                    val info = requireNotNull(manager.getAppWidgetInfo(id))
                    lateinit var view: android.appwidget.AppWidgetHostView
                    instrumentation.runOnMainSync { view = host.createView(app, id, info) }
                    view
                }
                runBlocking { StudyWidgets.refresh(app) }
                views.zip(providers).forEach { (view, provider) ->
                    await { view.findViewById<TextView>(R.id.widget_title)?.text?.toString() == provider.second }
                }
                await { views[1].findViewById<TextView>(R.id.widget_line_title)?.text?.contains(name) == true }
                instrumentation.runOnMainSync {
                    val container = FrameLayout(activity)
                    container.addView(views[1])
                    activity.addContentView(container, FrameLayout.LayoutParams(600, 250))
                    assertTrue(views[1].findViewById<TextView>(R.id.widget_line_title).performClick())
                    (container.parent as? android.view.ViewGroup)?.removeView(container)
                }
                val automation = instrumentation.uiAutomation
                await { automation.rootInActiveWindow?.let { root ->
                    texts(root).any { it == "保存待办" || it == name }
                } == true }
                runBlocking {
                    app.repository.dao.saveTask(task.copy(completed = true))
                    StudyWidgets.refresh(app)
                }
                await { views[1].findViewById<TextView>(R.id.widget_line_title)?.text?.contains(name) == false }
        } finally {
            instrumentation.runOnMainSync {
                ids.forEach(host::deleteAppWidgetId)
                host.stopListening()
                activity.finish()
            }
            runBlocking { app.repository.dao.deleteTask(task) }
        }
    }

    private fun texts(root: AccessibilityNodeInfo): List<String> = buildList {
        root.text?.toString()?.let(::add)
        for (index in 0 until root.childCount) root.getChild(index)?.let { addAll(texts(it)) }
    }

    private fun await(test: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            if (test()) return
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
        throw AssertionError("Widget content or navigation did not update. Screen: " + screen?.let(::texts))
    }
}

