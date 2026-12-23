package com.example.aeron.spring.gateway;

import com.example.aeron.spring.autoconfigure.framework.ApiExceptionAdvice;
import com.example.aeron.spring.autoconfigure.framework.AccessLogFilter;
import org.springframework.context.annotation.Import;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.server.context.WebServerPortFileWriter;
import org.springframework.context.annotation.Bean;

@Import({ApiExceptionAdvice.class, AccessLogFilter.class})
@SpringBootApplication
public class GatewayApplication {
    @Bean
    @ConditionalOnProperty(name = "portfile")
    WebServerPortFileWriter portFileWriter() {
        return new WebServerPortFileWriter();
    }

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
