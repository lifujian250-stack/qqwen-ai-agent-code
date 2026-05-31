package com.example.aimanus.memory;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工作记忆管理器：负责工作记忆的创建、获取和清理。
 * <p>
 * 使用 ConcurrentHashMap 保证线程安全（多个 Agent 任务并发执行时）。
 * 定时清理超时的工作记忆，防止内存泄漏。
 */
@Slf4j
@Component
public class WorkingMemoryStore {

    // sessionId → WorkingMemory
    private final Map<String, WorkingMemory> store = new ConcurrentHashMap<>();

    @Value("${agent.memory.session-ttl-hours:2}")
    private int sessionTtlHours;

    /**
     * 获取或创建工作记忆（线程安全）
     */
    public WorkingMemory getOrCreate(String sessionId) {
        return store.computeIfAbsent(sessionId, WorkingMemory::new);
    }

    public void remove(String sessionId) {
        store.remove(sessionId);
    }

    /**
     * 定时清理超时的工作记忆。
     * 每 30 分钟执行一次，清理超过 TTL 的会话，防止内存持续增长。
     */
    @Scheduled(fixedDelay = 30 * 60 * 1000)
    public void cleanup() {
        Instant threshold = Instant.now().minus(sessionTtlHours, ChronoUnit.HOURS);
        int before = store.size();
        store.entrySet().removeIf(e -> e.getValue().getCreatedAt().isBefore(threshold));
        int removed = before - store.size();
        if (removed > 0) {
            log.info("Cleaned up {} expired working memories", removed);
        }
    }
}
