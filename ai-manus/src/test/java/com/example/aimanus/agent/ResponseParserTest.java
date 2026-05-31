package com.example.aimanus.agent;

import com.example.aimanus.agent.model.ParsedResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ResponseParser 单元测试。
 * 不需要 Spring 上下文，直接 new 对象测试，速度快。
 */
class ResponseParserTest {

    private final ResponseParser parser = new ResponseParser(new ObjectMapper());

    @Test
    void parseFinalAnswer() {
        String raw = "<thinking>任务完成了</thinking>\n<final_answer>结果是 42</final_answer>";
        ParsedResponse result = parser.parse(raw);
        assertTrue(result.isFinalAnswer());
        assertEquals("结果是 42", result.getContent());
    }

    @Test
    void parseToolCall() {
        String raw = "<thinking>需要计算</thinking>\n<tool_call>\n{\"name\": \"calculator\", \"args\": {\"expression\": \"(3+5)*2\"}}\n</tool_call>";
        ParsedResponse result = parser.parse(raw);
        assertTrue(result.hasToolCall());
        assertEquals("calculator", result.getToolCall().name());
        assertEquals("(3+5)*2", result.getToolCall().args().get("expression").asText());
    }

    @Test
    void parseText() {
        String raw = "<thinking>我在思考...</thinking>";
        ParsedResponse result = parser.parse(raw);
        assertFalse(result.isFinalAnswer());
        assertFalse(result.hasToolCall());
    }

    @Test
    void parseMalformedToolCall() {
        // JSON 格式错误时，应该降级为普通文本，不抛异常
        String raw = "<tool_call>not valid json</tool_call>";
        ParsedResponse result = parser.parse(raw);
        assertFalse(result.hasToolCall());
    }
}
