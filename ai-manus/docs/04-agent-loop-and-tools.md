# 第四章 Agent 循环与工具系统

## 4.1 ReAct 模式：Agent 的思维框架

ReAct = **Re**asoning + **Act**ing，是目前最主流的 Agent 执行模式。

### 4.1.1 核心思想

传统 LLM 调用：`用户问 → LLM 答`（一次性，无法使用工具）

ReAct 模式：

```
用户问
  → LLM 思考（Reasoning）：我需要什么信息？
  → LLM 行动（Acting）：调用工具获取信息
  → LLM 观察（Observing）：工具返回了什么？
  → LLM 思考：信息够了吗？任务完成了吗？
  → 循环，直到任务完成
```

**为什么需要循环？**

因为复杂任务无法一步完成。"帮我分析这个 CSV 文件并生成报告"需要：

1. 读取文件
2. 分析数据
3. 生成图表描述
4. 撰写报告

每一步都依赖上一步的结果，必须迭代执行。

### 4.1.2 ReAct 循环的状态机

```
                    ┌─────────────────┐
                    │   INITIALIZED   │
                    │  (初始化完成)    │
                    └────────┬────────┘
                             │ 开始循环
                             ▼
                    ┌─────────────────┐
              ┌────►│    THINKING     │◄────────────────┐
              │     │  (调用 LLM)     │                 │
              │     └────────┬────────┘                 │
              │              │ 解析 LLM 输出             │
              │              ▼                          │
              │     ┌─────────────────┐                 │
              │     │   DISPATCHING   │                 │
              │     │  (判断下一步)   │                 │
              │     └──┬──────────┬───┘                 │
              │        │          │                     │
              │  发现   │          │ 发现                │
              │ tool_call│         │ final_answer        │
              │        ▼          ▼                     │
              │  ┌──────────┐  ┌──────────┐             │
              │  │ TOOL_    │  │ COMPLETED│             │
              │  │ CALLING  │  │ (任务完成)│             │
              │  └────┬─────┘  └──────────┘             │
              │       │ 工具执行完毕                     │
              │       ▼                                 │
              │  ┌──────────┐                           │
              └──│ OBSERVING│                           │
                 │(处理结果) │───────────────────────────┘
                 └──────────┘  追加结果到消息历史，继续循环

              超过 MAX_STEPS → ERROR 状态
```

---

## 4.2 AgentLoop 详细设计

### 4.2.1 核心流程代码结构

```java
@Component
public class AgentLoop {

    private final LLMClient llmClient;
    private final ToolRegistry toolRegistry;
    private final ContextBuilder contextBuilder;
    private final ResponseParser responseParser;
    private final WorkingMemoryStore memoryStore;

    private static final int MAX_STEPS = 10;

    /**
     * 执行 ReAct 循环
     * @param sessionId  会话 ID
     * @param userInput  用户输入
     * @param emitter    流式事件发射器（每个关键节点推送事件）
     */
    public void run(String sessionId, String userInput, StreamEventEmitter emitter) {
        WorkingMemory memory = memoryStore.getOrCreate(sessionId);

        emitter.emit(StreamEvent.agentStart(sessionId));

        for (int step = 0; step < MAX_STEPS; step++) {

            // ── Step 1: 构建上下文 ──────────────────────────────
            List<Message> messages = contextBuilder.build(sessionId, userInput, memory.getMessages());

            // ── Step 2: 调用 LLM（流式）────────────────────────
            emitter.emit(StreamEvent.thinking("正在思考第 " + (step + 1) + " 步..."));
            String rawResponse = llmClient.streamCall(messages, token -> {
                emitter.emit(StreamEvent.token(token));
            });

            // ── Step 3: 把 LLM 回复加入工作记忆 ────────────────
            memory.append(Message.assistant(rawResponse));

            // ── Step 4: 解析 LLM 输出 ───────────────────────────
            ParsedResponse parsed = responseParser.parse(rawResponse);

            if (parsed.isFinalAnswer()) {
                // 任务完成
                emitter.emit(StreamEvent.done(parsed.getFinalAnswer()));
                return;
            }

            if (parsed.hasToolCall()) {
                // ── Step 5: 执行工具 ─────────────────────────────
                ToolCall toolCall = parsed.getToolCall();
                emitter.emit(StreamEvent.toolCalling(toolCall.name(), toolCall.args()));

                String toolResult = executeToolSafely(toolCall);
                emitter.emit(StreamEvent.toolResult(toolCall.name(), toolResult));

                // ── Step 6: 把工具结果加入工作记忆 ──────────────
                memory.append(Message.tool(toolCall.name(), toolResult));
                // 继续下一轮循环
            } else {
                // LLM 输出了普通文本（既没有 tool_call 也没有 final_answer）
                // 继续循环，让 LLM 继续推理
            }
        }

        // 超过最大步数
        emitter.emit(StreamEvent.error("超过最大执行步数 " + MAX_STEPS));
    }

    private String executeToolSafely(ToolCall toolCall) {
        try {
            return toolRegistry.execute(toolCall.name(), toolCall.args());
        } catch (Exception e) {
            // 工具执行失败，返回错误信息给 LLM，让它决定如何处理
            return "{\"error\": \"工具执行失败: " + e.getMessage() + "\"}";
        }
    }
}
```

### 4.2.2 ResponseParser 设计

LLM 的输出是纯文本，需要解析出结构化信息：

```java
public class ResponseParser {

    // 匹配 <tool_call>...</tool_call>
    private static final Pattern TOOL_CALL_PATTERN =
        Pattern.compile("<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", Pattern.DOTALL);

    // 匹配 <final_answer>...</final_answer>
    private static final Pattern FINAL_ANSWER_PATTERN =
        Pattern.compile("<final_answer>\\s*(.*?)\\s*</final_answer>", Pattern.DOTALL);

    public ParsedResponse parse(String rawResponse) {
        // 优先检查 final_answer
        Matcher finalMatcher = FINAL_ANSWER_PATTERN.matcher(rawResponse);
        if (finalMatcher.find()) {
            return ParsedResponse.finalAnswer(finalMatcher.group(1));
        }

        // 检查 tool_call
        Matcher toolMatcher = TOOL_CALL_PATTERN.matcher(rawResponse);
        if (toolMatcher.find()) {
            String json = toolMatcher.group(1);
            ToolCall toolCall = parseToolCall(json);
            return ParsedResponse.toolCall(toolCall);
        }

        // 普通文本
        return ParsedResponse.text(rawResponse);
    }

    private ToolCall parseToolCall(String json) {
        // 用 Jackson 解析 {"name": "xxx", "args": {...}}
        ObjectMapper mapper = new ObjectMapper();
        JsonNode node = mapper.readTree(json);
        String name = node.get("name").asText();
        JsonNode args = node.get("args");
        return new ToolCall(name, args);
    }
}
```

**为什么用 XML 标签而不是 JSON Function Calling？**

| 方案                      | 优点             | 缺点           |
|-------------------------|----------------|--------------|
| XML 标签（本项目）             | 所有 LLM 通用，便于学习 | 需要自己解析       |
| OpenAI Function Calling | 结构化，解析简单       | 绑定特定 API，不通用 |

学习阶段用 XML 标签，能让你理解底层原理；生产环境可以换成 Function Calling。

---

## 4.3 工具系统设计

### 4.3.1 Tool 接口

```java
public interface Tool {

    /** 工具名称，LLM 用这个名字调用 */
    String name();

    /** 工具描述，注入到 System Prompt */
    String description();

    /** 参数 Schema（JSON 格式），告诉 LLM 怎么传参 */
    String schemaJson();

    /**
     * 执行工具
     * @param args  LLM 传入的参数（Jackson JsonNode）
     * @return      执行结果（字符串，会被 LLM 读取）
     */
    String execute(JsonNode args) throws ToolExecutionException;
}
```

**设计要点**：

- `execute` 返回字符串，因为 LLM 只能读文本
- 结果建议用 JSON 格式，便于 LLM 解析
- 抛出 `ToolExecutionException` 而非通用 Exception，便于上层区分处理

### 4.3.2 ToolRegistry

```java
@Component
public class ToolRegistry {

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    // Spring 自动注入所有 Tool 实现
    public ToolRegistry(List<Tool> toolList) {
        toolList.forEach(t -> tools.put(t.name(), t));
    }

    public String execute(String name, JsonNode args) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return "{\"error\": \"未知工具: " + name + "\"}";
        }
        return tool.execute(args);
    }

    public Collection<Tool> getAll() {
        return tools.values();
    }
}
```

**关键设计**：利用 Spring 的依赖注入，所有实现了 `Tool` 接口的 Bean 会自动注册到 ToolRegistry。新增工具只需创建一个
`@Component` 类，无需修改 ToolRegistry。

### 4.3.3 内置工具实现示例

#### WebSearchTool

```java
@Component
public class WebSearchTool implements Tool {

    @Value("${agent.tools.search.api-key}")
    private String apiKey;

    @Override
    public String name() { return "web_search"; }

    @Override
    public String description() {
        return "搜索互联网获取实时信息。适用于：最新新闻、技术文档、事实查询。";
    }

    @Override
    public String schemaJson() {
        return """
            {
              "query": "string，搜索关键词，必填"
            }
            """;
    }

    @Override
    public String execute(JsonNode args) {
        String query = args.get("query").asText();
        // 调用搜索 API（如 Serper、Tavily、Bing Search）
        // 返回 JSON 格式的搜索结果
        return searchApi.search(query);
    }
}
```

#### CalculatorTool

```java
@Component
public class CalculatorTool implements Tool {

    @Override
    public String name() { return "calculator"; }

    @Override
    public String description() {
        return "执行数学表达式计算。支持：加减乘除、幂运算、括号。";
    }

    @Override
    public String schemaJson() {
        return """
            {
              "expression": "string，数学表达式，如 '(3+5)*2'"
            }
            """;
    }

    @Override
    public String execute(JsonNode args) {
        String expression = args.get("expression").asText();
        // 使用 exp4j 或 JavaScript 引擎计算
        double result = evaluate(expression);
        return "{\"result\": " + result + "}";
    }
}
```

### 4.3.4 工具设计原则

| 原则   | 说明                             |
|------|--------------------------------|
| 单一职责 | 每个工具只做一件事                      |
| 幂等性  | 相同输入总是返回相同输出（查询类工具）            |
| 快速失败 | 参数错误立即返回错误信息，不要静默失败            |
| 结果可读 | 返回 LLM 能理解的文本，避免二进制数据          |
| 超时控制 | 每个工具调用设置超时（如 10 秒），防止 Agent 卡死 |

---

## 4.4 工具调用的完整时序

```
AgentLoop                LLM              ToolRegistry         Tool
    │                     │                    │                 │
    │── build context ──► │                    │                 │
    │                     │                    │                 │
    │◄── stream tokens ───│                    │                 │
    │  (含 <tool_call>)   │                    │                 │
    │                     │                    │                 │
    │── parse tool_call   │                    │                 │
    │                     │                    │                 │
    │── emit TOOL_CALLING event                │                 │
    │                     │                    │                 │
    │────────────────────────── execute(name, args) ──────────► │
    │                     │                    │                 │
    │◄───────────────────────────────────────── result ─────────│
    │                     │                    │                 │
    │── emit TOOL_RESULT event                 │                 │
    │                     │                    │                 │
    │── append tool result to memory           │                 │
    │                     │                    │                 │
    │── next loop iteration                    │                 │
    │── build context (含工具结果) ──────────► │                 │
    │                     │                    │                 │
```

---

## 4.5 错误处理策略

### 4.5.1 工具执行失败

```
工具执行失败时，不要让 Agent 崩溃。
把错误信息作为工具结果返回给 LLM：

{"error": "网络超时，无法完成搜索"}

LLM 会读到这个错误，然后决定：
- 换一个工具
- 换一个搜索词重试
- 告知用户无法完成
```

### 4.5.2 LLM 输出格式错误

```
LLM 有时会输出格式不规范的 tool_call（如 JSON 缺少引号）。

处理策略：
1. 先尝试严格解析
2. 失败则尝试宽松解析（正则提取关键字段）
3. 仍失败则把原始输出追加到消息历史，
   加一条 user 消息："你的工具调用格式有误，请重新输出"
   继续循环，让 LLM 自我纠正
```

### 4.5.3 无限循环防护

```java
// 双重保护：
// 1. MAX_STEPS 限制循环次数
// 2. 检测重复行为（连续 3 次调用相同工具+相同参数 → 强制终止）

private boolean isStuck(List<Message> history) {
    if (history.size() < 6) return false;
    // 检查最近 3 次 assistant 消息是否完全相同
    List<String> recentAssistant = history.stream()
        .filter(m -> "assistant".equals(m.role()))
        .map(Message::content)
        .collect(Collectors.toList());
    int size = recentAssistant.size();
    if (size >= 3) {
        return recentAssistant.get(size-1).equals(recentAssistant.get(size-2))
            && recentAssistant.get(size-2).equals(recentAssistant.get(size-3));
    }
    return false;
}
```

---

## 4.6 本章核心思想总结

1. **ReAct 循环是 Agent 的心跳**：每一轮循环 = 一次思考 + 一次行动 + 一次观察
2. **工具是 Agent 的手脚**：LLM 只能输出文字，工具让它能影响真实世界
3. **错误是信息，不是终止**：工具失败的结果也要告诉 LLM，让它自主决策如何应对
4. **循环必须有终止条件**：MAX_STEPS 和卡死检测是生产环境的必备保障

> Agent 的"智能"不在于 LLM 有多强，而在于循环设计得多好——
> 好的循环让 LLM 能从错误中恢复，从工具结果中学习，最终完成任务。
