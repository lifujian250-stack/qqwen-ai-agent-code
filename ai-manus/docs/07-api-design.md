# 第七章 API 设计

## 7.1 接口总览

| 方法     | 路径                               | 说明                 |
|--------|----------------------------------|--------------------|
| GET    | /api/agent/stream                | 流式执行 Agent 任务（SSE） |
| POST   | /api/agent/chat                  | 同步执行（非流式，调试用）      |
| GET    | /api/session/{sessionId}/history | 获取会话消息历史           |
| DELETE | /api/session/{sessionId}         | 清除会话               |
| GET    | /api/tools                       | 获取可用工具列表           |

---

## 7.2 核心接口详细设计

### 7.2.1 流式执行接口

```
GET /api/agent/stream

Query Parameters:
  sessionId  string  必填  会话ID，前端生成（如 UUID）
  input      string  必填  用户输入的任务描述

Response:
  Content-Type: text/event-stream
  
  持续推送 StreamEvent JSON，直到 AGENT_DONE 或 ERROR

示例请求：
  GET /api/agent/stream?sessionId=550e8400-e29b-41d4-a716&input=帮我搜索Java21新特性

示例响应流：
  data: {"type":"AGENT_START","sessionId":"550e...","timestamp":1716634597000}
  
  data: {"type":"THINKING","content":"用户需要搜索Java21特性，我应该使用web_search工具","timestamp":1716634597100}
  
  data: {"type":"TOOL_CALLING","content":"web_search","metadata":{"tool":"web_search","args":"{\"query\":\"Java 21 features\"}"},"timestamp":1716634597200}
  
  data: {"type":"TOOL_RESULT","content":"{\"results\":[\"Virtual Threads\",\"Pattern Matching\"]}","metadata":{"tool":"web_search"},"timestamp":1716634598000}
  
  data: {"type":"TOKEN","content":"Java","timestamp":1716634599000}
  data: {"type":"TOKEN","content":" 21","timestamp":1716634599050}
  
  data: {"type":"AGENT_DONE","content":"Java 21 的主要特性包括...","timestamp":1716634605000}
```

### 7.2.2 同步执行接口（调试用）

```
POST /api/agent/chat

Request Body:
{
  "sessionId": "string",
  "input": "string"
}

Response:
{
  "sessionId": "string",
  "answer": "string",       // 最终回答
  "steps": [                // 执行步骤列表
    {
      "type": "THINKING",
      "content": "..."
    },
    {
      "type": "TOOL_CALLING",
      "toolName": "web_search",
      "args": {...},
      "result": "..."
    }
  ],
  "totalSteps": 3,
  "durationMs": 5230
}
```

### 7.2.3 会话历史接口

```
GET /api/session/{sessionId}/history

Response:
{
  "sessionId": "string",
  "messages": [
    {
      "role": "user",
      "content": "帮我搜索Java21新特性",
      "timestamp": 1716634597000
    },
    {
      "role": "assistant",
      "content": "<thinking>...</thinking><tool_call>...</tool_call>",
      "timestamp": 1716634597100
    },
    {
      "role": "tool",
      "name": "web_search",
      "content": "{\"results\":[...]}",
      "timestamp": 1716634598000
    }
  ],
  "messageCount": 6
}
```

---

## 7.3 错误响应规范

所有接口的错误响应统一格式：

```json
{
  "code": "TOOL_EXECUTION_FAILED",
  "message": "工具 web_search 执行失败：网络超时",
  "sessionId": "550e8400-...",
  "timestamp": 1716634597000
}
```

SSE 接口的错误通过 ERROR 事件推送：

```
data: {"type":"ERROR","content":"超过最大执行步数 10","timestamp":1716634620000}
```

---

## 7.4 CORS 配置

前端（Vue3 开发服务器 localhost:5173）调用后端（localhost:8080）需要配置 CORS：

```java
@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
            .allowedOrigins("http://localhost:5173")
            .allowedMethods("GET", "POST", "DELETE")
            .allowedHeaders("*");
    }
}
```

---

## 7.5 配置项设计

`application.yml` 的核心配置：

```yaml
agent:
  llm:
    base-url: https://api.openai.com/v1   # LLM API 地址（支持 OpenAI 兼容接口）
    api-key: ${LLM_API_KEY}               # 从环境变量读取，不写死
    model: gpt-4o
    temperature: 0.3
    max-tokens: 2000
    timeout-seconds: 60

  loop:
    max-steps: 10                          # ReAct 循环最大步数
    max-messages: 20                       # 上下文保留消息数

  memory:
    session-ttl-hours: 2                   # 工作记忆 TTL
    max-summaries-per-user: 10             # 短期记忆最大条数

  tools:
    search:
      enabled: true
      api-key: ${SEARCH_API_KEY}
      provider: serper                     # serper / tavily / bing

spring:
  mvc:
    async:
      request-timeout: 300000              # SSE 超时 5 分钟
```
