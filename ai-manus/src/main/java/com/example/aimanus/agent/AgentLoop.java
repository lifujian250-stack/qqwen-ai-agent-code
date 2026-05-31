package com.example.aimanus.agent;

import com.example.aimanus.agent.model.Message;
import com.example.aimanus.agent.model.ParsedResponse;
import com.example.aimanus.agent.model.ToolCall;
import com.example.aimanus.llm.LLMClient;
import com.example.aimanus.memory.WorkingMemory;
import com.example.aimanus.memory.WorkingMemoryStore;
import com.example.aimanus.stream.StreamEvent;
import com.example.aimanus.stream.StreamEventEmitter;
import com.example.aimanus.tools.ToolRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Agent 核心循环：实现 ReAct（Reasoning + Acting）模式。
 * <p>
 * ┌─────────────────────────────────────────────────────────┐
 * │  ReAct 循环（最多 MAX_STEPS 轮）                        │
 * │                                                         │
 * │  Step 1: 构建上下文（System Prompt + 历史消息）         │
 * │  Step 2: 流式调用 LLM，逐 token 推送给前端             │
 * │  Step 3: 解析 LLM 输出                                  │
 * │    ├─ <final_answer> → 任务完成，退出循环               │
 * │    ├─ <tool_call>    → 执行工具，结果追加到历史，继续   │
 * │    └─ 普通文本       → 追加到历史，继续循环             │
 * └─────────────────────────────────────────────────────────┘
 * <p>
 * 每个关键节点都会通过 StreamEventEmitter 推送事件给前端，
 * 让用户实时看到 Agent 的思考和执行过程。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentLoop {

    private final LLMClient llmClient;
    private final ToolRegistry toolRegistry;
    private final ContextBuilder contextBuilder;
    private final ResponseParser responseParser;
    private final WorkingMemoryStore memoryStore;

    @Value("${agent.loop.max-steps:10}")
    private int maxSteps;

    /**
     * 执行 ReAct 循环，直到任务完成或达到最大步数。
     *
     * @param sessionId 会话 ID，用于隔离不同用户的工作记忆
     * @param userInput 用户输入的任务描述
     * @param emitter   流式事件发射器，每个关键节点推送事件给前端
     */
    public void run(String sessionId, String userInput, StreamEventEmitter emitter) {
        // 获取或创建该会话的工作记忆
        WorkingMemory memory = memoryStore.getOrCreate(sessionId);

        // 通知前端：Agent 开始工作
        emitter.emit(StreamEvent.agentStart(sessionId));
        log.info("Agent started: sessionId={}, input={}", sessionId, userInput);

        // ══════════════════════════════════════════════════════
        // ReAct 循环：最多执行 maxSteps 轮
        // 每轮 = 一次 LLM 调用 + 可能的一次工具调用
        // ══════════════════════════════════════════════════════
        for (int step = 0; step < maxSteps; step++) {
            log.debug("Step {}/{}: sessionId={}", step + 1, maxSteps, sessionId);

            // ── Step 1: 构建上下文 ────────────────────────────
            // 第一轮传入 userInput，后续轮次 userInput 已在历史中，传 null
            String inputForThisStep = (step == 0) ? userInput : null;
            List<Message> messages = contextBuilder.build(inputForThisStep, memory.getMessages());

            // ── Step 2: 流式调用 LLM ──────────────────────────
            emitter.emit(StreamEvent.thinking(sessionId, "第 " + (step + 1) + " 步思考中..."));

            StringBuilder rawResponse = new StringBuilder();
            try {
                llmClient.streamCall(
                        messages,
                        // content token → 推送给前端（打字机效果）
                        token -> {
                            rawResponse.append(token);
                            emitter.emit(StreamEvent.token(sessionId, token));
                        },
                        reasoning -> emitter.emit(StreamEvent.reasoning(sessionId, reasoning))
                );
            } catch (Exception e) {
                log.error("LLM call failed at step {}: {}", step + 1, e.getMessage());
                emitter.emit(StreamEvent.error(sessionId, "LLM 调用失败: " + e.getMessage()));
                return;
            }

            String raw = rawResponse.toString();
            log.debug("LLM response at step {}: length={}", step + 1, raw.length());

            // ── Step 3: 把 LLM 回复追加到工作记忆 ────────────
            // 重要：assistant 的完整输出（含 thinking/tool_call 标签）都要保存，
            // 下一轮 LLM 会读到自己的思考过程，保持推理连贯性
            memory.append(Message.assistant(raw));

            // ── Step 4: 解析 LLM 输出，决定下一步 ────────────
            ParsedResponse parsed = responseParser.parse(raw);

            if (parsed.isFinalAnswer()) {
                // 任务完成：推送最终答案，退出循环
                log.info("Agent done at step {}: sessionId={}", step + 1, sessionId);
                emitter.emit(StreamEvent.done(sessionId, parsed.getContent()));
                return;
            }

            if (parsed.hasToolCall()) {
                // 需要调用工具：执行工具，把结果追加到记忆，继续下一轮
                ToolCall toolCall = parsed.getToolCall();

                // 推送 TOOL_CALLING 事件，前端显示工具调用动画
                emitter.emit(StreamEvent.toolCalling(sessionId, toolCall.name(), toolCall.argsJson()));

                // 执行工具（失败时返回错误 JSON，不抛异常，让 LLM 自主处理）
                String toolResult = toolRegistry.execute(toolCall.name(), toolCall.args());

                // 推送 TOOL_RESULT 事件，前端更新工具调用状态
                emitter.emit(StreamEvent.toolResult(sessionId, toolCall.name(), toolResult));

                // 把工具结果追加到工作记忆，下一轮 LLM 会读到这个结果
                memory.append(Message.tool(toolCall.name(), toolResult));

                // 继续下一轮循环（LLM 会基于工具结果继续推理）
                continue;
            }

            // 普通文本（LLM 在思考，还没决定下一步）：继续循环
            // 检测是否陷入循环（连续 3 次输出完全相同）
            if (isStuck(memory)) {
                log.warn("Agent stuck in loop: sessionId={}", sessionId);
                emitter.emit(StreamEvent.error(sessionId, "Agent 陷入重复循环，已终止"));
                return;
            }
        }

        // 超过最大步数，强制终止
        log.warn("Agent exceeded max steps {}: sessionId={}", maxSteps, sessionId);
        emitter.emit(StreamEvent.error(sessionId, "超过最大执行步数 " + maxSteps + "，任务终止"));
    }

    /**
     * 检测 Agent 是否陷入循环（连续 3 次 assistant 输出完全相同）。
     * 这是防止无限循环的保护机制。
     */
    private boolean isStuck(WorkingMemory memory) {
        List<Message> messages = memory.getMessages();
        List<String> assistantOutputs = messages.stream()
                .filter(m -> "assistant".equals(m.role()))
                .map(Message::content)
                .toList();

        int n = assistantOutputs.size();
        if (n < 3) return false;

        return assistantOutputs.get(n - 1).equals(assistantOutputs.get(n - 2))
                && assistantOutputs.get(n - 2).equals(assistantOutputs.get(n - 3));
    }
}
