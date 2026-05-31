package com.example.aimanus.agent.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 工具调用请求，由 ResponseParser 从 LLM 输出中解析得到。
 * <p>
 * LLM 输出格式：
 * <tool_call>
 * {"name": "calculator", "args": {"expression": "(3+5)*2"}}
 * </tool_call>
 */
public record ToolCall(
        String name,    // 工具名，对应 Tool.name()
        JsonNode args   // 工具参数，直接传给 Tool.execute()
) {
    /**
     * 返回 args 的 JSON 字符串，用于日志和事件展示
     */
    public String argsJson() {
        return args != null ? args.toString() : "{}";
    }
}
