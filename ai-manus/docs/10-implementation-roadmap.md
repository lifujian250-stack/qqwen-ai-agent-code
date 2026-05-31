# 第十章 分阶段实现路径

## 10.1 总体策略

不要试图一次性实现所有功能。按"最小可运行版本"逐步迭代：

```
阶段1：能调通 LLM API
  ↓
阶段2：能执行工具（无循环）
  ↓
阶段3：ReAct 循环（同步，无流式）
  ↓
阶段4：SSE 流式输出
  ↓
阶段5：会话记忆
  ↓
阶段6：Vue3 前端
```

每个阶段结束后，系统都是**可运行、可测试**的。

---

## 10.2 阶段一：LLM 调用（1~2天）

**目标**：写一个 Spring Boot 接口，能调用 LLM API 并返回回复。

**需要实现的类**：

- `LLMClient`：封装 HTTP 调用，支持流式和非流式
- `AgentController`：一个简单的 POST 接口，接收 input，返回 LLM 回复

**验证方式**：

```bash
curl -X POST http://localhost:8080/api/agent/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"test","input":"你好"}'
```

能收到 LLM 的回复即为成功。

**关键学习点**：

- WebClient 的基本用法
- OpenAI 兼容 API 的请求/响应格式
- 如何从 application.yml 读取配置

---

## 10.3 阶段二：工具系统（1天）

**目标**：实现 Tool 接口和 ToolRegistry，至少实现一个 CalculatorTool。

**需要实现的类**：

- `Tool` 接口
- `ToolRegistry`
- `CalculatorTool`
- `SystemPromptBuilder`（把工具描述注入 System Prompt）

**验证方式**：

```java
// 单元测试
CalculatorTool tool = new CalculatorTool();
String result = tool.execute(objectMapper.readTree("{\"expression\":\"(3+5)*2\"}"));
assert result.equals("{\"result\":16.0}");
```

**关键学习点**：

- 策略模式（Tool 接口）
- Spring 的自动注入（List<Tool> 注入到 ToolRegistry）
- 如何动态生成 System Prompt

---

## 10.4 阶段三：ReAct 循环（2~3天）

**目标**：实现完整的 ReAct 循环，但先用同步方式（不流式）。

**需要实现的类**：

- `Message`、`ToolCall`、`ParsedResponse`（数据模型）
- `ResponseParser`（解析 LLM 输出）
- `ContextBuilder`（组装上下文）
- `WorkingMemory` + `WorkingMemoryStore`
- `AgentLoop`（核心循环）

**验证方式**：

```bash
curl -X POST http://localhost:8080/api/agent/chat \
  -d '{"sessionId":"s1","input":"计算 (100+200)*3 等于多少"}'
```

Agent 应该：

1. 思考需要用计算器
2. 调用 calculator 工具
3. 返回最终答案 900

**关键学习点**：

- ReAct 循环的状态机
- 正则解析 LLM 输出
- 消息历史的组织方式

---

## 10.5 阶段四：SSE 流式输出（1~2天）

**目标**：把阶段三的同步 Agent 改造为流式，用户能实时看到执行过程。

**需要实现的类**：

- `StreamEvent`、`StreamEventType`（事件模型）
- `StreamEventEmitter`（事件发射器）
- 修改 `AgentController`：新增 `/stream` SSE 接口
- 修改 `AgentLoop`：在关键节点 emit 事件
- 修改 `LLMClient`：支持流式调用（逐 token 回调）

**验证方式**：
用浏览器或 curl 测试 SSE：

```bash
curl -N "http://localhost:8080/api/agent/stream?sessionId=s1&input=计算100加200"
```

应该看到持续输出的 SSE 事件流。

**关键学习点**：

- Spring SseEmitter 的使用
- 虚拟线程（Java 21）
- WebClient 流式响应处理
- 事件驱动架构

---

## 10.6 阶段五：会话记忆（1天）

**目标**：实现短期记忆，让 Agent 在多轮对话中保持连贯。

**需要实现的类**：

- `SessionMemory`（短期记忆，存会话摘要）
- 修改 `ContextBuilder`：注入短期记忆
- 修改 `AgentService`：任务完成后生成摘要并保存

**验证方式**：

```
第一次对话：问 "我叫张三"
第二次对话：问 "我叫什么名字？"
Agent 应该回答 "你叫张三"
```

**关键学习点**：

- 摘要生成（调用 LLM 压缩历史）
- 记忆注入的时机
- 会话 TTL 管理

---

## 10.7 阶段六：Vue3 前端（2~3天）

**目标**：实现一个简洁的前端界面，接收 SSE 并展示 Agent 执行过程。

**需要实现的组件**：

- `AgentChat.vue`：主界面
- `useAgentStream.js`：SSE 接收逻辑（Composable）
- `ThinkingPanel.vue`：思考过程展示（可折叠）
- `ToolCallList.vue`：工具调用列表
- `OutputPanel.vue`：最终输出（Markdown 渲染）

**验证方式**：
在浏览器中完整体验一次 Agent 任务，能看到：

1. 思考过程实时显示
2. 工具调用动画
3. 最终答案打字机效果

**关键学习点**：

- EventSource API
- Vue3 Composition API
- Markdown 渲染（marked.js）

---

## 10.8 各阶段的 Git 提交建议

```
feat: 阶段1 - LLM API 调用基础
feat: 阶段2 - 工具系统（Tool接口 + CalculatorTool）
feat: 阶段3 - ReAct循环（同步版本）
feat: 阶段4 - SSE流式输出
feat: 阶段5 - 会话记忆
feat: 阶段6 - Vue3前端
```

每个阶段一个 commit，方便回溯和对比。

---

## 10.9 常见问题预判

| 问题             | 原因                                     | 解决方案                         |
|----------------|----------------------------------------|------------------------------|
| LLM 不调用工具      | System Prompt 工具描述不清晰                  | 加示例（few-shot），明确调用格式         |
| tool_call 解析失败 | LLM 输出格式不规范                            | 加宽松解析逻辑，或在 Prompt 中加强格式约束    |
| SSE 连接立即断开     | 没有设置 `Content-Type: text/event-stream` | 检查 `produces` 配置             |
| Agent 无限循环     | LLM 一直输出 tool_call                     | 检查 MAX_STEPS 配置，加卡死检测        |
| 上下文超长报错        | 消息历史没有截断                               | 检查 ContextWindowManager 是否生效 |
| 前端收不到 SSE      | CORS 配置问题                              | 检查 WebConfig 的 CORS 设置       |

---

## 10.10 进阶方向（完成基础版后）

完成以上 6 个阶段后，你已经有了一个完整可用的 Agent。进阶方向：

| 方向         | 内容                     | 难度   |
|------------|------------------------|------|
| 长期记忆       | H2 数据库 + 关键词检索         | ★★   |
| 向量搜索       | Embedding API + 向量数据库  | ★★★  |
| 多工具并发      | 一轮循环调用多个工具             | ★★   |
| 任务规划       | 先生成执行计划，再按计划执行         | ★★★  |
| 多 Agent 协作 | 主 Agent 分配子任务给专门 Agent | ★★★★ |
| 持久化会话      | Redis 存储工作记忆           | ★★   |
| 工具权限控制     | 用户确认危险操作               | ★★   |

建议按顺序来，不要跳跃。每个进阶方向都建立在前一个的基础上。

---

## 10.11 学习资源推荐

| 资源                | 内容                                      | 用途            |
|-------------------|-----------------------------------------|---------------|
| OpenAI API 文档     | Chat Completions、Function Calling       | 理解 LLM API 格式 |
| ReAct 论文（2022）    | ReAct: Synergizing Reasoning and Acting | 理解 ReAct 思想来源 |
| LangChain 源码      | Agent、Memory、Tool 实现                    | 参考成熟实现        |
| Spring WebFlux 文档 | WebClient、SSE                           | 理解响应式流        |
| jManus 源码         | 本项目的参考实现                                | 对比学习          |

---

## 10.12 本文档总结

你现在拥有一份完整的 Agent 系统设计方案，涵盖：

1. **上下文工程**：四层结构、System Prompt 设计、窗口管理
2. **记忆系统**：工作记忆、短期记忆、长期记忆的分层设计
3. **Agent 循环**：ReAct 状态机、工具系统、错误处理
4. **流式输出**：事件模型、SSE 推送、前后端协作
5. **数据流**：端到端时序、并发模型、错误传播
6. **API 设计**：接口规范、配置管理
7. **项目结构**：包划分、依赖管理
8. **核心类**：关键类的字段、方法、关系
9. **实现路径**：6 个阶段，从最小可运行到完整版

> 最重要的一句话：
> **Agent 的本质是"上下文工程 + 循环决策"。**
> 掌握了这两点，你就掌握了 Agent 开发的核心。
