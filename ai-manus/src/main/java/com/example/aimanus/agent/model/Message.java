package com.example.aimanus.agent.model;

/**
 * LLM 消息，对应 OpenAI Chat Completions API 的 message 格式。
 * 使用 Java 21 Record，不可变，线程安全。
 * <p>
 * role 取值：
 * system    - 系统指令（System Prompt），每次请求第一条
 * user      - 用户输入
 * assistant - LLM 的回复（含 thinking 标签、tool_call 标签）
 * tool      - 工具执行结果，name 字段填工具名
 */
public record Message(
        String role,
        String content,
        String name   // 仅 role=tool 时使用
) {
    public static Message system(String content) {
        return new Message("system", content, null);
    }

    public static Message user(String content) {
        return new Message("user", content, null);
    }

    public static Message assistant(String content) {
        return new Message("assistant", content, null);
    }

    public static Message tool(String toolName, String content) {
        return new Message("tool", content, toolName);
    }
}
