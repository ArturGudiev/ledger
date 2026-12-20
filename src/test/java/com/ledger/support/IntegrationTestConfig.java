package com.ledger.support;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration
public class IntegrationTestConfig {

  @Bean
  @ServiceConnection
  PostgreSQLContainer postgresContainer() {
    return new PostgreSQLContainer("postgres:16-alpine");
  }

  @Bean
  @Primary
  RedisConnectionFactory redisConnectionFactory() {
    return mock(RedisConnectionFactory.class);
  }
}
