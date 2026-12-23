package com.example.aeron.spring.autoconfigure;

import com.example.aeron.spring.autoconfigure.framework.TokenVerifyInterceptor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "trading.access", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AccessAutoConfiguration.Keys.class)
public class AccessAutoConfiguration {
    @ConfigurationProperties("trading.access")
    public record Keys(String adminToken, String orderToken) {
        public Keys {
            if (adminToken == null || adminToken.isBlank() || adminToken.length() < 32 ||
                (orderToken != null && (orderToken.isBlank() || orderToken.length() < 32 ||
                    orderToken.equals(adminToken))))
                throw new IllegalArgumentException("Require distinct tokens with at least 32 characters");
        }

        @Override public String toString() { return "Keys[redacted]"; }
    }

    @Bean
    public WebMvcConfigurer tokenVerification(Keys keys) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new TokenVerifyInterceptor(keys.adminToken(), keys.orderToken()));
            }
        };
    }
}
