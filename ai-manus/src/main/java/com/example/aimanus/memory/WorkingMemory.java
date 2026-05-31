package com.example.aimanus.memory;

import com.example.aimanus.agent.model.Message;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 工作记忆：存储当前任务的完整消息历史。
 * <p>
 * 生命周期：一次 Agent 任务执行期间（从用户发送请求到 AGENT_DONE）。
 * 存储位置：JVM 堆内存（由 WorkingMemoryStore 管理）。
 * <p>
 * 类比：人类做题时的草稿纸，记录推理过程，任务完成后可以丢弃。
 */
public class WorkingMemory {

    private final String sessionId;
    private final List<Message> messages = new ArrayList<>();
    private final Instant createdAt = Instant.now();

    public WorkingMemory(String sessionId) {
        this.sessionId = sessionId;
    }

    /**
     * 追加一条消息（每轮 ReAct 循环后调用）
     */
    public void append(Message message) {
        messages.add(message);
    }

    /**
     * 返回不可变视图，防止外部直接修改
     */
    public List<Message> getMessages() {
        return Collections.unmodifiableList(messages);
    }

    public String getSessionId() {
        return sessionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public int size() {
        return messages.size();
    }
}
