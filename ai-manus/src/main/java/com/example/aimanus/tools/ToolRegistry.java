package com.example.aimanus.tools;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 工具注册表，管理所有可用工具。
 * <p>
 * Spring 启动时会自动把所有实现了 Tool 接口的 Bean 注入进来（List<Tool>），
 * 无需手动注册，新增工具只需加 @Component 即可。
 */
@Slf4j
@Component
public class ToolRegistry {

    // 用 LinkedHashMap 保持注册顺序，System Prompt 中工具列表顺序稳定
    private final Map<String, Tool> tools;

    public ToolRegistry(List<Tool> toolList) {
        this.tools = toolList.stream()
                .collect(Collectors.toMap(
                        Tool::name,
                        t -> t,
                        (a, b) -> a,          // 同名工具保留第一个
                        LinkedHashMap::new
                ));
        log.info("Registered tools: {}", tools.keySet());
    }

    /**
     * 执行工具调用。
     * 工具执行失败时返回错误 JSON，而不是抛异常——
     * 这样 LLM 能读到错误信息，自主决定如何处理（换工具/重试/告知用户）。
     */
    public String execute(String name, JsonNode args) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return "{\"error\": \"未知工具: " + name + "，可用工具: " + tools.keySet() + "\"}";
        }
        try {
            log.debug("Executing tool: {} with args: {}", name, args);
            String result = tool.execute(args);
            log.debug("Tool {} result: {}", name, result);
            return result;
        } catch (Exception e) {
            log.warn("Tool {} execution failed: {}", name, e.getMessage());
            return "{\"error\": \"工具 " + name + " 执行失败: " + e.getMessage() + "\"}";
        }
    }

    public Collection<Tool> getAll() {
        return Collections.unmodifiableCollection(tools.values());
    }
}
