# 第六章 数据流全景图

## 6.1 一次完整请求的端到端时序

下图展示从用户点击发送到收到最终结果的完整数据流：

```
Vue3 前端          AgentController      AgentService        AgentLoop
    │                    │                   │                  │
    │ GET /stream        │                   │                  │
    │ ?sessionId=s1      │                   │                  │
    │ &input=用户输入    │                   │                  │
    │──────────────────► │                   │                  │
    │                    │ new SseEmitter     │                  │
    │                    │ executor.submit()  │                  │
    │                    │──────────────────► │                  │
    │                    │                   │ run(s1, input)   │
    │                    │                   │─────────────────►│
    │                    │                   │                  │
    │◄── SSE 连接建立 ───│                   │                  │
    │                    │                   │                  │
    │                    │                   │                  │ emit(AGENT_START)
    │◄─────────────────────────────────────────────────────────│
    │                    │                   │                  │
    │                    │                   │                  │ loadMemory(s1)
    │                    │                   │                  │──────────────►
    │                    │                   │                  │◄── messages ──
    │                    │                   │                  │
    │                    │                   │                  │ buildContext()
    │                    │                   │                  │
    │                    │                   │                  │ emit(THINKING)
    │◄─────────────────────────────────────────────────────────│
    │ {type:THINKING}    │                   │                  │
    │                    │                   │                  │
    │                    │                   │                  │ llmClient.streamCall()
    │                    │                   │                  │──────────────────────► LLM API
    │                    │                   │                  │
    │                    │                   │                  │◄── token "根" ─────────
    │                    │                   │                  │ emit(TOKEN, "根")
    │◄─────────────────────────────────────────────────────────│
    │ {type:TOKEN,"根"}  │                   │                  │
    │                    │                   │                  │◄── token "据" ─────────
    │                    │                   │                  │ emit(TOKEN, "据")
    │◄─────────────────────────────────────────────────────────│
    │                    │                   │                  │
    │                    │                   │                  │◄── <tool_call>{"name":"web_search"...}
    │                    │                   │                  │
    │                    │                   │                  │ parse → ToolCall
    │                    │                   │                  │ emit(TOOL_CALLING)
    │◄─────────────────────────────────────────────────────────│
    │ {type:TOOL_CALLING}│                   │                  │
    │                    │                   │                  │
    │                    │                   │                  │ toolRegistry.execute()
    │                    │                   │                  │──────────────────────► WebSearchTool
    │                    │                   │                  │◄── {"results":[...]} ──
    │                    │                   │                  │
    │                    │                   │                  │ emit(TOOL_RESULT)
    │◄─────────────────────────────────────────────────────────│
    │ {type:TOOL_RESULT} │                   │                  │
    │                    │                   │                  │
    │                    │                   │                  │ memory.append(toolResult)
    │                    │                   │                  │ 继续下一轮循环
    │                    │                   │                  │
    │                    │                   │                  │ llmClient.streamCall() (第2轮)
    │                    │                   │                  │──────────────────────► LLM API
    │                    │                   │                  │◄── tokens... ──────────
    │                    │                   │                  │◄── <final_answer>... ──
    │                    │                   │                  │
    │                    │                   │                  │ emit(TOKEN) × N（打字机）
    │◄─────────────────────────────────────────────────────────│
    │                    │                   │                  │
    │                    │                   │                  │ emit(AGENT_DONE)
    │◄─────────────────────────────────────────────────────────│
    │ {type:AGENT_DONE}  │                   │                  │
    │ eventSource.close()│                   │                  │
    │                    │                   │                  │ saveSessionSummary()
    │                    │                   │                  │ cleanupWorkingMemory()
    │                    │                   │ sseEmitter.complete()
    │                    │◄──────────────────│                  │
```

---

## 6.2 数据在各层之间的转换

```
用户输入（字符串）
    │
    ▼ ContextBuilder.build()
List<Message>（OpenAI 格式）
    │
    ▼ LLMClient.streamCall()
原始 LLM 输出（字符串流）
    │
    ▼ ResponseParser.parse()
ParsedResponse（结构化：tool_call / final_answer / text）
    │
    ├─ tool_call ──► ToolRegistry.execute() ──► 工具结果（字符串）
    │                                               │
    │                                               ▼ Message.tool()
    │                                           追加到 WorkingMemory
    │
    └─ final_answer ──► StreamEvent.done() ──► SSE 推送 ──► 前端渲染
```

---

## 6.3 并发模型

```
Tomcat 线程池（处理 HTTP 请求）
    │
    │ 接收 GET /stream 请求
    │ 创建 SseEmitter（立即返回，不阻塞）
    │
    ▼
虚拟线程池（执行 Agent 任务）
    │
    │ AgentLoop.run()
    │   ├─ 调用 LLM API（I/O 等待，虚拟线程挂起）
    │   ├─ 调用工具 API（I/O 等待，虚拟线程挂起）
    │   └─ 通过 SseEmitter 推送事件（写入 HTTP 响应缓冲区）
    │
    ▼
Tomcat I/O 线程（异步写出 SSE 数据）
    │
    ▼
前端 EventSource（接收 SSE 事件）
```

**关键点**：Tomcat 线程只负责接收请求和写出响应，Agent 的耗时逻辑在虚拟线程中执行，互不阻塞。

---

## 6.4 错误传播路径

```
工具执行异常
    │
    ▼ executeToolSafely() 捕获
返回错误 JSON 字符串给 LLM
    │
    ▼ LLM 读到错误，决定如何处理
继续循环（换工具/重试/告知用户）

LLM API 调用异常
    │
    ▼ LLMClient 抛出异常
AgentLoop 捕获
    │
    ▼ emitter.emit(StreamEvent.error(...))
    │
    ▼ SSE 推送 ERROR 事件
    │
    ▼ 前端显示错误信息，关闭连接

超过 MAX_STEPS
    │
    ▼ AgentLoop 退出循环
emitter.emit(StreamEvent.error("超过最大步数"))
```

---

## 6.5 会话隔离

每个 sessionId 对应独立的：

- WorkingMemory（消息历史）
- SseEmitter（SSE 连接）
- 虚拟线程（执行上下文）

不同 session 之间完全隔离，互不影响。

```
session-001 ──► WorkingMemory-001 ──► SseEmitter-001 ──► 用户A的浏览器
session-002 ──► WorkingMemory-002 ──► SseEmitter-002 ──► 用户B的浏览器
session-003 ──► WorkingMemory-003 ──► SseEmitter-003 ──► 用户A的另一个标签页
```
