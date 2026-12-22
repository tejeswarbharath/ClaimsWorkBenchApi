package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.common.cache.CacheConfig;
import com.ceci.claimsworkbenchapi.common.cache.CacheNames;
import com.ceci.claimsworkbenchapi.common.cache.CacheProperties;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration;
import io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyConfigPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    CircuitBreakerAutoConfiguration.class,
                    BulkheadAutoConfiguration.class
            ))
            .withUserConfiguration(StoragePropertiesConfig.class);

    @Test
    void shouldBindBaseHikariTomcatVirtualThreadsTimeoutsAndResilience4jDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            var env = context.getEnvironment();

            assertThat(env.getProperty("spring.threads.virtual.enabled", Boolean.class)).isTrue();
            assertThat(env.getProperty("server.tomcat.max-connections", Integer.class)).isEqualTo(8192);
            assertThat(env.getProperty("server.tomcat.accept-count", Integer.class)).isEqualTo(500);
            assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(30);
            assertThat(env.getProperty("spring.datasource.hikari.minimum-idle", Integer.class)).isEqualTo(5);
            assertThat(env.getProperty("spring.datasource.hikari.connection-timeout", Long.class)).isEqualTo(10000L);
            assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isEqualTo(15000L);

            assertThat(env.getProperty("spring.mail.properties.mail.smtp.connectiontimeout", Integer.class)).isEqualTo(5000);
            assertThat(env.getProperty("spring.mail.properties.mail.smtp.timeout", Integer.class)).isEqualTo(5000);
            assertThat(env.getProperty("spring.mail.properties.mail.smtp.writetimeout", Integer.class)).isEqualTo(5000);

            DocumentStorageProperties storageProps = context.getBean(DocumentStorageProperties.class);
            assertThat(storageProps.gcsConnectTimeoutMs()).isEqualTo(3000L);
            assertThat(storageProps.gcsReadTimeoutMs()).isEqualTo(15000L);

            CircuitBreakerRegistry cbRegistry = context.getBean(CircuitBreakerRegistry.class);
            CircuitBreaker docCb = cbRegistry.circuitBreaker("documentStorage");
            CircuitBreaker emailCb = cbRegistry.circuitBreaker("emailDispatch");
            assertThat(docCb.getCircuitBreakerConfig().getSlidingWindowSize()).isEqualTo(10);
            assertThat(docCb.getCircuitBreakerConfig().getMinimumNumberOfCalls()).isEqualTo(5);
            assertThat(emailCb.getCircuitBreakerConfig().getMinimumNumberOfCalls()).isEqualTo(5);

            BulkheadRegistry bhRegistry = context.getBean(BulkheadRegistry.class);
            Bulkhead docBh = bhRegistry.bulkhead("documentStorage");
            Bulkhead emailBh = bhRegistry.bulkhead("emailDispatch");
            assertThat(docBh.getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(16);
            assertThat(emailBh.getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(10);

            CacheProperties cacheProps = context.getBean(CacheProperties.class);
            assertThat(cacheProps.isEnabled()).isTrue();
            assertThat(cacheProps.claimsDetail().maximumSize()).isEqualTo(5000L);
            assertThat(cacheProps.claimsSummary().maximumSize()).isEqualTo(2000L);

            CacheManager cacheManager = context.getBean(CacheManager.class);
            assertThat(cacheManager.getCacheNames()).containsExactlyInAnyOrderElementsOf(CacheNames.ALL);
            assertThat(cacheManager.getCache(CacheNames.CLAIMS_DETAIL)).isInstanceOf(CaffeineCache.class);
        });
    }

    @Test
    void shouldBindLocalAndTestHikariAndResilience4jProfiles() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var env = context.getEnvironment();

                    assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(15);
                    assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isEqualTo(10000L);

                    BulkheadRegistry bhRegistry = context.getBean(BulkheadRegistry.class);
                    assertThat(bhRegistry.bulkhead("documentStorage").getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(8);
                    assertThat(bhRegistry.bulkhead("emailDispatch").getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(6);
                });

        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var env = context.getEnvironment();

                    assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
                    assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isZero();

                    DocumentStorageProperties storageProps = context.getBean(DocumentStorageProperties.class);
                    assertThat(storageProps.gcsConnectTimeoutMs()).isEqualTo(1000L);
                    assertThat(storageProps.gcsReadTimeoutMs()).isEqualTo(2000L);

                    CircuitBreakerRegistry cbRegistry = context.getBean(CircuitBreakerRegistry.class);
                    assertThat(cbRegistry.circuitBreaker("documentStorage").getCircuitBreakerConfig().getMinimumNumberOfCalls())
                            .isEqualTo(3);

                    BulkheadRegistry bhRegistry = context.getBean(BulkheadRegistry.class);
                    assertThat(bhRegistry.bulkhead("documentStorage").getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(4);
                    assertThat(bhRegistry.bulkhead("emailDispatch").getBulkheadConfig().getMaxConcurrentCalls()).isEqualTo(4);
                });
    }

    @Configuration
    @EnableConfigurationProperties(DocumentStorageProperties.class)
    @Import(CacheConfig.class)
    static class StoragePropertiesConfig {
    }
}
