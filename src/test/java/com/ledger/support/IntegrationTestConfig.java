package com.ledger.support;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnectionFactory;

@TestConfiguration
public class IntegrationTestConfig {

  @Bean
  @Primary
  RedisConnectionFactory redisConnectionFactory() {
    return mock(RedisConnectionFactory.class);
  }
}
