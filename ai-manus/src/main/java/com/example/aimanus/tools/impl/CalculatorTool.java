package com.example.aimanus.tools.impl;

import com.example.aimanus.tools.Tool;
import com.fasterxml.jackson.databind.JsonNode;
import net.objecthunter.exp4j.Expression;
import net.objecthunter.exp4j.ExpressionBuilder;
import org.springframework.stereotype.Component;

/**
 * 计算器工具：执行数学表达式计算。
 * <p>
 * 使用 exp4j 库，支持：加减乘除、幂运算、括号、常用数学函数（sin/cos/sqrt 等）。
 * 这是最简单的工具实现，适合入门学习。
 */
@Component
public class CalculatorTool implements Tool {

    @Override
    public String name() {
        return "calculator";
    }

    @Override
    public String description() {
        return "执行数学表达式计算。支持加减乘除、幂运算(^)、括号、sqrt/sin/cos 等函数。";
    }

    @Override
    public String schemaJson() {
        return """
                {
                  "expression": "string，数学表达式，如 '(3+5)*2' 或 'sqrt(16)'"
                }
                """;
    }

    @Override
    public String execute(JsonNode args) {
        // 从 LLM 传入的参数中取 expression 字段
        JsonNode exprNode = args.get("expression");
        if (exprNode == null || exprNode.asText().isBlank()) {
            return "{\"error\": \"缺少参数 expression\"}";
        }

        String expression = exprNode.asText().trim();
        try {
            Expression exp = new ExpressionBuilder(expression).build();
            double result = exp.evaluate();
            // 如果结果是整数，去掉小数点
            if (result == Math.floor(result) && !Double.isInfinite(result)) {
                return "{\"result\": " + (long) result + ", \"expression\": \"" + expression + "\"}";
            }
            return "{\"result\": " + result + ", \"expression\": \"" + expression + "\"}";
        } catch (Exception e) {
            return "{\"error\": \"表达式解析失败: " + e.getMessage() + "\"}";
        }
    }
}
