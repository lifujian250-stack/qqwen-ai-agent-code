package com.example.aimanus.stream;

/**
 * SSE 推送的事件类型枚举。
 * 前端根据 type 字段决定如何渲染。
 */
public enum StreamEventType {
    AGENT_START,   // Agent 开始处理，前端可显示 loading
    THINKING,      // Agent 步骤提示（"第N步思考中..."）
    REASONING,     // LLM 内部思考 token（reasoning_content，qwen3 等模型的思维链）
    TOOL_CALLING,  // 即将调用工具，前端显示工具调用动画
    TOOL_RESULT,   // 工具返回结果，前端更新工具调用状态
    TOKEN,         // LLM 输出的一个 token，前端追加到输出区（打字机效果）
    AGENT_DONE,    // 任务完成，前端关闭 EventSource
    ERROR          // 发生错误，前端显示错误信息并关闭连接
}
