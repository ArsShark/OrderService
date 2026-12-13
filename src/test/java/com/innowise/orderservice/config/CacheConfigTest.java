package com.innowise.orderservice.config;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.innowise.orderservice.dto.response.UserInfo;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;

/** Tests of {@link CacheConfig}: the serializer and the configuration of the users cache. */
class CacheConfigTest {

  private static final UserInfo ANNA =
    new UserInfo(7L, "Anna", "Petrova", "anna@example.com");

  @Test
  void usersSerializerRestoresTheProfile() {
    JacksonJsonRedisSerializer<UserInfo> serializer = CacheConfig.usersSerializer();

    byte[] bytes = serializer.serialize(ANNA);
    UserInfo restored = serializer.deserialize(bytes);
    String json = new String(bytes, StandardCharsets.UTF_8);

    assertAll(
      () -> assertEquals(ANNA, restored),
      () -> assertTrue(json.contains("\"surname\":\"Petrova\"")),
      () -> assertFalse(json.contains("@class")));
  }

  /** The User Service may add fields to its answer; a cached value must still be readable. */
  @Test
  void usersSerializerIgnoresFieldsThatTheProfileDoesNotKnow() {
    JacksonJsonRedisSerializer<UserInfo> serializer = CacheConfig.usersSerializer();
    byte[] json = """
      {"id":7,"name":"Anna","surname":"Petrova","email":"anna@example.com","active":true}
      """.getBytes(StandardCharsets.UTF_8);

    assertEquals(ANNA, serializer.deserialize(json));
  }

  @Test
  void usersCacheConfigurationUsesTtlPrefixAndRejectsNullValues() {
    RedisCacheConfiguration configuration =
      CacheConfig.usersCacheConfiguration(Duration.ofMinutes(10));

    assertAll(
      () -> assertEquals(Duration.ofMinutes(10),
        configuration.getTtlFunction().getTimeToLive(7L, null)),
      () -> assertEquals("order-service:users::",
        configuration.getKeyPrefixFor(CacheConfig.USERS)),
      () -> assertFalse(configuration.getAllowCacheNullValues()));
  }

  @Test
  void usersCacheConfigurationRejectsNonPositiveTtl() {
    assertAll(
      () -> assertThrows(IllegalArgumentException.class,
        () -> CacheConfig.usersCacheConfiguration(Duration.ZERO)),
      () -> assertThrows(IllegalArgumentException.class,
        () -> CacheConfig.usersCacheConfiguration(Duration.ofSeconds(-1))));
  }
}
