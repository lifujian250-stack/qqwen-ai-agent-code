# 第八章 项目目录结构

## 8.1 Maven 模块结构

本项目采用单模块结构（入门阶段不需要多模块），所有代码在 `ai-manus` 模块下。

```
ai-manus/
├── pom.xml
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   └── com/example/manus/
│   │   │       ├── ManusApplication.java          # Spring Boot 启动类
│   │   │       │
│   │   │       ├── api/                           # HTTP 接入层
│   │   │       │   ├── AgentController.java       # SSE 流式接口
│   │   │       │   ├── SessionController.java     # 会话管理接口
│   │   │       │   └── dto/                       # 请求/响应 DTO
│   │   │       │       ├── ChatRequest.java
│   │   │       │       ├── ChatResponse.java
│   │   │       │       └── ToolInfo.java
│   │   │       │
│   │   │       ├── agent/                         # Agent 核心层
│   │   │       │   ├── AgentService.java          # 对外服务入口
│   │   │       │   ├── AgentLoop.java             # ReAct 循环
│   │   │       │   ├── ContextBuilder.java        # 上下文组装
│   │   │       │   ├── ResponseParser.java        # LLM 输出解析
│   │   │       │   ├── SystemPromptBuilder.java   # System Prompt 生成
│   │   │       │   └── model/                     # Agent 内部模型
│   │   │       │       ├── Message.java           # 消息记录
│   │   │       │       ├── ParsedResponse.java    # 解析后的 LLM 输出
│   │   │       │       └── ToolCall.java          # 工具调用请求
│   │   │       │
│   │   │       ├── stream/                        # 流式输出层
│   │   │       │   ├── StreamEvent.java           # 事件数据结构
│   │   │       │   ├── StreamEventType.java       # 事件类型枚举
│   │   │       │   └── StreamEventEmitter.java    # 事件发射器
│   │   │       │
│   │   │       ├── memory/                        # 记忆层
│   │   │       │   ├── WorkingMemory.java         # 工作记忆（单次任务）
│   │   │       │   ├── WorkingMemoryStore.java    # 工作记忆管理器
│   │   │       │   ├── SessionMemory.java         # 短期记忆（会话摘要）
│   │   │       │   └── LongTermMemory.java        # 长期记忆（可选）
│   │   │       │
│   │   │       ├── tools/                         # 工具层
│   │   │       │   ├── Tool.java                  # 工具接口
│   │   │       │   ├── ToolRegistry.java          # 工具注册表
│   │   │       │   ├── ToolExecutionException.java
│   │   │       │   └── impl/                      # 工具实现
│   │   │       │       ├── WebSearchTool.java
│   │   │       │       ├── CalculatorTool.java
│   │   │       │       └── FileReadTool.java
│   │   │       │
│   │   │       ├── llm/                           # LLM 调用层
│   │   │       │   ├── LLMClient.java             # LLM 调用接口
│   │   │       │   └── OpenAILLMClient.java       # OpenAI 兼容实现
│   │   │       │
│   │   │       └── config/                        # 配置层
│   │   │           ├── WebConfig.java             # CORS 配置
│   │   │           ├── AgentConfig.java           # Agent 配置属性
│   │   │           └── AsyncConfig.java           # 线程池配置
│   │   │
│   │   └── resources/
│   │       ├── application.yml                    # 主配置
│   │       ├── application-dev.yml                # 开发环境配置
│   │       └── prompts/
│   │           ├── system-identity.md             # System Prompt 身份层模板
│   │           └── system-constraint.md           # System Prompt 约束层模板
│   │
│   └── test/
│       └── java/com/example/manus/
│           ├── agent/
│           │   ├── AgentLoopTest.java
│           │   └── ResponseParserTest.java
│           └── tools/
│               └── CalculatorToolTest.java
│
└── docs/                                          # 设计文档（本文档所在目录）
    ├── 01-architecture-overview.md
    ├── 02-context-engineering.md
    ├── 03-memory-system.md
    ├── 04-agent-loop-and-tools.md
    ├── 05-streaming-design.md
    ├── 06-data-flow.md
    ├── 07-api-design.md
    ├── 08-project-structure.md
    ├── 09-core-classes.md
    └── 10-implementation-roadmap.md
```

---

## 8.2 包职责说明

### 分层原则

```
api 层
  ↓ 依赖
agent 层（核心协调者）
  ↓ 依赖
stream / memory / tools / llm 层（基础能力）
```

**依赖方向只能向下**，下层不感知上层。

### 各包职责

| 包        | 职责                    | 关键约束         |
|----------|-----------------------|--------------|
| `api`    | HTTP 接入，参数校验，SSE 连接管理 | 不包含业务逻辑      |
| `agent`  | ReAct 循环，上下文组装，输出解析   | 核心业务，依赖其他所有层 |
| `stream` | 事件定义，SSE 推送封装         | 不依赖 agent 层  |
| `memory` | 三层记忆的读写               | 不依赖 agent 层  |
| `tools`  | 工具接口定义，工具注册，工具执行      | 不依赖 agent 层  |
| `llm`    | LLM API 调用，流式处理       | 不依赖 agent 层  |
| `config` | Spring 配置类            | 只做配置，不含业务逻辑  |

---

## 8.3 关键配置文件

### pom.xml 核心依赖

```xml
<dependencies>
    <!-- Spring Boot Web（含 SSE 支持） -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>

    <!-- WebClient（LLM 流式调用） -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-webflux</artifactId>
    </dependency>

    <!-- JPA + H2（长期记忆存储，可选） -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
        <groupId>com.h2database</groupId>
        <artifactId>h2</artifactId>
        <scope>runtime</scope>
    </dependency>

    <!-- Jackson（JSON 处理） -->
    <dependency>
        <groupId>com.fasterxml.jackson.core</groupId>
        <artifactId>jackson-databind</artifactId>
    </dependency>

    <!-- exp4j（计算器工具用） -->
    <dependency>
        <groupId>net.objecthunter</groupId>
        <artifactId>exp4j</artifactId>
        <version>0.4.8</version>
    </dependency>

    <!-- Lombok（减少样板代码） -->
    <dependency>
        <groupId>org.projectlombok</groupId>
        <artifactId>lombok</artifactId>
        <optional>true</optional>
    </dependency>

    <!-- 测试 -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

### Prompt 模板文件

把 System Prompt 的静态部分放在资源文件中，便于修改而不需要重新编译：

```
resources/prompts/system-identity.md:
  你是一个智能任务助手，名叫 ManusAgent...

resources/prompts/system-constraint.md:
  # 工具调用协议
  当需要调用工具时，严格按以下格式输出...
```

```java
// 在 SystemPromptBuilder 中加载
@Value("classpath:prompts/system-identity.md")
private Resource identityTemplate;

@Value("classpath:prompts/system-constraint.md")
private Resource constraintTemplate;
```

这样修改 Prompt 只需编辑 `.md` 文件，无需改 Java 代码。
