package com.example.aimanus.agent;

import com.example.aimanus.agent.model.Message;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 上下文构建器：把所有信息组装成 LLM 的输入（messages 列表）。
 * <p>
 * 这是上下文工程的核心类。每次调用 LLM 前都要经过这里。
 * 组装顺序：System Prompt → 历史消息 → 用户新输入
 * 最后做截断，保证不超过 LLM 的上下文窗口限制。
 */
@Component
@RequiredArgsConstructor
public class ContextBuilder {

    private final SystemPromptBuilder systemPromptBuilder;

    @Value("${agent.loop.max-messages:20}")
    private int maxMessages;

    /**
     * 构建完整的 messages 列表，可直接传给 LLMClient。
     *
     * @param userInput 用户当前输入（第一轮时是原始请求，后续轮次传空字符串因为已在历史中）
     * @param history   工作记忆中的历史消息
     */
    public List<Message> build(String userInput, List<Message> history) {
        List<Message> messages = new ArrayList<>();

        // 1. System Prompt 永远是第一条，定义 Agent 的角色和能力
        messages.add(Message.system(systemPromptBuilder.build()));

        // 2. 加载历史消息（工作记忆）
        messages.addAll(history);

        // 3. 追加用户新输入（只在第一轮追加，后续轮次 userInput 为空）
        if (userInput != null && !userInput.isBlank()) {
            messages.add(Message.user(userInput));
        }

        // 4. 截断：保留 system + 最近 maxMessages 条
        // 防止消息历史过长超出 LLM 上下文窗口
        return truncate(messages);
    }

    /**
     * 上下文窗口截断（策略 A：硬截断）。
     * <p>
     * 保留：第一条 system 消息 + 最近 maxMessages 条消息
     * 丢弃：中间的早期消息
     * <p>
     * 进阶可升级为摘要压缩（策略 B），见设计文档第二章。
     */
    private List<Message> truncate(List<Message> messages) {
        // +1 是因为 system 消息不计入 maxMessages
        if (messages.size() <= maxMessages + 1) {
            return messages;
        }

        Message system = messages.get(0);
        // 取最后 maxMessages 条（不含 system）
        List<Message> recent = messages.subList(messages.size() - maxMessages, messages.size());

        List<Message> result = new ArrayList<>();
        result.add(system);
        result.addAll(recent);
        return result;
    }
}
