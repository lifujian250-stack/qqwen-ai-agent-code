package com.example.aimanus.api;

import com.example.aimanus.agent.AgentService;
import com.example.aimanus.stream.StreamEventEmitter;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Agent HTTP 接口层。
 * <p>
 * 核心接口：GET /api/agent/stream（SSE 流式）
 * <p>
 * 为什么用 GET 而不是 POST？
 * EventSource API（浏览器原生）只支持 GET 请求，
 * 所以 SSE 接口必须是 GET，参数通过 query string 传递。
 */
@Slf4j
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService agentService;
    private final ObjectMapper objectMapper;

    /**
     * 使用 Java 21 虚拟线程池执行 Agent 任务。
     * <p>
     * 为什么用虚拟线程？
     * Agent 任务有大量 I/O 等待（调用 LLM API、工具 API），
     * 虚拟线程在 I/O 等待时自动挂起，不占用系统线程，
     * 可以轻松支持数千并发 Agent 任务。
     */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * SSE 流式接口：执行 Agent 任务，实时推送执行过程。
     * <p>
     * 前端使用方式：
     * const es = new EventSource('/api/agent/stream?sessionId=xxx&input=用户输入')
     * es.onmessage = (e) => { const data = JSON.parse(e.data); ... }
     *
     * @param sessionId 会话 ID，前端生成（如 UUID），用于隔离不同用户
     * @param input     用户输入的任务描述
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestParam String sessionId,
            @RequestParam String input) {

        log.info("New SSE connection: sessionId={}", sessionId);

        // SSE 连接超时 5 分钟（Agent 任务可能较长）
        SseEmitter sseEmitter = new SseEmitter(5 * 60 * 1000L);
        StreamEventEmitter emitter = new StreamEventEmitter(sseEmitter, objectMapper, sessionId);

        // 在虚拟线程中异步执行 Agent 循环，不阻塞 Tomcat HTTP 线程
        executor.submit(() -> {
            try {
                agentService.run(sessionId, input, emitter);
            } catch (Exception e) {
                log.error("Agent error: sessionId={}, error={}", sessionId, e.getMessage());
                emitter.completeWithError(e);
            } finally {
                // 无论成功还是失败，都要关闭 SSE 连接
                emitter.complete();
            }
        });

        // 注册回调：客户端断开时记录日志
        sseEmitter.onCompletion(() -> log.info("SSE completed: sessionId={}", sessionId));
        sseEmitter.onTimeout(() -> {
            log.warn("SSE timeout: sessionId={}", sessionId);
            sseEmitter.complete();
        });

        // 立即返回 SseEmitter，Tomcat 会保持连接并异步写出后续事件
        return sseEmitter;
    }
}
