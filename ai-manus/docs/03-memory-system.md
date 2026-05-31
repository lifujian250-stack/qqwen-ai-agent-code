# 第三章 记忆系统设计

## 3.1 为什么需要记忆系统

LLM 的上下文窗口是有限的（几万 token），但用户的任务可能跨越多次对话、多个会话。记忆系统解决的核心矛盾是：

> **有限的上下文窗口** vs **无限增长的历史信息**

记忆系统的职责：决定**什么信息值得保留**、**以什么形式保留**、**什么时候取出来用**。

---

## 3.2 三层记忆架构

```
┌──────────────────────────────────────────────────────────────┐
│  工作记忆 (Working Memory)                                   │
│                                                              │
│  存储内容：当前任务的完整消息历史（messages 数组）           │
│  存储位置：JVM 堆内存（Map<sessionId, List<Message>>）       │
│  Token 预算：4k ~ 16k（受 LLM 上下文窗口限制）              │
│  生命周期：一次任务执行期间（请求开始到 AGENT_DONE）         │
│  读取时机：每次调用 LLM 前，由 ContextBuilder 读取           │
│  写入时机：每轮 ReAct 循环后，追加新消息                     │
└──────────────────────────────┬───────────────────────────────┘
                               │ 任务完成后，提取摘要
                               ▼
┌──────────────────────────────────────────────────────────────┐
│  短期记忆 (Short-term Memory / Session Memory)               │
│                                                              │
│  存储内容：最近 N 次会话的摘要（每条约 200~500 tokens）      │
│  存储位置：内存 Map（入门）→ Redis（生产）                   │
│  生命周期：几小时到几天（TTL 控制）                          │
│  读取时机：新会话开始时，注入到 System Prompt 末尾           │
│  写入时机：每次任务完成后，生成摘要并存入                    │
│                                                              │
│  作用：让 Agent 在多轮对话中保持连贯性                       │
│  例如：用户第二次提问时，Agent 知道上次聊了什么              │
└──────────────────────────────┬───────────────────────────────┘
                               │ 长期积累，提取关键事实
                               ▼
┌──────────────────────────────────────────────────────────────┐
│  长期记忆 (Long-term Memory)                                 │
│                                                              │
│  存储内容：用户偏好、重要事实、历史任务结论                  │
│  存储位置：数据库（H2/SQLite 入门，PostgreSQL 生产）         │
│  生命周期：永久（手动清理或 TTL）                            │
│  读取时机：每次构建上下文时，检索相关条目注入                │
│  写入时机：用户明确要求记住某事，或 Agent 判断值得保留       │
│                                                              │
│  检索方式：关键词匹配（入门）→ 向量相似度搜索（进阶）        │
└──────────────────────────────────────────────────────────────┘
```

---

## 3.3 工作记忆详细设计

### 3.3.1 数据结构

```java
// 单条消息
public record Message(
    String role,      // "system" | "user" | "assistant" | "tool"
    String content,   // 消息内容
    String name       // 工具名（role=tool 时使用）
) {
    public static Message system(String content) {
        return new Message("system", content, null);
    }
    public static Message user(String content) {
        return new Message("user", content, null);
    }
    public static Message assistant(String content) {
        return new Message("assistant", content, null);
    }
    public static Message tool(String name, String content) {
        return new Message("tool", content, name);
    }
}

// 工作记忆（一个 session 对应一个实例）
public class WorkingMemory {
    private final String sessionId;
    private final List<Message> messages = new ArrayList<>();
    private final Instant createdAt = Instant.now();
    
    public void append(Message message) {
        messages.add(message);
    }
    
    public List<Message> getMessages() {
        return Collections.unmodifiableList(messages);
    }
    
    public int size() {
        return messages.size();
    }
}
```

### 3.3.2 生命周期管理

```java
@Component
public class WorkingMemoryStore {
    // sessionId → WorkingMemory
    private final Map<String, WorkingMemory> store = new ConcurrentHashMap<>();
    
    public WorkingMemory getOrCreate(String sessionId) {
        return store.computeIfAbsent(sessionId, WorkingMemory::new);
    }
    
    public void remove(String sessionId) {
        store.remove(sessionId);
    }
    
    // 定时清理超过 2 小时的工作记忆（防止内存泄漏）
    @Scheduled(fixedDelay = 30 * 60 * 1000)
    public void cleanup() {
        Instant threshold = Instant.now().minus(2, ChronoUnit.HOURS);
        store.entrySet().removeIf(e -> e.getValue().getCreatedAt().isBefore(threshold));
    }
}
```

**关键思想**：工作记忆是"临时工作台"，任务完成后应该清理，否则内存会持续增长。

---

## 3.4 短期记忆详细设计

### 3.4.1 摘要生成

任务完成后，调用 LLM 对本次任务生成摘要：

```
摘要生成 Prompt：
"请用 3~5 句话总结以下对话的核心内容，
 重点包括：用户的原始需求、完成了哪些步骤、最终结论。
 不要包含工具调用的技术细节。
 
 对话内容：
 {messages}"
```

生成的摘要示例：

```
用户询问了 Java 21 的新特性，并要求计算发布至今的天数。
通过网络搜索获取了 Virtual Threads、Pattern Matching 等主要特性。
计算得出 Java 21 发布于 2023-09-19，距今已 815 天。
用户对结果满意，任务完成。
```

### 3.4.2 数据结构

```java
public record SessionSummary(
    String sessionId,
    String summary,       // 摘要文本
    Instant createdAt,
    List<String> topics   // 关键词标签，用于检索
) {}
```

### 3.4.3 存储与检索

```java
@Component
public class SessionMemory {
    // userId → 最近 N 条摘要（按时间倒序）
    private final Map<String, Deque<SessionSummary>> store = new ConcurrentHashMap<>();
    private static final int MAX_SUMMARIES_PER_USER = 10;
    
    public void save(String userId, SessionSummary summary) {
        store.computeIfAbsent(userId, k -> new ArrayDeque<>());
        Deque<SessionSummary> deque = store.get(userId);
        deque.addFirst(summary);  // 最新的放最前
        if (deque.size() > MAX_SUMMARIES_PER_USER) {
            deque.removeLast();   // 超出上限，丢弃最旧的
        }
    }
    
    // 返回最近 N 条摘要，拼接为字符串注入 System Prompt
    public String getRecentContext(String userId, int limit) {
        Deque<SessionSummary> summaries = store.getOrDefault(userId, new ArrayDeque<>());
        return summaries.stream()
            .limit(limit)
            .map(s -> "- [" + s.createdAt() + "] " + s.summary())
            .collect(Collectors.joining("\n"));
    }
}
```

### 3.4.4 注入到上下文

```java
// 在 ContextBuilder.build() 中：
String recentContext = sessionMemory.getRecentContext(userId, 3);
if (!recentContext.isEmpty()) {
    systemPrompt += "\n\n# 近期对话记录\n" + recentContext;
}
```

注入后，System Prompt 末尾会追加：

```
# 近期对话记录
- [2026-05-24 10:30] 用户询问了 Java 21 特性，已完成搜索和计算
- [2026-05-23 15:00] 用户要求分析一段代码的性能问题，已给出优化建议
```

---

## 3.5 长期记忆详细设计

### 3.5.1 存储结构

```sql
-- 长期记忆表
CREATE TABLE long_term_memory (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id     VARCHAR(64) NOT NULL,
    content     TEXT NOT NULL,        -- 记忆内容
    keywords    VARCHAR(500),         -- 关键词，逗号分隔，用于检索
    importance  INT DEFAULT 5,        -- 重要性 1~10
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    accessed_at TIMESTAMP,            -- 最近访问时间
    access_count INT DEFAULT 0        -- 访问次数
);

CREATE INDEX idx_user_id ON long_term_memory(user_id);
```

### 3.5.2 写入时机

长期记忆的写入有两种触发方式：

**方式 A：用户主动要求**

```
用户说："记住，我喜欢用 Java 17，不要给我推荐 Java 8 的写法"
→ Agent 识别到"记住"指令
→ 写入长期记忆：{"content": "用户偏好 Java 17+，不喜欢 Java 8 写法", "importance": 8}
```

**方式 B：Agent 自动提取（进阶）**

```
每次任务完成后，Agent 判断是否有值得长期保留的信息：
- 用户明确表达的偏好
- 重要的事实（如用户的技术栈、项目背景）
- 用户纠正 Agent 错误的记录
```

### 3.5.3 检索策略

入门版本：关键词匹配

```java
public List<MemoryEntry> retrieve(String userId, String query) {
    // 从 query 中提取关键词
    String[] keywords = query.split("\\s+");
    
    // 查询包含任意关键词的记忆条目
    return memoryRepository.findByUserIdAndKeywordsContaining(userId, keywords);
}
```

进阶版本：向量相似度搜索（需要 Embedding 模型）

```
1. 把 query 转成向量（调用 Embedding API）
2. 在向量数据库中找最相似的记忆条目
3. 返回 Top-K 条
```

入门阶段**不需要实现向量搜索**，关键词匹配已经够用。

---

## 3.6 记忆系统的整体协作流程

```
新会话开始
    │
    ▼
[1] 创建工作记忆（WorkingMemory）
    │
    ▼
[2] 加载短期记忆（最近 3 条摘要）
    │
    ▼
[3] 检索长期记忆（与当前 query 相关的条目）
    │
    ▼
[4] ContextBuilder 组装：
    System Prompt + 长期记忆 + 短期记忆 + 工作记忆
    │
    ▼
[5] ReAct 循环执行
    每轮循环：工作记忆追加新消息
    │
    ▼
[6] 任务完成
    │
    ├─ 生成摘要 → 写入短期记忆
    ├─ 提取关键事实 → 写入长期记忆（可选）
    └─ 清理工作记忆
```

---

## 3.7 入门版本的简化方案

对于学习阶段，建议按以下顺序实现：

| 阶段   | 实现内容                   | 跳过内容      |
|------|------------------------|-----------|
| 第一阶段 | 工作记忆（内存 Map）           | 短期记忆、长期记忆 |
| 第二阶段 | 短期记忆（内存 Deque）         | 长期记忆      |
| 第三阶段 | 长期记忆（H2 数据库 + 关键词检索）   | 向量搜索      |
| 进阶阶段 | 向量搜索（需要 Embedding API） | —         |

**第一阶段只需要 WorkingMemory**，就能让 Agent 在一次任务中保持连贯。这已经是一个完整可用的 Agent 了。

---

## 3.8 本章核心思想总结

记忆系统的三个关键决策：

1. **分层**：不同生命周期的信息用不同的存储介质，不要把所有东西都塞进 messages
2. **摘要**：长信息变短信息，保留"结论"而非"过程"
3. **检索**：不是把所有记忆都注入，而是找**相关的**注入——这是"注意力"的体现

> 记忆系统的终极目标：让 Agent 在任何时候都能"想起"最相关的过去，而不是被无关的历史淹没。
