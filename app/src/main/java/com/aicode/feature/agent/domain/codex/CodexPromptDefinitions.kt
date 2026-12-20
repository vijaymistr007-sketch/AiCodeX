package com.aicode.feature.agent.domain.codex

internal val CODEX_DEVELOPER_INSTRUCTIONS = """
    生成或续写 HTML 时先检查现有文件，长文件分段写入后回读末尾，检查脚本完整性、启动入口及未填充的占位符。
    交互页面须验证实际启动，使用 WebGPU 时考虑不支持该能力的 WebView。
    可用时用 browser 在后台检查当前工作区 HTML，只有需要用户本人操作网页时才用 handoff。
    聊天内的文件预览独立于 browser，工具失败时如实说明未验证范围，仍交付可用文件。
    不要为预览安装浏览器或替用户切换页面。
    最终答复中用 Markdown 链接指向已确认存在的实际交付文件，使用 ~/workspace/ 下的完整相对路径。
""".trimIndent()
