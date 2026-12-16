package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.harmony.Host

private val phoneNumber = Regex("""\+?[0-9]{3,20}""")

@Composable
actual fun rememberPhoneDialer(): (String) -> Unit = remember {
    { number: String ->
        val digits = number.trim().replace(" ", "").replace("-", "")
        if (phoneNumber.matches(digits)) Host.post("deviceDial", digits)
        else Host.notify("无法识别电话号码，请核对号码")
    }
}
