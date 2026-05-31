package com.example.aimanus.agent;

import com.example.aimanus.agent.model.ParsedResponse;
import com.example.aimanus.agent.model.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LLM 输出解析器：从 LLM 的原始文本输出中提取结构化信息。
 * <p>
 * LLM 输出是纯文本，可能包含：
 * <thinking>推理过程</thinking>
 * <tool_call>{"name":"xxx","args":{...}}</tool_call>
 * <final_answer>最终答案</final_answer>
 * <p>
 * 解析优先级：final_answer > tool_call > 普通文本
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResponseParser {

    private final ObjectMapper objectMapper;

    // Pattern.DOTALL 让 . 能匹配换行符，因为 JSON 可能跨多行
    private static final Pattern TOOL_CALL_PATTERN =
            Pattern.compile("<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", Pattern.DOTALL);

    private static final Pattern FINAL_ANSWER_PATTERN =
            Pattern.compile("<final_answer>\\s*(.*?)\\s*</final_answer>", Pattern.DOTALL);

    /**
     * 解析 LLM 的原始输出。
     *
     * @param raw LLM 输出的完整文本
     * @return 解析结果（FINAL_ANSWER / TOOL_CALL / TEXT 三种情况）
     */
    public ParsedResponse parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ParsedResponse.text("");
        }

        // 优先检查 final_answer（任务完成信号）
        Matcher finalMatcher = FINAL_ANSWER_PATTERN.matcher(raw);
        if (finalMatcher.find()) {
            String answer = finalMatcher.group(1).trim();
            log.debug("Parsed final_answer, length={}", answer.length());
            return ParsedResponse.finalAnswer(answer);
        }

        // 检查 tool_call（工具调用信号）
        Matcher toolMatcher = TOOL_CALL_PATTERN.matcher(raw);
        if (toolMatcher.find()) {
            String json = toolMatcher.group(1).trim();
            try {
                JsonNode node = objectMapper.readTree(json);
                String name = node.get("name").asText();
                // args 字段可能不存在，用 path() 返回 MissingNode 而不是 null
                JsonNode args = node.path("args");
                log.debug("Parsed tool_call: name={}, args={}", name, args);
                return ParsedResponse.toolCall(new ToolCall(name, args));
            } catch (Exception e) {
                // JSON 解析失败，说明 LLM 输出格式不规范
                // 当作普通文本处理，下一轮循环 LLM 会看到这个输出并自我纠正
                log.warn("Failed to parse tool_call JSON: {}, raw={}", e.getMessage(), json);
            }
        }

        // 普通文本（LLM 在思考，还没决定下一步）
        return ParsedResponse.text(raw);
    }
}
