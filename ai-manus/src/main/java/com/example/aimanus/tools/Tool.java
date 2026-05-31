package com.example.aimanus.tools;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 工具接口，所有工具都必须实现此接口。
 * <p>
 * 设计模式：策略模式
 * 每个工具是一个独立的策略，ToolRegistry 是上下文
 * 新增工具只需创建实现类并加 @Component，无需修改其他代码
 * <p>
 * 工具的返回值是字符串（通常是 JSON），因为 LLM 只能读文本。
 */
public interface Tool {

    /**
     * 工具名称，LLM 在 tool_call 中用这个名字调用
     */
    String name();

    /**
     * 工具描述，注入到 System Prompt，让 LLM 知道什么时候用这个工具
     */
    String description();

    /**
     * 参数 Schema（JSON 格式字符串），告诉 LLM 怎么传参。
     * 示例：{"query": "string，搜索关键词，必填"}
     */
    String schemaJson();

    /**
     * 执行工具逻辑。
     *
     * @param args LLM 传入的参数（Jackson JsonNode，对应 tool_call 中的 args 字段）
     * @return 执行结果字符串，建议用 JSON 格式，LLM 会读取这个结果继续推理
     */
    String execute(JsonNode args);
}
