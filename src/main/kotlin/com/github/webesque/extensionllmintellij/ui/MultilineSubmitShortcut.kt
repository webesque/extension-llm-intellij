package com.github.webesque.extensionllmintellij.ui

import com.intellij.openapi.util.SystemInfo
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke

internal object MultilineSubmitShortcut {
    private val submitModifierMask: Int =
        if (SystemInfo.isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK

    val submitText: String =
        if (SystemInfo.isMac) "Cmd+Enter" else "Ctrl+Enter"

    val submitKeyStroke: KeyStroke =
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, submitModifierMask)

    fun hint(suffix: String = ""): String =
        "$submitText submits.$suffix"
}
