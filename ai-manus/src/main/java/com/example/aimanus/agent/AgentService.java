package com.example.aimanus.agent;

import com.example.aimanus.stream.StreamEventEmitter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Agent 服务层：对外暴露 Agent 能力的入口。
 * <p>
 * 职责：协调 AgentLoop 执行，后续可在这里加入：
 * - 短期记忆注入（会话摘要）
 * - 长期记忆检索
 * - 任务完成后的摘要保存
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentService {

    private final AgentLoop agentLoop;

    /**
     * 执行 Agent 任务（流式）。
     *
     * @param sessionId 会话 ID
     * @param userInput 用户输入
     * @param emitter   流式事件发射器
     */
    public void run(String sessionId, String userInput, StreamEventEmitter emitter) {
        agentLoop.run(sessionId, userInput, emitter);
    }
}
