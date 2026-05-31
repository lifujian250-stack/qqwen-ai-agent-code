package com.example.aimanus.llm;

import com.example.aimanus.agent.model.Message;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * LLM 客户端：封装对 OpenAI 兼容 API 的调用。
 * <p>
 * 支持流式调用（stream=true），LLM 每生成一个 token 就通过回调推送给前端，
 * 实现打字机效果。
 * <p>
 * OpenAI 流式响应格式（每行一条 SSE）：
 * data: {"choices":[{"delta":{"content":"根"}}]}
 * data: {"choices":[{"delta":{"content":"据"}}]}
 * data: [DONE]
 */
@Slf4j
@Component
public class LLMClient {

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    @Value("${agent.llm.api-key}")
    private String apiKey;

    @Value("${agent.llm.model:gpt-4o}")
    private String model;

    @Value("${agent.llm.temperature:0.3}")
    private double temperature;

    @Value("${agent.llm.max-tokens:2000}")
    private int maxTokens;

    @Value("${agent.llm.timeout-seconds:60}")
    private int timeoutSeconds;

    public LLMClient(
            @Value("${agent.llm.base-url}") String baseUrl,
            ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        // 创建 WebClient，设置 base URL 和超时
        this.webClient = WebClient.builder()
                .baseUrl(baseUrl)
                .codecs(config -> config.defaultCodecs()
                        // 增大缓冲区，防止大响应时报 DataBufferLimitException
                        .maxInMemorySize(10 * 1024 * 1024))
                .build();
    }

    /**
     * 流式调用 LLM。
     *
     * @param messages          消息历史
     * @param tokenCallback     每收到一个 content token 时的回调（最终回答）
     * @param reasoningCallback 每收到一个 reasoning_content token 时的回调（思考过程，可为 null）
     * @return LLM 的完整 content 输出文本
     */
    public String streamCall(List<Message> messages,
                             Consumer<String> tokenCallback,
                             Consumer<String> reasoningCallback) {
        Map<String, Object> requestBody = Map.of(
                "model", model,
                "messages", messages,
                "stream", true,
                "temperature", temperature,
                "max_tokens", maxTokens
        );

        StringBuilder fullResponse = new StringBuilder();

        try {
            webClient.post()
                    .uri("/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .bodyValue(requestBody)
                    .retrieve()
                    .bodyToFlux(String.class)
                    .filter(line -> !line.isBlank() && !line.contains("[DONE]"))
                    .doOnNext(line -> {
                        // 解析每一行，分别处理 content 和 reasoning_content
                        LLMToken parsed = parseToken(line);
                        if (parsed == null) return;

                        if (parsed.reasoning() != null && !parsed.reasoning().isEmpty()
                                && reasoningCallback != null) {
                            reasoningCallback.accept(parsed.reasoning());
                        }
                        if (parsed.content() != null && !parsed.content().isEmpty()) {
                            fullResponse.append(parsed.content());
                            tokenCallback.accept(parsed.content());
                        }
                    })
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .blockLast();
        } catch (Exception e) {
            log.error("LLM API call failed: {}", e.getMessage());
            throw new RuntimeException("LLM 调用失败: " + e.getMessage(), e);
        }

        return fullResponse.toString();
    }

    /**
     * 解析一行 SSE 数据，返回 content 和 reasoning_content
     */
    private LLMToken parseToken(String jsonLine) {
        try {
            String json = jsonLine.startsWith("data: ") ? jsonLine.substring(6) : jsonLine;
            JsonNode delta = objectMapper.readTree(json).at("/choices/0/delta");
            if (delta.isMissingNode()) return null;

            String content = delta.path("content").isNull() ? null : delta.path("content").asText(null);
            String reasoning = delta.path("reasoning_content").isNull() ? null : delta.path("reasoning_content").asText(null);
            return new LLMToken(content, reasoning);
        } catch (Exception e) {
            log.debug("Failed to parse SSE line: {}", e.getMessage());
            return null;
        }
    }

    private record LLMToken(String content, String reasoning) {
    }
}
