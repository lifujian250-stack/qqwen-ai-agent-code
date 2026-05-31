package com.example.aimanus.agent;

import com.example.aimanus.tools.Tool;
import com.example.aimanus.tools.ToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;

/**
 * System Prompt 构建器：动态生成 LLM 的系统指令。
 * <p>
 * System Prompt 是 Agent 的"操作系统"，决定了 Agent 的：
 * - 角色定位（它是谁）
 * - 可用能力（有哪些工具）
 * - 行为规范（怎么思考、怎么输出）
 * <p>
 * 工具描述部分是动态生成的，新增工具后 System Prompt 自动包含它。
 */
@Component
@RequiredArgsConstructor
public class SystemPromptBuilder {

    private final ToolRegistry toolRegistry;

    /**
     * 构建完整的 System Prompt。
     * 结构：身份层 + 能力层（动态工具列表）+ 约束层
     */
    public String build() {
        StringBuilder sb = new StringBuilder();

        // ── 身份层：定义 Agent 的角色和行为准则 ──────────────────
        sb.append("""
                # 角色
                你是一个智能任务助手，名叫 ManusAgent。
                你能够分析用户的复杂请求，将其分解为多个步骤，并通过调用工具来逐步完成任务。
                
                # 行为准则
                1. 在每次行动前，先用 <thinking> 标签写出你的推理过程
                2. 优先使用工具获取真实信息，不要编造事实
                3. 如果信息不足，主动调用工具补全
                4. 任务完成后，用 <final_answer> 标签输出最终结果
                
                """);

        // ── 能力层：动态生成工具列表 ─────────────────────────────
        // 从 ToolRegistry 读取所有已注册工具，生成 Markdown 格式的描述
        // 这样新增工具时，System Prompt 自动更新，无需手动修改
        Collection<Tool> tools = toolRegistry.getAll();
        if (!tools.isEmpty()) {
            sb.append("# 可用工具\n");
            sb.append("你有以下工具可以调用：\n\n");
            for (Tool tool : tools) {
                sb.append("## 工具：").append(tool.name()).append("\n");
                sb.append("描述：").append(tool.description()).append("\n");
                sb.append("参数 Schema：\n```json\n").append(tool.schemaJson().trim()).append("\n```\n\n");
            }
        }

        // ── 约束层：定义输出协议和终止条件 ──────────────────────
        sb.append("""
                # 工具调用协议
                当需要调用工具时，严格按以下格式输出（JSON 必须合法）：
                
                <tool_call>
                {"name": "工具名", "args": {参数对象}}
                </tool_call>
                
                输出 tool_call 后立即停止，等待工具返回结果。
                每次只调用一个工具。
                
                # 思考引导
                每次回复前，用 <thinking> 标签写出推理过程：
                - 当前目标是什么？
                - 已知信息够用吗？
                - 下一步应该做什么？
                
                # 任务完成
                当任务完成时，输出：
                
                <final_answer>
                最终回答内容（使用 Markdown 格式）
                </final_answer>
                
                注意：每次最多调用一个工具，调用后等待结果再继续。
                """);

        return sb.toString();
    }
}
