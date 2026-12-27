package com.twiggy.genie;

import com.twiggy.genie.mcp.TwiggyMcpTools;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class TwiggyGenieApplication {
    public static void main(String[] args) {
        SpringApplication.run(TwiggyGenieApplication.class, args);
    }

    @Bean
    public ToolCallbackProvider twiggyToolProvider(TwiggyMcpTools mcpTools) {
        return MethodToolCallbackProvider.builder().toolObjects(mcpTools).build();
    }
}
