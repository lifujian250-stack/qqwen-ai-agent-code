package com.example.aimanus.tools.impl;

import com.example.aimanus.tools.Tool;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * 网络搜索工具（桩实现）。
 * <p>
 * 真实实现需要接入搜索 API（如 Serper、Tavily、Bing Search API）。
 * 这里提供一个桩实现，返回模拟数据，让整个 Agent 流程可以跑通。
 * <p>
 * 接入真实搜索 API 的步骤：
 * 1. 在 application.yaml 中配置 agent.tools.search.api-key
 * 2. 注入 api-key，用 WebClient 调用搜索 API
 * 3. 解析响应，返回 JSON 格式的搜索结果
 */
@Component
public class WebSearchTool implements Tool {

    @Override
    public String name() {
        return "web_search";
    }

    @Override
    public String description() {
        return "搜索互联网获取实时信息。适用于：最新新闻、技术文档、事实查询。";
    }

    @Override
    public String schemaJson() {
        return """
                {
                  "query": "string，搜索关键词，必填"
                }
                """;
    }

    @Override
    public String execute(JsonNode args) {
        JsonNode queryNode = args.get("query");
        if (queryNode == null || queryNode.asText().isBlank()) {
            return "{\"error\": \"缺少参数 query\"}";
        }

        String query = queryNode.asText();

        // TODO: 替换为真实搜索 API 调用
        // 示例（Serper API）：
        // POST https://google.serper.dev/search
        // Headers: X-API-KEY: {api-key}
        // Body: {"q": "{query}"}

        // 桩实现：返回模拟数据，让流程可以跑通
        return """
                {
                  "query": "%s",
                  "results": [
                    {"title": "搜索结果1（模拟）", "snippet": "这是关于 %s 的模拟搜索结果，请替换为真实搜索 API。"},
                    {"title": "搜索结果2（模拟）", "snippet": "真实使用时请在 WebSearchTool 中接入 Serper/Tavily API。"}
                  ],
                  "note": "当前为桩实现，返回模拟数据"
                }
                """.formatted(query, query);
    }
}
