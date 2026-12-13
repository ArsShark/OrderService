package com.innowise.orderservice.service;

import com.innowise.orderservice.client.UserServiceClient;
import com.innowise.orderservice.config.CacheConfig;
import com.innowise.orderservice.dto.response.UserInfo;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * The profiles of the owners of orders: Redis first, the User Service behind the circuit
 * breaker when Redis has no entry.
 *
 * <p>This is a bean of its own on purpose: Spring's cache works through a proxy, and a call from
 * another method of the same class would skip it. The cache stands in FRONT of the breaker, so
 * a profile that is cached is served even when the breaker is open.
 *
 * <p>Only a profile that the User Service has found is cached. "Nobody has this id" (the
 * method returns {@code null}) and "the service did not answer" (the method throws) are never
 * cached: the first can change when the profile appears, the second says nothing about the
 * profile.
 */
@Component
public class UserProfileCache {

  private final UserServiceClient client;
  private final CircuitBreaker breaker;

  public UserProfileCache(UserServiceClient client,
    @Qualifier("userServiceCircuitBreaker") CircuitBreaker breaker) {
    this.client = client;
    this.breaker = breaker;
  }

  /**
   * Finds a profile in the cache or, if it is not there, in the User Service.
   *
   * @param userId the id of the owner
   * @return the profile, or {@code null} if nobody has this id
   * @throws io.github.resilience4j.circuitbreaker.CallNotPermittedException if the breaker is
   *     open and the profile is not cached
   * @throws com.innowise.orderservice.exception.UserServiceUnavailableException if the User
   *     Service gave no usable answer
   */
  @Cacheable(cacheNames = CacheConfig.USERS, key = "#userId", unless = "#result == null")
  public UserInfo find(Long userId) {
    return breaker.executeSupplier(() -> client.findById(userId)).orElse(null);
  }
}
