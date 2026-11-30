package dev.reviewbot.worker.config;

import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.redis.RedissonClients;

@Configuration
class RedisConfig {

  @Bean(destroyMethod = "shutdown")
  RedissonClient redissonClient(WorkerProperties worker, ReviewbotProperties reviewbot) {
    return RedissonClients.failFast(worker.redisUrl(), reviewbot.timeouts().redis());
  }
}
