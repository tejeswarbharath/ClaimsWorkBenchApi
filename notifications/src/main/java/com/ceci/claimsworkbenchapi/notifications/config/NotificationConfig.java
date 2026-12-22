package com.ceci.claimsworkbenchapi.notifications.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
public class NotificationConfig {

    @Bean
    @ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
    public NewTopic claimNotificationsTopic(NotificationProperties properties) {
        return TopicBuilder.name(properties.kafka().topic())
                .partitions(1)
                .replicas(1)
                .build();
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "app.notifications.outbox.relay-enabled", havingValue = "true")
    static class OutboxSchedulingConfig {
    }
}
