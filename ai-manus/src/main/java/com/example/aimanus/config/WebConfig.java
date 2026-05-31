package com.example.aimanus.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：CORS 跨域 + 定时任务开关。
 * <p>
 * 开发阶段前端（Vue3 localhost:5173）调用后端（localhost:8080）需要 CORS。
 * 生产环境应限制 allowedOrigins 为实际域名。
 */
@Configuration
@EnableScheduling  // 开启定时任务（WorkingMemoryStore 的定时清理需要）
public class WebConfig implements WebMvcConfigurer {

    @Value("${agent.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                // SSE 需要允许 Cache-Control 头
                .exposedHeaders("Cache-Control", "Content-Type");
    }
}
