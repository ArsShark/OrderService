package com.innowise.orderservice.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;

/**
 * Logs cache failures and lets the request continue without the cache.
 *
 * <p>The cache is an optimization and the User Service stays the source of truth, so a failed
 * read, write or eviction must not fail the request: the lookup simply goes to the User Service.
 * Only the exception class is logged, never its message or the cached value: messages of
 * serialization errors may contain an email.
 */
public class FailOpenCacheErrorHandler implements CacheErrorHandler {

  private static final Logger LOGGER = LoggerFactory.getLogger(FailOpenCacheErrorHandler.class);

  @Override
  public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
    log("read", exception, cache, key);
  }

  @Override
  public void handleCachePutError(RuntimeException exception, Cache cache, Object key,
                                  Object value) {
    log("write", exception, cache, key);
  }

  @Override
  public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
    log("eviction", exception, cache, key);
  }

  @Override
  public void handleCacheClearError(RuntimeException exception, Cache cache) {
    LOGGER.warn("Cache '{}' clear failed: {}", cache.getName(),
      exception.getClass().getSimpleName());
  }

  private void log(String operation, RuntimeException exception, Cache cache, Object key) {
    LOGGER.warn("Cache '{}' {} failed for key {}: {}", cache.getName(), operation, key,
      exception.getClass().getSimpleName());
  }
}
