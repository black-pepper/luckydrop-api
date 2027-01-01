package com.luckydrop.api.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Random;
import java.util.random.RandomGenerator;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(VersusChatProperties.class)
class VersusConfig {
    @Bean
    ThreadPoolTaskExecutor versusEventExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("versus-events-");
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(256);
        return executor;
    }

    @Bean
    RandomGenerator versusRandom() {
        return new Random();
    }
}
