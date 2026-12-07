package com.opsassistant.domain.knowledge;

public final class UpgradeTemplate {
    private UpgradeTemplate() {}

    public static String blankTemplate() {
        return """
                ## 适用条件
                - 应用名称：
                - 目标版本：
                - 适用服务器：

                ## 前置检查
                - 检查磁盘空间、内存与进程状态
                - 确认备份路径可用

                ## 文件准备
                - 待上传文件与目标目录：

                ## 升级步骤
                1. 备份当前运行版本与配置文件
                2. 替换新版本包并检查配置变更
                3. 重启服务并观察启动日志

                ## 命令
                ```bash
                # 在此处记录实际使用的命令（仅作记录，应用不会自动执行）
                ```

                ## 升级后验证
                - 检查进程与端口监听
                - 验证核心接口/业务功能

                ## 回滚方式
                - 停止新版本，恢复备份文件并重启服务

                ## 已知风险
                - 记录本次升级遇到的注意事项或潜在风险
                """;
    }

    public static String prefillFromAiAnswer(String question, String aiAnswerMarkdown) {
        return """
                ## 适用条件
                - 对应问题：%s

                ## 前置检查
                - 请补充实际环境检查项

                ## 文件准备
                - 请补充实际上传的文件与远程路径

                ## 升级步骤
                %s

                ## 命令
                ```bash
                # 请核对并补充最终实际执行的命令
                ```

                ## 升级后验证
                - 请补充实际验证结果

                ## 回滚方式
                - 请补充或确认回滚步骤

                ## 已知风险
                - 请补充实际操作中的风险与处理方式
                """.formatted(
                question == null ? "" : question.trim(),
                aiAnswerMarkdown == null ? "" : aiAnswerMarkdown.trim()
        );
    }
}
