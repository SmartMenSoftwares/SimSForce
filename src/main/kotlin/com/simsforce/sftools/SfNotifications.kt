package com.simsforce.sftools

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.TimeUnit

// ---------- Running, completed and failed notifications for every SF action ----------

/**
 * Shows that [title], such as "SF: Deploy", is running until one of the other functions is called.
 * @param detail what it works on, such as "Foo.cls to my-sandbox"
 */
class SfNotification(private val project: Project, private val title: String, private val detail: String, onCancel: () -> Unit) {
    private val started = System.nanoTime()

    @Volatile
    private var cancelled = false

    private val running = create(RUNNING_GROUP, "Running${about()}...", NotificationType.INFORMATION).apply {
        addAction(NotificationAction.createSimple("Cancel") {
            cancelled = true
            onCancel()
        })
        notify(project)
    }

    /** [result] replaces the detail, for actions that have something to report. */
    fun completed(result: String? = null, showOutput: Boolean = true) =
        finish("Completed in ${duration()}${if (result != null) ": $result" else about()}", NotificationType.INFORMATION, showOutput)

    fun failed(reason: String? = null, showOutput: Boolean = true) =
        finish("Failed${if (reason != null) ": $reason" else about()}", NotificationType.ERROR, showOutput)

    fun cancelled() = finish("Cancelled. If the org had already started on it, it may still finish there.", NotificationType.WARNING, false)

    fun finished(exitCode: Int) = when {
        cancelled -> cancelled()
        exitCode == 0 -> completed()
        else -> failed()
    }

    private fun finish(text: String, type: NotificationType, showOutput: Boolean) {
        running.expire()
        if (project.isDisposed) return
        create(GROUP, text, type).apply {
            if (showOutput) {
                addAction(NotificationAction.createSimple("Show Output") {
                    ToolWindowManager.getInstance(project).getToolWindow("Salesforce")?.show()
                })
            }
            notify(project)
            closeLater(this)
        }
    }

    private fun create(group: String, text: String, type: NotificationType) =
        Notification(group, title, StringUtil.escapeXmlEntities(text), type)

    private fun about() = if (detail.isEmpty()) "" else ": $detail"

    private fun duration(): String {
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        return if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"
    }

    companion object {
        const val GROUP = "Salesforce"
        const val CLOSE_AFTER_SECONDS = 30L

        /** Stays on screen until the action ends. */
        const val RUNNING_GROUP = "Salesforce Running"

        /** Closes the balloon. The notification stays in the IDE's Notifications list. */
        internal fun closeLater(notification: Notification, delayMs: Long = CLOSE_AFTER_SECONDS * 1000) {
            AppExecutorUtil.getAppScheduledExecutorService().schedule({
                ApplicationManager.getApplication().invokeLater({ notification.hideBalloon() }, ModalityState.any())
            }, delayMs, TimeUnit.MILLISECONDS)
        }

        /** "Foo.cls" or "3 items". */
        fun names(files: Collection<VirtualFile>) = files.singleOrNull()?.name ?: "${files.size} items"
    }
}
