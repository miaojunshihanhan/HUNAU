package com.campusbox.hunau.feature.login
import com.campusbox.hunau.R
import com.campusbox.hunau.ui.campusGlass

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.foundation.*
import androidx.compose.ui.res.painterResource

private val tutorialSteps = listOf(
    "打开智慧湘农，断网后进入虚拟卡页面" to R.drawable.tutorial_step_1,
    "恢复网络，点击屏幕刷新，注意此时右上角的三横线菜单会显示" to R.drawable.tutorial_step_2,
    "进入“卡片挂失”页面，点击右上角的“转发”" to R.drawable.tutorial_step_3,
    "复制页面链接，返回本应用，将链接粘贴到输入框后点击“进入”" to R.drawable.tutorial_step_4,
)

/**
 * @brief 展示获取门禁码链接的图文步骤
 * @param onDismiss 关闭教程时调用的回调
 * @return 无
 */
@Composable
internal fun TutorialDialog(onDismiss: () -> Unit) {
    AlertDialog(modifier = Modifier.campusGlass(28.dp), containerColor = androidx.compose.ui.graphics.Color.Transparent, onDismissRequest = onDismiss, title = { Text("获取门禁码链接") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tutorialSteps.forEachIndexed { i, (step, image) ->
                    Text("${i + 1}. $step")
                    val painter = painterResource(image)
                    Image(painter = painter, contentDescription = "步骤 ${i + 1} 截图",
                        modifier = Modifier.fillMaxWidth().aspectRatio(painter.intrinsicSize.width / painter.intrinsicSize.height))
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } })
}
