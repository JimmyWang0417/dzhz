package com.xjtu.toolbox.ios

import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UITextField

/** 弹窗里的一个按钮，[action] 的参数是输入框里的字（没有输入框时是 null）。 */
internal class IosWebChoice(val label: String, val cancel: Boolean = false, val action: (String?) -> Unit = {})

/**
 * 网页弹出来的提示、确认、输入框。
 *
 * 网页在等答复时回调必须恰好调一次，漏了 WebKit 会直接让 App 崩溃，所以离开网页时没答的一律按取消答掉。
 */
internal class IosWebDialogs {
    private class Entry(var alert: UIAlertController?, val dismissed: () -> Unit)

    private val waiting = mutableListOf<Entry>()

    fun show(
        title: String?,
        message: String?,
        choices: List<IosWebChoice>,
        input: String? = null,
        dismissed: () -> Unit = {},
    ) {
        val alert = UIAlertController.alertControllerWithTitle(title, message, UIAlertControllerStyleAlert)
        val entry = Entry(alert, dismissed)
        if (input != null) alert.addTextFieldWithConfigurationHandler { field -> field?.text = input }
        for (choice in choices) {
            val style = if (choice.cancel) UIAlertActionStyleCancel else UIAlertActionStyleDefault
            alert.addAction(
                UIAlertAction.actionWithTitle(choice.label, style) { _ ->
                    if (waiting.remove(entry)) {
                        val text = (entry.alert?.textFields?.firstOrNull() as? UITextField)?.text
                        entry.alert = null
                        choice.action(text)
                    }
                },
            )
        }
        waiting += entry
        if (!presentIos(alert)) {
            waiting -= entry
            entry.alert = null
            dismissed()
        }
    }

    fun dismissAll() {
        val left = waiting.toList()
        waiting.clear()
        for (entry in left) {
            entry.alert?.dismissViewControllerAnimated(false, null)
            entry.alert = null
            entry.dismissed()
        }
    }
}
