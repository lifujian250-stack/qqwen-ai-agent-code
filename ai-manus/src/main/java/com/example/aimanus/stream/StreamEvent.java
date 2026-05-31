package com.example.aimanus.stream;

import java.util.Map;

/**
 * SSE 推送的事件数据结构。
 * 所有推送给前端的数据都用这个统一格式，前端只需一个 switch 处理所有情况。
 * <p>
 * 序列化为 JSON 后通过 SSE 推送：
 * data: {"sessionId":"s1","type":"TOKEN","content":"根","timestamp":1716634599000}
 */
public record StreamEvent(
        String sessionId,
        StreamEventType type,
        String content,
        Map<String, Object> metadata,  // 附加信息，如工具名、参数等
        long timestamp
) {
    public static StreamEvent agentStart(String sid) {
        return new StreamEvent(sid, StreamEventType.AGENT_START, null, null, now());
    }

    public static StreamEvent reasoning(String sid, String token) {
        return new StreamEvent(sid, StreamEventType.REASONING, token, null, now());
    }

    public static StreamEvent thinking(String sid, String thought) {
        return new StreamEvent(sid, StreamEventType.THINKING, thought, null, now());
    }

    public static StreamEvent toolCalling(String sid, String toolName, String argsJson) {
        return new StreamEvent(sid, StreamEventType.TOOL_CALLING, toolName,
                Map.of("tool", toolName, "args", argsJson), now());
    }

    public static StreamEvent toolResult(String sid, String toolName, String result) {
        return new StreamEvent(sid, StreamEventType.TOOL_RESULT, result,
                Map.of("tool", toolName), now());
    }

    public static StreamEvent token(String sid, String token) {
        return new StreamEvent(sid, StreamEventType.TOKEN, token, null, now());
    }

    public static StreamEvent done(String sid, String finalAnswer) {
        return new StreamEvent(sid, StreamEventType.AGENT_DONE, finalAnswer, null, now());
    }

    public static StreamEvent error(String sid, String message) {
        return new StreamEvent(sid, StreamEventType.ERROR, message, null, now());
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
