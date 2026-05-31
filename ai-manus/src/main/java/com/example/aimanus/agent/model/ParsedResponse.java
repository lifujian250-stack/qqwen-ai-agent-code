package com.example.aimanus.agent.model;

/**
 * LLM 输出解析结果，有三种情况：
 * <p>
 * 1. FINAL_ANSWER：LLM 认为任务完成，输出了 <final_answer> 标签
 * 2. TOOL_CALL：LLM 需要调用工具，输出了 <tool_call> 标签
 * 3. TEXT：普通文本，既没有 final_answer 也没有 tool_call（继续循环）
 */
public class ParsedResponse {

    public enum Type {FINAL_ANSWER, TOOL_CALL, TEXT}

    private final Type type;
    private final String content;     // FINAL_ANSWER 时是最终答案；TEXT 时是原始文本
    private final ToolCall toolCall;  // TOOL_CALL 时不为 null

    private ParsedResponse(Type type, String content, ToolCall toolCall) {
        this.type = type;
        this.content = content;
        this.toolCall = toolCall;
    }

    public static ParsedResponse finalAnswer(String answer) {
        return new ParsedResponse(Type.FINAL_ANSWER, answer, null);
    }

    public static ParsedResponse toolCall(ToolCall tc) {
        return new ParsedResponse(Type.TOOL_CALL, null, tc);
    }

    public static ParsedResponse text(String raw) {
        return new ParsedResponse(Type.TEXT, raw, null);
    }

    public boolean isFinalAnswer() {
        return type == Type.FINAL_ANSWER;
    }

    public boolean hasToolCall() {
        return type == Type.TOOL_CALL;
    }

    public String getContent() {
        return content;
    }

    public ToolCall getToolCall() {
        return toolCall;
    }
}
