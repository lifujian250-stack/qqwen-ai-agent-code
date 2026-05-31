# 第五章 流式输出设计

## 5.1 为什么流式输出至关重要

LLM 生成一个完整回答通常需要 5~30 秒。如果等全部生成完再返回，用户体验极差。

流式输出解决两个问题：

1. **感知延迟**：用户看到第一个字的时间从 30 秒降到 1 秒
2. **过程透明**：用户能看到 Agent 在"思考什么、做什么"，而不是盯着转圈等待

---

## 5.2 流式的两个维度

很多人以为流式只是"LLM 逐字输出"，Agent 的流式实际上有两个维度：

```
维度一：过程流式（Process Streaming）
  Agent 每执行一个步骤，立刻推送给前端

  用户看到：
  [思考中] 我需要先搜索相关信息...
  [调用工具] web_search("Java 21 features")
  [工具返回] 找到 5 条结果
  [生成回答] 根据搜索结果...

维度二：Token 流式（Token Streaming）
  LLM 生成文字时，逐 token 推送

  用户看到打字机效果：
  根|据|搜|索|结|果|，|Java|21|的|主|要|特|性|...
```

两个维度叠加，才是完整的流式体验。

---

## 5.3 技术方案：SSE（Server-Sent Events）

### 5.3.1 SSE 协议基础

SSE 是 HTTP 协议的扩展，服务端可以持续向客户端推送数据：

```
HTTP Response Headers:
  Content-Type: text/event-stream
  Cache-Control: no-cache
  Connection: keep-alive

Response Body（持续追加）:
  data: {"type":"THINKING","content":"正在分析任务..."}\n\n
  data: {"type":"TOOL_CALLING","content":"web_search"}\n\n
  data: {"type":"TOKEN","content":"根"}\n\n
  data: {"type":"TOKEN","content":"据"}\n\n
  data: {"type":"DONE"}\n\n
```

每条消息以 `data: ` 开头，以 `\n\n` 结尾。

### 5.3.2 为什么选 SSE 而非 WebSocket

| 对比项       | SSE                | WebSocket         |
|-----------|--------------------|-------------------|
| 通信方向      | 服务端 → 客户端（单向）      | 双向                |
| 协议        | 标准 HTTP            | 独立协议，需握手升级        |
| 自动重连      | 浏览器原生支持            | 需手动实现             |
| Spring 支持 | SseEmitter（内置，零配置） | 需 STOMP 或 WebFlux |
| 负载均衡      | 标准 HTTP，天然支持       | 需要粘性会话            |
| 实现复杂度     | 低                  | 中高                |

Agent 场景中，用户发起请求后，主要是服务端持续向客户端推送执行过程，**完全是单向的**，SSE 是最合适的选择。

---

## 5.4 事件模型设计

### 5.4.1 事件类型枚举

```java
public enum StreamEventType {
    AGENT_START,    // Agent 开始处理请求
    THINKING,       // Agent 正在思考（显示推理过程）
    TOOL_CALLING,   // 即将调用工具
    TOOL_RESULT,    // 工具返回结果
    TOKEN,          // LLM 输出的一个 token（打字机效果）
    AGENT_DONE,     // Agent 完成任务
    ERROR           // 发生错误
}
```

### 5.4.2 事件数据结构

```java
public record StreamEvent(
    String sessionId,
    StreamEventType type,
    String content,
    Map<String, Object> metadata,  // 附加信息（工具名、步骤数等）
    long timestamp
) {
    // 工厂方法，简化创建
    public static StreamEvent agentStart(String sessionId) {
        return new StreamEvent(sessionId, AGENT_START, null, null, now());
    }

    public static StreamEvent thinking(String sessionId, String thought) {
        return new StreamEvent(sessionId, THINKING, thought, null, now());
    }

    public static StreamEvent toolCalling(String sessionId, String toolName, JsonNode args) {
        Map<String, Object> meta = Map.of("tool", toolName, "args", args.toString());
        return new StreamEvent(sessionId, TOOL_CALLING, toolName, meta, now());
    }

    public static StreamEvent toolResult(String sessionId, String toolName, String result) {
        Map<String, Object> meta = Map.of("tool", toolName);
        return new StreamEvent(sessionId, TOOL_RESULT, result, meta, now());
    }

    public static StreamEvent token(String sessionId, String token) {
        return new StreamEvent(sessionId, TOKEN, token, null, now());
    }

    public static StreamEvent done(String sessionId, String finalAnswer) {
        return new StreamEvent(sessionId, AGENT_DONE, finalAnswer, null, now());
    }

    public static StreamEvent error(String sessionId, String message) {
        return new StreamEvent(sessionId, ERROR, message, null, now());
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
```

### 5.4.3 前端接收的 JSON 格式

```json
// THINKING 事件
{"sessionId":"s1","type":"THINKING","content":"我需要先搜索相关信息","timestamp":1716634597000}

// TOOL_CALLING 事件
{"sessionId":"s1","type":"TOOL_CALLING","content":"web_search","metadata":{"tool":"web_search","args":"{\"query\":\"Java 21\"}"},"timestamp":1716634598000}

// TOKEN 事件（高频，每个 token 一条）
{"sessionId":"s1","type":"TOKEN","content":"根","timestamp":1716634600000}

// AGENT_DONE 事件
{"sessionId":"s1","type":"AGENT_DONE","content":"Java 21 的主要特性包括...","timestamp":1716634605000}
```

---

## 5.5 后端流式架构

### 5.5.1 StreamEventEmitter（核心组件）

```java
/**
 * 流式事件发射器
 * 职责：解耦 AgentLoop（事件生产者）和 SseEmitter（事件消费者）
 * 设计模式：观察者模式
 */
public class StreamEventEmitter {

    private final SseEmitter sseEmitter;
    private final ObjectMapper objectMapper;

    public StreamEventEmitter(SseEmitter sseEmitter, ObjectMapper objectMapper) {
        this.sseEmitter = sseEmitter;
        this.objectMapper = objectMapper;
    }

    public void emit(StreamEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            sseEmitter.send(
                SseEmitter.event()
                    .data(json)
                    .id(String.valueOf(event.timestamp()))
            );
        } catch (IOException e) {
            // 客户端断开连接，忽略后续事件
        }
    }

    public void complete() {
        sseEmitter.complete();
    }

    public void error(Throwable t) {
        sseEmitter.completeWithError(t);
    }
}
```

**为什么要有这个中间层？**

AgentLoop 不应该直接依赖 SseEmitter（Spring 的 HTTP 层概念）。通过 StreamEventEmitter 解耦后：

- AgentLoop 只知道"发射事件"，不关心事件怎么传输
- 测试时可以用 mock 的 StreamEventEmitter，不需要真实 HTTP 连接
- 未来换成 WebSocket 或消息队列，只需修改 StreamEventEmitter

### 5.5.2 AgentController（SSE 端点）

```java
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentService agentService;
    private final ObjectMapper objectMapper;

    // 异步线程池（不占用 Tomcat 线程）
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * SSE 流式接口
     * GET /api/agent/stream?sessionId=xxx&input=用户输入
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestParam String sessionId,
            @RequestParam String input) {

        // 超时设置：5 分钟（Agent 任务可能较长）
        SseEmitter emitter = new SseEmitter(5 * 60 * 1000L);

        StreamEventEmitter streamEmitter = new StreamEventEmitter(emitter, objectMapper);

        // 异步执行 Agent 循环，不阻塞 HTTP 线程
        executor.submit(() -> {
            try {
                agentService.run(sessionId, input, streamEmitter);
            } catch (Exception e) {
                streamEmitter.error(e);
            } finally {
                streamEmitter.complete();
            }
        });

        // 客户端断开时的清理
        emitter.onCompletion(() -> log.info("SSE completed: {}", sessionId));
        emitter.onTimeout(() -> {
            log.warn("SSE timeout: {}", sessionId);
            emitter.complete();
        });

        return emitter;
    }
}
```

**关键点：为什么用虚拟线程（Virtual Thread）？**

Java 21 引入了虚拟线程（`Executors.newVirtualThreadPerTaskExecutor()`）。Agent 任务会有大量 I/O 等待（调用 LLM API、工具
API），虚拟线程在 I/O 等待时自动挂起，不占用系统线程，可以轻松支持数千并发 Agent 任务。

### 5.5.3 LLM 流式调用

LLM API 支持流式返回（SSE 格式），每次返回一个 token：

```java
@Component
public class LLMClient {

    private final WebClient webClient;

    @Value("${agent.llm.api-key}")
    private String apiKey;

    @Value("${agent.llm.base-url}")
    private String baseUrl;

    /**
     * 流式调用 LLM
     * @param messages      消息历史
     * @param tokenCallback 每收到一个 token 时的回调
     * @return              完整的 LLM 输出文本
     */
    public String streamCall(List<Message> messages, Consumer<String> tokenCallback) {
        // 构建请求体（OpenAI 兼容格式）
        Map<String, Object> requestBody = Map.of(
            "model", "gpt-4o",
            "messages", messages,
            "stream", true,
            "temperature", 0.3
        );

        StringBuilder fullResponse = new StringBuilder();

        // 使用 WebClient 接收 SSE 流
        webClient.post()
            .uri(baseUrl + "/chat/completions")
            .header("Authorization", "Bearer " + apiKey)
            .bodyValue(requestBody)
            .retrieve()
            .bodyToFlux(String.class)  // 每行一个 SSE 数据
            .filter(line -> line.startsWith("data: ") && !line.equals("data: [DONE]"))
            .map(line -> line.substring(6))  // 去掉 "data: " 前缀
            .map(this::extractToken)         // 从 JSON 中提取 token
            .filter(token -> token != null && !token.isEmpty())
            .doOnNext(token -> {
                fullResponse.append(token);
                tokenCallback.accept(token);  // 回调，触发 SSE 推送给前端
            })
            .blockLast();  // 等待流结束

        return fullResponse.toString();
    }

    private String extractToken(String jsonLine) {
        // 解析 OpenAI 流式响应格式
        // {"choices":[{"delta":{"content":"根"}}]}
        try {
            JsonNode node = objectMapper.readTree(jsonLine);
            return node.at("/choices/0/delta/content").asText("");
        } catch (Exception e) {
            return "";
        }
    }
}
```

---

## 5.6 前端 SSE 接收设计（Vue3）

### 5.6.1 EventSource 使用

```javascript
// composables/useAgentStream.js
import { ref } from 'vue'

export function useAgentStream() {
    const thinking = ref('')
    const output = ref('')
    const toolCalls = ref([])
    const isRunning = ref(false)
    const error = ref(null)

    function startStream(sessionId, userInput) {
        isRunning.value = true
        thinking.value = ''
        output.value = ''
        toolCalls.value = []
        error.value = null

        const url = `/api/agent/stream?sessionId=${sessionId}&input=${encodeURIComponent(userInput)}`
        const eventSource = new EventSource(url)

        eventSource.onmessage = (event) => {
            const data = JSON.parse(event.data)
            handleEvent(data)
        }

        eventSource.onerror = (e) => {
            error.value = '连接中断'
            isRunning.value = false
            eventSource.close()
        }

        function handleEvent(data) {
            switch (data.type) {
                case 'THINKING':
                    thinking.value += data.content + '\n'
                    break

                case 'TOOL_CALLING':
                    toolCalls.value.push({
                        name: data.content,
                        args: data.metadata?.args,
                        status: 'running'
                    })
                    break

                case 'TOOL_RESULT':
                    const last = toolCalls.value[toolCalls.value.length - 1]
                    if (last) {
                        last.result = data.content
                        last.status = 'done'
                    }
                    break

                case 'TOKEN':
                    output.value += data.content  // 打字机效果
                    break

                case 'AGENT_DONE':
                    isRunning.value = false
                    eventSource.close()
                    break

                case 'ERROR':
                    error.value = data.content
                    isRunning.value = false
                    eventSource.close()
                    break
            }
        }
    }

    return { thinking, output, toolCalls, isRunning, error, startStream }
}
```

### 5.6.2 Vue3 组件结构

```vue
<!-- AgentChat.vue -->
<template>
  <div class="agent-chat">
    <!-- 输入区 -->
    <div class="input-area">
      <textarea v-model="userInput" placeholder="输入你的任务..." />
      <button @click="submit" :disabled="isRunning">发送</button>
    </div>

    <!-- 思考过程（可折叠） -->
    <details v-if="thinking" class="thinking-panel">
      <summary>思考过程</summary>
      <pre>{{ thinking }}</pre>
    </details>

    <!-- 工具调用列表 -->
    <div v-if="toolCalls.length" class="tool-calls">
      <div v-for="call in toolCalls" :key="call.name" class="tool-call">
        <span class="tool-name">{{ call.name }}</span>
        <span class="tool-status" :class="call.status">{{ call.status }}</span>
      </div>
    </div>

    <!-- 输出区（Markdown 渲染） -->
    <div class="output" v-html="renderedOutput" />
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { marked } from 'marked'
import { useAgentStream } from './composables/useAgentStream'

const userInput = ref('')
const { thinking, output, toolCalls, isRunning, startStream } = useAgentStream()

const renderedOutput = computed(() => marked(output.value))

function submit() {
    if (!userInput.value.trim()) return
    startStream('session-' + Date.now(), userInput.value)
}
</script>
```

---

## 5.7 流式输出的注意事项

### 5.7.1 背压问题

如果 Agent 产生事件的速度远快于前端消费速度（如网络慢），SSE 会自动缓冲。Spring 的 SseEmitter 内部有缓冲队列，一般不需要手动处理。

### 5.7.2 连接断开重连

EventSource 在连接断开时会自动重连（浏览器原生行为）。但 Agent 任务是有状态的，重连后需要恢复状态。

入门版本的简单处理：

```javascript
// 重连时，服务端检查 sessionId 对应的任务是否还在运行
// 如果已完成，立即发送 AGENT_DONE 事件
// 如果还在运行，继续推送后续事件
```

### 5.7.3 TOKEN 事件的频率

LLM 每秒可能产生 20~50 个 token，每个 token 都发一条 SSE 消息会有大量小包。

优化方案：批量发送

```java
// 每 50ms 或积累 5 个 token，批量发送一次
// 而不是每个 token 立即发送
```

入门阶段不需要优化，直接逐 token 发送即可。

---

## 5.8 本章核心思想总结

流式输出的本质是**事件驱动架构**：

```
Agent 内部：每个关键节点 → 产生事件
事件传输：SSE 推送到前端
前端：根据事件类型更新 UI
```

三个关键设计决策：

1. **事件模型统一**：所有推送数据用同一个 StreamEvent 结构，前端只需一个 switch 处理所有情况
2. **解耦生产和消费**：AgentLoop 不直接操作 SseEmitter，通过 StreamEventEmitter 解耦
3. **异步执行**：Agent 循环在独立线程运行，不阻塞 HTTP 线程

> 流式输出不只是技术问题，更是产品问题：
> 让用户"看见" Agent 在思考，比让用户"等待"结果，体验差异是质的飞跃。
