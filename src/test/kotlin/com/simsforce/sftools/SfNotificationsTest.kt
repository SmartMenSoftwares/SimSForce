package com.simsforce.sftools

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.Notification
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

class SfNotificationsTest : BasePlatformTestCase() {
    private val shown = CopyOnWriteArrayList<Notification>()

    override fun setUp() {
        super.setUp()
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, object : Notifications {
            override fun notify(notification: Notification) {
                if (notification.title == "SF: Test") shown += notification
            }
        })
    }

    fun testCommandShowsRunningThenCompleted() {
        val finished = run("-version")
        assertEquals("Running: Foo.cls to qa...", shown[0].content)
        assertEquals(SfNotification.RUNNING_GROUP, shown[0].groupId)
        assertTrue(shown[0].isExpired)
        assertEquals(NotificationType.INFORMATION, finished.type)
        assertTrue(finished.content, Regex("Completed in \\d+ s: Foo.cls to qa").matches(finished.content))
        assertEquals(listOf("Show Output"), finished.actions.map { it.templatePresentation.text })
    }

    fun testCommandThatFails() {
        val finished = run("-noSuchOption")
        assertEquals(NotificationType.ERROR, finished.type)
        assertEquals("Failed: Foo.cls to qa", finished.content)
        assertTrue(shown[0].isExpired)
    }

    fun testCancelled() {
        var stopped = false
        val notification = SfNotification(project, "SF: Test", "") { stopped = true }
        assertEquals("Running...", shown[0].content)
        assertEquals(listOf("Cancel"), shown[0].actions.map { it.templatePresentation.text })
        notification.cancelled()
        assertFalse(stopped)
        assertEquals(NotificationType.WARNING, shown[1].type)
        assertTrue(shown[0].isExpired)
    }

    fun testResultAndSpecialCharacters() {
        SfNotification(project, "SF: Test", "") {}.completed("a < b", showOutput = false)
        assertTrue(shown[1].content.endsWith("a &lt; b"))
        assertTrue(shown[1].actions.isEmpty())
    }

    fun testBalloonsStayUntilThePluginClosesThem() {
        for (group in listOf(SfNotification.GROUP, SfNotification.RUNNING_GROUP)) {
            val type = NotificationGroupManager.getInstance().getNotificationGroup(group).displayType
            assertEquals(group, NotificationDisplayType.STICKY_BALLOON, type)
        }
        assertEquals(30L, SfNotification.CLOSE_AFTER_SECONDS)

        var closed = false
        val balloon = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Balloon::class.java)) { _, method, _ ->
            if (method.name.startsWith("hide")) closed = true
            if (method.returnType == Boolean::class.javaPrimitiveType) false else null
        } as Balloon
        val notification = Notification(SfNotification.GROUP, "SF: Test", "", NotificationType.INFORMATION)
        notification.setBalloon(balloon)
        SfNotification.closeLater(notification, 100)
        assertFalse(closed)
        PlatformTestUtil.waitWithEventsDispatching("not closed", { closed }, 10)
        assertFalse(notification.isExpired) // still in the Notifications list
    }

    /** Runs java instead of sf, which is slow and may not be installed. Returns the last notification. */
    private fun run(option: String): Notification {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        var done = false
        Sf.start(project, "SF: Test", "Foo.cls to qa", GeneralCommandLine(java, option), "test") { done = true }
        PlatformTestUtil.waitWithEventsDispatching("not finished", { done && shown.size == 2 }, 30)
        return shown[1]
    }
}
