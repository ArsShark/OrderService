package com.innowise.orderservice.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.innowise.orderservice.dto.response.OrderDetailsResponse;
import com.innowise.orderservice.service.Caller;
import com.innowise.orderservice.service.OrderFacade;
import com.innowise.orderservice.service.OrderFilter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * The cache of the user profiles on a real Redis and a real HTTP stub of the User Service: a miss
 * makes the HTTP call, a hit does not, and only a found profile is cached. The cache stands in
 * front of the circuit breaker, so a cached profile is served even when the breaker is open.
 */
class UserProfileCacheIntegrationTest extends AbstractIntegrationTest {

  private static final String KEY_OF_ANNA = "order-service:users::7";
  private static final Caller OWNER = new Caller(7L, false);

  @Autowired
  private OrderFacade facade;

  private long orderId;

  @BeforeEach
  void createAnOrderOfAnna() {
    orderId = insertOrder(7, "PENDING", "0.00");
  }

  @Test
  void aMissAsksTheUserServiceAndAHitDoesNot() {
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");

    OrderDetailsResponse first = facade.getById(orderId, OWNER);
    int afterTheMiss = UserServiceStub.requestsReceived();
    OrderDetailsResponse second = facade.getById(orderId, OWNER);

    assertAll(
      () -> assertEquals("Anna", first.user().name()),
      () -> assertEquals(1, afterTheMiss, "the miss makes the HTTP call"),
      () -> assertEquals(1, UserServiceStub.requestsReceived(),
        "the hit makes no second call"),
      () -> assertEquals(first.user(), second.user()),
      () -> assertTrue(second.userInfoAvailable()));
  }

  @Test
  void theEntryIsTypedJsonUnderThePrefixOfTheServiceWithATtl() {
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");
    facade.getById(orderId, OWNER);

    String cached = redisTemplate.opsForValue().get(KEY_OF_ANNA);
    Long ttl = redisTemplate.getExpire(KEY_OF_ANNA);

    assertAll(
      () -> assertNotNull(cached),
      () -> assertTrue(cached.contains("\"surname\":\"Petrova\"")),
      () -> assertFalse(cached.contains("@class")),
      () -> assertTrue(ttl > 0 && ttl <= 600,
        () -> String.format("the default TTL is 10 minutes: %s", ttl)));
  }

  @Test
  void nobodyWithThisIdIsNotCached() {
    // No stub: the stub server answers 404.
    OrderDetailsResponse first = facade.getById(orderId, OWNER);
    OrderDetailsResponse second = facade.getById(orderId, OWNER);

    assertAll(
      () -> assertNull(first.user()),
      () -> assertTrue(second.userInfoAvailable()),
      () -> assertEquals(2, UserServiceStub.requestsReceived(), "both reads asked"),
      () -> assertFalse(redisTemplate.hasKey(KEY_OF_ANNA)));
  }

  @Test
  void anUnavailableUserServiceIsNotCachedAndTheProfileIsCachedWhenItComesBack() {
    UserServiceStub.respondWithStatus(503);
    OrderDetailsResponse down = facade.getById(orderId, OWNER);
    int afterTheFailure = UserServiceStub.requestsReceived();
    boolean cachedAfterTheFailure = redisTemplate.hasKey(KEY_OF_ANNA);

    UserServiceStub.reset();
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");
    OrderDetailsResponse back = facade.getById(orderId, OWNER);

    assertAll(
      () -> assertFalse(down.userInfoAvailable()),
      () -> assertEquals(1, afterTheFailure),
      () -> assertFalse(cachedAfterTheFailure, "an unavailable answer is never cached"),
      () -> assertEquals("Anna", back.user().name()),
      () -> assertTrue(redisTemplate.hasKey(KEY_OF_ANNA)));
  }

  @Test
  void anOpenBreakerWithAnEmptyCacheAnswersWithoutTheUserAndWithoutAnyCall() {
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");
    userServiceCircuitBreaker.transitionToOpenState();

    OrderDetailsResponse details = facade.getById(orderId, OWNER);

    assertAll(
      () -> assertNull(details.user()),
      () -> assertFalse(details.userInfoAvailable()),
      () -> assertEquals(0, UserServiceStub.requestsReceived()),
      () -> assertFalse(redisTemplate.hasKey(KEY_OF_ANNA)));
  }

  @Test
  void anOpenBreakerStillServesAProfileThatIsCached() {
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");
    facade.getById(orderId, OWNER);
    UserServiceStub.reset();
    userServiceCircuitBreaker.transitionToOpenState();

    OrderDetailsResponse details = facade.getById(orderId, OWNER);

    assertAll(
      () -> assertEquals("Anna", details.user().name()),
      () -> assertTrue(details.userInfoAvailable()),
      () -> assertEquals(0, UserServiceStub.requestsReceived()),
      () -> assertEquals(CircuitBreaker.State.OPEN, userServiceCircuitBreaker.getState()));
  }

  @Test
  void aPageIsServedFromTheCacheOnceTheOwnersAreKnown() {
    insertOrder(8, "PENDING", "0.00");
    UserServiceStub.respondWithUser(OWNER_EMAIL, 7, "Anna", "Petrova");
    UserServiceStub.respondWithUser("boris@example.com", 8, "Boris", "Ivanov");
    OrderFilter any = new OrderFilter(null, null, null, null);
    PageRequest firstPage = PageRequest.of(0, 10, Sort.by("id"));

    facade.findAll(any, firstPage);
    int afterTheFirstPage = UserServiceStub.requestsReceived();
    Page<OrderDetailsResponse> second = facade.findAll(any, firstPage);

    assertAll(
      () -> assertEquals(2, afterTheFirstPage, "one call for every distinct owner"),
      () -> assertEquals(2, UserServiceStub.requestsReceived(), "the second page makes none"),
      () -> assertEquals("Boris", second.getContent().get(1).user().name()));
  }
}
