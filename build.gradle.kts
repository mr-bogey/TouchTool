plugins {
    alias(libs.plugins.application) apply false
    alias(libs.plugins.nav.safeargs) apply false
}

// 文档校验：结构 lint + SHA-256 基线，防止 更新日志/README 改了没同步。
// 需要本机有 python（脚本只用标准库），单独执行 `./gradlew.bat checkDocs`，不挂到 assemble 上。
tasks.register<Exec>("checkDocs") {
    group = "verification"
    description = "校验 更新日志.md / README.md 结构与基线（需要 python）"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--check")
}

// 人工审核文档改动后用 `./gradlew.bat recordDocs` 重录基线
tasks.register<Exec>("recordDocs") {
    group = "verification"
    description = "审核后再录制文档基线"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--record-sync")
}

// 按 doc_data.json + 模板重新生成 更新日志.md
tasks.register<Exec>("generateDocs") {
    group = "documentation"
    description = "按模板与数据重新生成 更新日志.md"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--generate")
}

// 虚拟屏使用说明：由代码事实（设置页布局/文案、建屏参数、flags、生命周期、失败原因、动作卡）
// + tools/docs/display_guide_data.json 生成；改实现后重跑即可，避免手写说明和代码漂移。
tasks.register<Exec>("generateDisplayDocs") {
    group = "documentation"
    description = "按代码事实与数据重新生成 docs/虚拟屏使用说明.md"
    workingDir = rootDir
    commandLine("python", "tools/docs/gen_display_guide.py", "--generate")
}

// 校验虚拟屏使用说明是否与代码/数据同步（代码改了没重新生成会失败）
tasks.register<Exec>("checkDisplayDocs") {
    group = "verification"
    description = "校验 docs/虚拟屏使用说明.md 与代码/数据是否一致（需要 python）"
    workingDir = rootDir
    commandLine("python", "tools/docs/gen_display_guide.py", "--check")
}

// 一条命令跑完全部文档：generateDocs 生成两份，checkDocs 校验两份
tasks.named("generateDocs") { dependsOn("generateDisplayDocs") }
tasks.named("checkDocs") { dependsOn("checkDisplayDocs") }
