# 第九章 核心类设计

## 9.1 类关系总览

```
AgentController
    │ 创建 SseEmitter
    │ 调用
    ▼
AgentService
    │ 调用
    ▼
AgentLoop ──────────────────────────────────────────────────────┐
    │ 使用                                                       │
    ├─► ContextBuilder ──► SystemPromptBuilder                  │
    │       └─► WorkingMemoryStore                              │
    │       └─► SessionMemory                                   │
    │                                                           │
    ├─► LLMClient（流式调用）                                   │
    │                                                           │
    ├─► ResponseParser                                          │
    │                                                           │
    ├─► ToolRegistry ──► Tool（接口）                           │
    │                       ├─ WebSearchTool                    │
    │                       ├─ CalculatorTool                   │
    │                       └─ FileReadTool                     │
    │                                                           │
    └─► StreamEventEmitter ──► SseEmitter ──────────────────────┘
                                    │
                                    ▼ SSE 推送
                               Vue3 前端
```

---

## 9.2 核心类详细设计

### 9.2.1 Message（消息记录）

```java
package com.example.manus.agent.model;

/**
 * LLM 消息，对应 OpenAI Chat Completions API 的 message 格式
 */
public record Message(
    String role,     // system | user | assistant | tool
    String content,
    String name      // 仅 role=tool 时使用，表示工具名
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
    public static Message tool(String toolName, String content) {
        return new Message("tool", content, toolName);
    }
}
```

### 9.2.2 StreamEvent（流式事件）

```java
package com.example.manus.stream;

import java.util.Map;

public record StreamEvent(
    String sessionId,
    StreamEventType type,
    String content,
    Map<String, Object> metadata,
    long timestamp
) {
    public static StreamEvent agentStart(String sid) {
        return new StreamEvent(sid, StreamEventType.AGENT_START, null, null, now());
    }
    public static StreamEvent thinking(String sid, String thought) {
        return new StreamEvent(sid, StreamEventType.THINKING, thought, null, now());
    }
    public static StreamEvent toolCalling(String sid, String toolName, String argsJson) {
        return new StreamEvent(sid, StreamEventType.TOOL_CALLING, toolName,
            Map.of("tool", toolName, "args", argsJson), now());
    }
    public static StreamEvent toolResult(String sid, String toolName, String result) {
        return new StreamEvent(sid, StreamEventType.TOOL_RESULT, result,
            Map.of("tool", toolName), now());
    }
    public static StreamEvent token(String sid, String token) {
        return new StreamEvent(sid, StreamEventType.TOKEN, token, null, now());
    }
    public static StreamEvent done(String sid, String finalAnswer) {
        return new StreamEvent(sid, StreamEventType.AGENT_DONE, finalAnswer, null, now());
    }
    public static StreamEvent error(String sid, String message) {
        return new StreamEvent(sid, StreamEventType.ERROR, message, null, now());
    }
    private static long now() { return System.currentTimeMillis(); }
}
```

### 9.2.3 Tool（工具接口）

```java
package com.example.manus.tools;

import com.fasterxml.jackson.databind.JsonNode;

public interface Tool {
    String name();
    String description();
    String schemaJson();
    String execute(JsonNode args) throws ToolExecutionException;
}
```

### 9.2.4 AgentLoop（核心循环）

```java
package com.example.manus.agent;

@Component
@Slf4j
public class AgentLoop {

    private final LLMClient llmClient;
    private final ToolRegistry toolRegistry;
    private final ContextBuilder contextBuilder;
    private final ResponseParser responseParser;
    private final WorkingMemoryStore memoryStore;

    @Value("${agent.loop.max-steps:10}")
    private int maxSteps;

    public void run(String sessionId, String userInput, StreamEventEmitter emitter) {
        WorkingMemory memory = memoryStore.getOrCreate(sessionId);
        emitter.emit(StreamEvent.agentStart(sessionId));

        for (int step = 0; step < maxSteps; step++) {
            log.debug("Session {} step {}", sessionId, step + 1);

            // 1. 构建上下文
            List<Message> messages = contextBuilder.build(sessionId, userInput, memory.getMessages());

            // 2. 流式调用 LLM
            emitter.emit(StreamEvent.thinking(sessionId, "第 " + (step + 1) + " 步思考中..."));
            StringBuilder rawResponse = new StringBuilder();
            llmClient.streamCall(messages, token -> {
                rawResponse.append(token);
                emitter.emit(StreamEvent.token(sessionId, token));
            });

            // 3. 追加 assistant 消息到记忆
            memory.append(Message.assistant(rawResponse.toString()));

            // 4. 解析输出
            ParsedResponse parsed = responseParser.parse(rawResponse.toString());

            if (parsed.isFinalAnswer()) {
                emitter.emit(StreamEvent.done(sessionId, parsed.getContent()));
                return;
            }

            if (parsed.hasToolCall()) {
                ToolCall tc = parsed.getToolCall();
                emitter.emit(StreamEvent.toolCalling(sessionId, tc.name(), tc.argsJson()));

                String result = executeToolSafely(tc);
                emitter.emit(StreamEvent.toolResult(sessionId, tc.name(), result));

                memory.append(Message.tool(tc.name(), result));
            }

            // 检测卡死
            if (isStuck(memory.getMessages())) {
                emitter.emit(StreamEvent.error(sessionId, "Agent 陷入循环，已终止"));
                return;
            }
        }

        emitter.emit(StreamEvent.error(sessionId, "超过最大执行步数 " + maxSteps));
    }

    private String executeToolSafely(ToolCall tc) {
        try {
            return toolRegistry.execute(tc.name(), tc.args());
        } catch (Exception e) {
            return "{\"error\": \"" + e.getMessage() + "\"}";
        }
    }

    private boolean isStuck(List<Message> messages) {
        List<String> assistantMsgs = messages.stream()
            .filter(m -> "assistant".equals(m.role()))
            .map(Message::content)
            .collect(Collectors.toList());
        int n = assistantMsgs.size();
        return n >= 3
            && assistantMsgs.get(n-1).equals(assistantMsgs.get(n-2))
            && assistantMsgs.get(n-2).equals(assistantMsgs.get(n-3));
    }
}
```

### 9.2.5 ContextBuilder（上下文组装）

```java
package com.example.manus.agent;

@Component
public class ContextBuilder {

    private final SystemPromptBuilder systemPromptBuilder;
    private final WorkingMemoryStore memoryStore;
    private final SessionMemory sessionMemory;

    @Value("${agent.loop.max-messages:20}")
    private int maxMessages;

    public List<Message> build(String sessionId, String userInput, List<Message> history) {
        List<Message> messages = new ArrayList<>();

        // 1. System Prompt（含工具描述）
        String systemPrompt = systemPromptBuilder.build();

        // 2. 注入短期记忆（最近 3 条会话摘要）
        String recentContext = sessionMemory.getRecentContext(sessionId, 3);
        if (!recentContext.isBlank()) {
            systemPrompt += "\n\n# 近期对话记录\n" + recentContext;
        }
        messages.add(Message.system(systemPrompt));

        // 3. 加载工作记忆（历史消息）
        messages.addAll(history);

        // 4. 追加用户新输入
        messages.add(Message.user(userInput));

        // 5. 截断（保留 system + 最近 maxMessages 条）
        return truncate(messages);
    }

    private List<Message> truncate(List<Message> messages) {
        if (messages.size() <= maxMessages + 1) return messages;  // +1 for system
        Message system = messages.get(0);
        List<Message> recent = messages.subList(messages.size() - maxMessages, messages.size());
        List<Message> result = new ArrayList<>();
        result.add(system);
        result.addAll(recent);
        return result;
    }
}
```

### 9.2.6 ResponseParser（输出解析）

```java
package com.example.manus.agent;

@Component
public class ResponseParser {

    private static final Pattern TOOL_CALL_PATTERN =
        Pattern.compile("<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", Pattern.DOTALL);
    private static final Pattern FINAL_ANSWER_PATTERN =
        Pattern.compile("<final_answer>\\s*(.*?)\\s*</final_answer>", Pattern.DOTALL);

    private final ObjectMapper objectMapper;

    public ParsedResponse parse(String raw) {
        Matcher finalMatcher = FINAL_ANSWER_PATTERN.matcher(raw);
        if (finalMatcher.find()) {
            return ParsedResponse.finalAnswer(finalMatcher.group(1).trim());
        }

        Matcher toolMatcher = TOOL_CALL_PATTERN.matcher(raw);
        if (toolMatcher.find()) {
            try {
                JsonNode node = objectMapper.readTree(toolMatcher.group(1));
                String name = node.get("name").asText();
                JsonNode args = node.path("args");
                return ParsedResponse.toolCall(new ToolCall(name, args));
            } catch (Exception e) {
                // JSON 解析失败，当作普通文本处理
            }
        }

        return ParsedResponse.text(raw);
    }
}
```

### 9.2.7 WorkingMemory（工作记忆）

```java
package com.example.manus.memory;

public class WorkingMemory {

    private final String sessionId;
    private final List<Message> messages = new ArrayList<>();
    private final Instant createdAt = Instant.now();

    public WorkingMemory(String sessionId) {
        this.sessionId = sessionId;
    }

    public void append(Message message) {
        messages.add(message);
    }

    public List<Message> getMessages() {
        return Collections.unmodifiableList(messages);
    }

    public Instant getCreatedAt() { return createdAt; }
    public String getSessionId() { return sessionId; }
}
```

### 9.2.8 ToolRegistry（工具注册表）

```java
package com.example.manus.tools;

@Component
public class ToolRegistry {

    private final Map<String, Tool> tools;

    // Spring 自动注入所有 Tool 实现类
    public ToolRegistry(List<Tool> toolList) {
        this.tools = toolList.stream()
            .collect(Collectors.toMap(Tool::name, t -> t, (a, b) -> a, LinkedHashMap::new));
    }

    public String execute(String name, JsonNode args) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return "{\"error\": \"未知工具: " + name + "\"}";
        }
        try {
            return tool.execute(args);
        } catch (ToolExecutionException e) {
            return "{\"error\": \"" + e.getMessage() + "\"}";
        }
    }

    public Collection<Tool> getAll() {
        return Collections.unmodifiableCollection(tools.values());
    }
}
```

---

## 9.3 数据模型汇总

| 类               | 包           | 类型     | 说明                                 |
|-----------------|-------------|--------|------------------------------------|
| Message         | agent.model | record | LLM 消息（system/user/assistant/tool） |
| ToolCall        | agent.model | record | 工具调用请求（name + args）                |
| ParsedResponse  | agent.model | class  | LLM 输出解析结果                         |
| StreamEvent     | stream      | record | SSE 推送事件                           |
| StreamEventType | stream      | enum   | 事件类型枚举                             |
| WorkingMemory   | memory      | class  | 单次任务的消息历史                          |
| SessionSummary  | memory      | record | 会话摘要（短期记忆条目）                       |

---

## 9.4 配置属性类

```java
package com.example.manus.config;

@ConfigurationProperties(prefix = "agent")
@Component
public class AgentConfig {

    private Llm llm = new Llm();
    private Loop loop = new Loop();
    private Memory memory = new Memory();

    public record Llm(
        String baseUrl,
        String apiKey,
        String model,
        double temperature,
        int maxTokens,
        int timeoutSeconds
    ) {
        public Llm() {
            this("https://api.openai.com/v1", "", "gpt-4o", 0.3, 2000, 60);
        }
    }

    public record Loop(int maxSteps, int maxMessages) {
        public Loop() { this(10, 20); }
    }

    public record Memory(int sessionTtlHours, int maxSummariesPerUser) {
        public Memory() { this(2, 10); }
    }

    // getters...
}
```
