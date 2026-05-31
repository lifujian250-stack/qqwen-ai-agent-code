# 第二章 上下文工程设计

## 2.1 为什么上下文工程是核心

LLM 本质上是一个**无状态的纯函数**：

```
output = LLM(input_context)
```

它不记得你昨天问过什么，也不知道今天的对话历史。每次调用 LLM，都需要把**所有它需要知道的信息**塞进 `input_context`。

> **上下文工程（Context Engineering）的核心命题**：
> 在有限的 token 预算内，组织出最有助于 LLM 做出正确决策的输入。

这是 Agent 开发中**最重要的工程能力**。同一个 LLM，给它好的上下文就是聪明助手，给它糟糕的上下文就是胡言乱语。

---

## 2.2 上下文的四层结构

我们把 LLM 的输入上下文，从语义上划分为四层：

```
┌─────────────────────────────────────────────────────┐
│  Layer 1：身份层（Identity）│
│  "你是谁，你的目标是什么"                           │
│  内容：角色设定、行为准则                           │
│  位置：System Prompt 开头                           │
│  长度：100~300 tokens                               │
├─────────────────────────────────────────────────────┤
│  Layer 2：能力层（Capability）│
│  "你有哪些工具，怎么用"                             │
│  内容：工具列表、参数 Schema、调用格式              │
│  位置：System Prompt 中段                           │
│  长度：500~2000 tokens（随工具数量增长）            │
├─────────────────────────────────────────────────────┤
│  Layer 3：约束层（Constraint）                      │
│  "你应该怎么思考，输出什么格式"                     │
│  内容：输出协议、思考链引导、终止条件               │
│  位置：System Prompt 末尾                           │
│  长度：200~500 tokens                               │
├─────────────────────────────────────────────────────┤
│  Layer 4：状态层（State）                           │
│  "现在的任务是什么，已经做了什么"                   │
│  内容：用户输入、历史消息、工具结果                 │
│  位置：messages 数组                                │
│  长度：动态增长，需要管理                           │
└─────────────────────────────────────────────────────┘
```

**关键洞察**：

- 前三层是**静态**的，由 ContextBuilder 在 Agent 启动时构建一次
- 第四层是**动态**的，每轮循环都在追加内容

---

## 2.3 System Prompt 的完整设计

System Prompt 是 Agent 的"操作系统"，决定了 Agent 的所有行为基线。

### 2.3.1 模板结构

```
# 角色
你是一个智能任务助手，名叫 ManusAgent。
你能够分析用户的复杂请求，将其分解为多个步骤，
并通过调用工具来逐步完成任务。

# 行为准则
1. 在每次行动前，先用 <thinking> 标签写出你的推理过程
2. 优先使用工具获取真实信息，不要编造事实
3. 如果信息不足，主动调用工具补全
4. 任务完成后，用 <final_answer> 标签输出最终结果

# 可用工具
你有以下工具可以调用：

## 工具 1：web_search
描述：搜索互联网获取实时信息
参数 Schema:
{
  "query": "string，搜索关键词，必填"
}
使用场景：当需要查找最新信息、新闻、技术文档时

## 工具 2：calculator
描述：执行数学表达式计算
参数 Schema:
{
  "expression": "string，数学表达式，必填"
}
使用场景：当需要精确计算时

## 工具 3：file_read
描述：读取本地文件内容
参数 Schema:
{
  "path": "string，文件绝对路径，必填",
  "max_lines": "integer，最多读取行数，默认 100"
}

# 工具调用协议
当需要调用工具时，严格按以下格式输出：

<tool_call>
{
  "name": "工具名",
  "args": {参数对象}
}
</tool_call>

调用后停止输出，等待工具返回结果。
你将在下一次对话中收到结果，然后继续推理。

# 思考引导
在每次回复中，先用 <thinking> 标签包裹你的推理过程：
- 当前目标是什么？
- 已知信息够用吗？
- 下一步应该做什么？

# 终止条件
当你认为任务已完成，输出：

<final_answer>
最终回答内容（Markdown 格式）
</final_answer>

注意：每次最多调用一个工具，调用后等待结果再继续。
```

### 2.3.2 为什么这样设计

| 设计点                | 原因                           |
|--------------------|------------------------------|
| 角色明确               | 让 LLM 进入特定的"人格状态"，输出更稳定      |
| 工具用 Markdown 列表    | LLM 训练时见过大量 Markdown 文档，理解最好 |
| 工具调用用 XML 标签       | 比纯 JSON 更易于正则解析，且对 LLM 友好    |
| 强制 thinking 标签     | 显式触发 Chain-of-Thought，提升推理质量 |
| 强制 final_answer 标签 | 让"任务完成"信号可程序化检测              |
| 限制每次一个工具           | 避免并发工具调用带来的状态管理复杂度           |

### 2.3.3 System Prompt 的代码生成

```java
public class SystemPromptBuilder {
    
    private final ToolRegistry toolRegistry;
    
    public String build() {
        StringBuilder sb = new StringBuilder();
        
        // Layer 1：身份层
        sb.append(IDENTITY_TEMPLATE);
        
        // Layer 2：能力层（动态，根据已注册工具生成）
        sb.append("\n# 可用工具\n");
        for (Tool tool : toolRegistry.getAll()) {
            sb.append(formatToolDescription(tool));
        }
        
        // Layer 3：约束层
        sb.append(CONSTRAINT_TEMPLATE);
        
        return sb.toString();
    }
    
    private String formatToolDescription(Tool tool) {
        // 生成工具的 Markdown 描述
        return String.format(
            "## 工具：%s\n描述：%s\n参数 Schema:\n```json\n%s\n```\n\n",
            tool.name(),
            tool.description(),
            tool.schemaJson()
        );
    }
}
```

**思想**：System Prompt 不是写死的字符串，而是从工具注册表**动态生成**。新增工具时，只需注册到 ToolRegistry，System Prompt
自动包含它的描述——这是"显式优于隐式"的体现。

---

## 2.4 消息历史的组织

`messages` 数组是 Agent 的"短期记忆"，OpenAI 兼容协议中每条消息有以下角色：

| Role      | 含义      | 谁产生                               |
|-----------|---------|-----------------------------------|
| system    | 系统指令    | 由 SystemPromptBuilder 生成          |
| user      | 用户输入    | 用户原始请求                            |
| assistant | LLM 的回复 | LLM 生成的文本（含 thinking、tool_call 等） |
| tool      | 工具执行结果  | 由 Agent 在调用工具后注入                  |

### 2.4.1 一次完整任务的消息序列示例

```
[
  {
    "role": "system",
    "content": "你是一个智能任务助手...（完整 System Prompt）"
  },
  {
    "role": "user",
    "content": "帮我搜索 Java 21 的新特性，并计算从发布到现在过了多少天"
  },
  {
    "role": "assistant",
    "content": "<thinking>用户有两个任务：1)搜索 Java 21 特性 2)计算时间差。先搜索。</thinking>\n<tool_call>{\"name\":\"web_search\",\"args\":{\"query\":\"Java 21 features\"}}</tool_call>"
  },
  {
    "role": "tool",
    "name": "web_search",
    "content": "{\"results\":[\"Virtual Threads\",\"Pattern Matching for switch\",\"Sequenced Collections\"]}"
  },
  {
    "role": "assistant",
    "content": "<thinking>已获得 Java 21 特性。现在计算时间差，Java 21 发布于 2023-09-19。</thinking>\n<tool_call>{\"name\":\"calculator\",\"args\":{\"expression\":\"days_between('2023-09-19','today')\"}}</tool_call>"
  },
  {
    "role": "tool",
    "name": "calculator",
    "content": "{\"result\":815}"
  },
  {
    "role": "assistant",
    "content": "<final_answer>Java 21 的主要新特性包括...，距今已发布 815 天。</final_answer>"
  }
]
```

### 2.4.2 关键观察

1. **每轮循环 = 一个 assistant 消息 + 一个 tool 消息**（除最后一轮）
2. **assistant 的 content 包含 thinking 标签**——这是给 LLM 看的，下次调用时它会读到自己的思考过程，保持推理连贯
3. **tool 消息的 content 是字符串**——工具结果序列化为 JSON 字符串，LLM 自己解析

---

## 2.5 上下文窗口管理

### 2.5.1 问题

随着对话进行，messages 数组越来越长。LLM 有 token 上限：

| 模型                | 上下文窗口 |
|-------------------|-------|
| GPT-4o            | 128k  |
| Claude 3.5 Sonnet | 200k  |
| 通义 Qwen Max       | 32k   |
| DeepSeek-V3       | 64k   |

超过窗口会报错或截断。即使没超过，过长的上下文也会：

- 增加成本（按 token 计费）
- 降低响应速度
- 稀释关键信息（"针在干草堆里"问题）

### 2.5.2 三种管理策略

#### 策略 A：硬截断（最简单）

```
保留：System Prompt + 最近 N 条消息
丢弃：早期消息

实现：
if (messages.size() > MAX_MESSAGES) {
    keep = messages.subList(messages.size() - MAX_MESSAGES, messages.size());
    messages = [systemMessage] + keep;
}
```

**优点**：实现简单，无额外 LLM 调用
**缺点**：丢失早期信息，可能影响任务连贯性
**适用**：入门版本，单轮任务为主

#### 策略 B：摘要压缩（推荐）

```
当 messages 超过阈值：
1. 取出前面 K 条要丢弃的消息
2. 调用 LLM 生成摘要："以下对话发生了什么：{messages}"
3. 用一条 summary 消息替换它们

压缩前：
  [system, user, assistant, tool, assistant, tool, ..., user, ..., 当前]
                  └────── 早期 30 条 ──────┘

压缩后：
  [system, summary, user, ..., 当前]
            └ "用户先后询问了 X、Y，已搜索到 A、B 信息"
```

**优点**：保留关键信息，token 占用大幅降低
**缺点**：需要额外 LLM 调用，摘要质量影响下游
**适用**：长会话场景

#### 策略 C：重要性过滤（进阶）

```
给每条消息打重要性分：
- 用户原始请求：10 分（绝不丢）
- 工具调用结果：8 分
- LLM 的 final_answer：7 分
- LLM 中间 thinking：3 分
- 重复内容：1 分

按分数从低到高丢弃，直到 token 数符合预算
```

**优点**：精细控制
**缺点**：需要打分逻辑，复杂度高
**适用**：生产环境优化

### 2.5.3 入门版本的选择

**第一阶段**：使用策略 A（硬截断），保留最近 20 条消息。

```java
public class ContextWindowManager {
    private static final int MAX_MESSAGES = 20;
    
    public List<Message> truncate(List<Message> messages) {
        if (messages.size() <= MAX_MESSAGES) {
            return messages;
        }
        
        Message system = messages.get(0);
        List<Message> recent = messages.subList(
            messages.size() - MAX_MESSAGES + 1,
            messages.size()
        );
        
        List<Message> result = new ArrayList<>();
        result.add(system);
        result.addAll(recent);
        return result;
    }
}
```

后续可平滑升级到策略 B。

---

## 2.6 ContextBuilder 的设计

ContextBuilder 是上下文工程的**总装车间**，负责把所有信息组装成最终的 LLM 输入。

### 2.6.1 职责

```
输入：
  - sessionId
  - 用户当前输入
  - 工作记忆中的消息历史
  - （可选）从长期记忆检索到的相关条目

处理：
  1. 调用 SystemPromptBuilder 生成 system 消息
  2. 加载消息历史
  3. 应用 ContextWindowManager 截断
  4. 追加用户新输入
  5. （可选）注入长期记忆为 system 消息附加段

输出：
  完整的 List<Message>，可直接发给 LLMClient
```

### 2.6.2 类设计

```java
public class ContextBuilder {
    
    private final SystemPromptBuilder systemPromptBuilder;
    private final ContextWindowManager windowManager;
    private final LongTermMemory longTermMemory;  // 可选
    
    public List<Message> build(String sessionId, 
                                String userInput,
                                List<Message> history) {
        List<Message> messages = new ArrayList<>();
        
        // 1. System Prompt
        String systemPrompt = systemPromptBuilder.build();
        
        // 2. 注入长期记忆（如果启用）
        if (longTermMemory != null) {
            String memorySection = longTermMemory.retrieve(userInput);
            if (memorySection != null && !memorySection.isEmpty()) {
                systemPrompt += "\n\n# 用户历史信息\n" + memorySection;
            }
        }
        messages.add(Message.system(systemPrompt));
        
        // 3. 加载历史
        messages.addAll(history);
        
        // 4. 追加用户新输入
        messages.add(Message.user(userInput));
        
        // 5. 截断
        return windowManager.truncate(messages);
    }
}
```

---

## 2.7 提示词工程的注意事项

### 2.7.1 易踩的坑

| 坑              | 表现                | 解决方案                                |
|----------------|-------------------|-------------------------------------|
| 工具描述模糊         | LLM 调用工具时参数错误     | 在描述中加示例                             |
| 输出格式不稳定        | 解析 tool_call 时常失败 | 在 System Prompt 中明示格式 + few-shot 示例 |
| 工具过多           | LLM 选择困难          | 控制在 5~10 个，分组介绍                     |
| 上下文过长          | LLM 忽略中间内容        | 重要信息放开头或结尾                          |
| 没有 thinking 引导 | 决策质量差             | 强制 `<thinking>` 标签                  |

### 2.7.2 调试技巧

1. **打印完整 Context**：每次调用 LLM 前打日志，把完整 messages 写入文件
2. **保留 raw 输出**：LLM 的原始输出和解析后结果都存下来
3. **A/B 对比**：尝试不同的 System Prompt，观察任务成功率变化
4. **Token 计数**：用 tokenizer 计算每个部分的 token 数，找到可优化点

### 2.7.3 推荐的可调参数

| 参数             | 入门默认值 | 说明                  |
|----------------|-------|---------------------|
| temperature    | 0.3   | Agent 决策需要稳定，温度不宜过高 |
| max_tokens     | 2000  | 单次输出长度上限            |
| MAX_MESSAGES   | 20    | 上下文保留消息数            |
| MAX_LOOP_STEPS | 10    | ReAct 循环最大轮数        |

---

## 2.8 本章核心思想总结

> **上下文工程的本质**：把"无状态的 LLM"包装成"有状态的 Agent"，靠的是每次调用前精心组装上下文。

记住三句话：

1. **System Prompt 是 Agent 的人格**——决定它的行为基线
2. **Messages 是 Agent 的短期记忆**——决定它在当前任务中的连贯性
3. **窗口管理是 Agent 的注意力**——决定它能"记住"多久

掌握了上下文工程，你就掌握了 Agent 开发的 70%。

下一章我们讨论：当短期记忆不够用时，如何用更结构化的方式让 Agent 拥有"长期记忆"。
