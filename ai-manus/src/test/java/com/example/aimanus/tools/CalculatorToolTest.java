package com.example.aimanus.tools;

import com.example.aimanus.tools.impl.CalculatorTool;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CalculatorTool 单元测试。
 */
class CalculatorToolTest {

    private final CalculatorTool tool = new CalculatorTool();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void basicCalculation() throws Exception {
        var args = mapper.readTree("{\"expression\": \"(3+5)*2\"}");
        String result = tool.execute(args);
        assertTrue(result.contains("\"result\": 16"));
    }

    @Test
    void missingExpression() throws Exception {
        var args = mapper.readTree("{}");
        String result = tool.execute(args);
        assertTrue(result.contains("error"));
    }

    @Test
    void invalidExpression() throws Exception {
        var args = mapper.readTree("{\"expression\": \"abc+xyz\"}");
        String result = tool.execute(args);
        assertTrue(result.contains("error"));
    }
}
