package com.example.aimanus.stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

/**
 * 流式事件发射器，解耦 AgentLoop（事件生产者）和 SseEmitter（HTTP 层）。
 * <p>
 * 设计思想：观察者模式
 * AgentLoop 只调用 emit()，不感知 HTTP 细节
 * 这样测试时可以 mock 这个类，不需要真实 HTTP 连接
 */
@Slf4j
public class StreamEventEmitter {

    private final SseEmitter sseEmitter;
    private final ObjectMapper objectMapper;
    private final String sessionId;

    public StreamEventEmitter(SseEmitter sseEmitter, ObjectMapper objectMapper, String sessionId) {
        this.sseEmitter = sseEmitter;
        this.objectMapper = objectMapper;
        this.sessionId = sessionId;
    }

    /**
     * 发射一个事件，序列化为 JSON 后通过 SSE 推送给前端。
     * 如果客户端已断开，IOException 会被静默忽略（正常情况）。
     */
    public void emit(StreamEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            sseEmitter.send(
                    SseEmitter.event()
                            .data(json)
                            .id(String.valueOf(event.timestamp()))
            );
        } catch (IOException e) {
            // 客户端断开连接时会抛出 IOException，属于正常情况，不需要打 error 日志
            log.debug("SSE client disconnected: {}", sessionId);
        }
    }

    public void complete() {
        sseEmitter.complete();
    }

    public void completeWithError(Throwable t) {
        sseEmitter.completeWithError(t);
    }
}
