package com.innowise.orderservice.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.innowise.orderservice.client.UserServiceClient;
import com.innowise.orderservice.config.CircuitBreakerProperties;
import com.innowise.orderservice.config.ResilienceConfig;
import com.innowise.orderservice.dto.response.UserInfo;
import com.innowise.orderservice.exception.UserServiceUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests of {@link UserInfoResolver} with a mocked client and a real circuit breaker. The
 * breaker is small (window 4, at least 2 calls, 50 percent, two probes) and never leaves the open
 * state by itself (one hour): the tests switch its state with {@code transitionTo...State()}, so
 * no test waits for a clock.
 */
@ExtendWith(MockitoExtension.class)
class UserInfoResolverTest {

  private static final UserInfo ANNA = new UserInfo(7L, "Anna", "Petrova", "anna@example.com");

  @Mock
  private UserServiceClient client;

  private CircuitBreaker breaker;
  private UserInfoResolver resolver;

  @BeforeEach
  void createResolver() {
    breaker = new ResilienceConfig().userServiceCircuitBreaker(
      new CircuitBreakerProperties(4, 2, 50, Duration.ofHours(1), 2));
    resolver = new UserInfoResolver(new UserProfileCache(client, breaker));
  }

  @Test
  void aFoundProfileANobodyAndAFailureAreThreeDifferentResults() {
    when(client.findById(7L)).thenReturn(Optional.of(ANNA));
    when(client.findById(9L)).thenReturn(Optional.empty());
    when(client.findById(13L)).thenThrow(new UserServiceUnavailableException());

    assertAll(
      () -> assertEquals(UserLookup.found(ANNA), resolver.lookup(7L)),
      () -> assertEquals(UserLookup.notFound(), resolver.lookup(9L)),
      () -> assertEquals(UserLookup.unavailable(), resolver.lookup(13L)),
      () -> assertTrue(UserLookup.notFound().available()),
      () -> assertEquals(false, UserLookup.unavailable().available()));
  }

  @Test
  void anUnknownIdIsNeverCountedAsAFailure() {
    when(client.findById(9L)).thenReturn(Optional.empty());

    for (int i = 0; i < 10; i++) {
      resolver.lookup(9L);
    }

    assertAll(
      () -> assertEquals(CircuitBreaker.State.CLOSED, breaker.getState()),
      () -> assertEquals(0, breaker.getMetrics().getNumberOfFailedCalls()));
  }

  @Test
  void failuresOpenTheBreakerAndThenTheClientIsNotCalledAnyMore() {
    when(client.findById(13L)).thenThrow(new UserServiceUnavailableException());

    UserLookup first = resolver.lookup(13L);
    UserLookup second = resolver.lookup(13L);
    UserLookup third = resolver.lookup(13L);

    assertAll(
      () -> assertEquals(CircuitBreaker.State.OPEN, breaker.getState()),
      () -> assertEquals(UserLookup.unavailable(), first),
      () -> assertEquals(UserLookup.unavailable(), second),
      () -> assertEquals(UserLookup.unavailable(), third),
      // The third call was refused by the breaker, without a call to the client.
      () -> verify(client, times(2)).findById(13L));
  }

  @Test
  void anOpenBreakerAnswersEveryOwnerOfAListWithoutAnyCall() {
    breaker.transitionToOpenState();

    Map<Long, UserLookup> results = resolver.lookup(List.of(1L, 2L));

    assertAll(
      () -> assertEquals(Map.of(1L, UserLookup.unavailable(),
        2L, UserLookup.unavailable()), results),
      () -> verifyNoInteractions(client));
  }

  @Test
  void goodProbesInTheHalfOpenStateCloseTheBreakerAgain() {
    when(client.findById(7L)).thenReturn(Optional.of(ANNA));
    breaker.transitionToOpenState();
    breaker.transitionToHalfOpenState();

    resolver.lookup(7L);
    resolver.lookup(7L);

    assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
  }

  @Test
  void failedProbesInTheHalfOpenStateOpenTheBreakerAgain() {
    when(client.findById(13L)).thenThrow(new UserServiceUnavailableException());
    breaker.transitionToOpenState();
    breaker.transitionToHalfOpenState();

    resolver.lookup(13L);
    resolver.lookup(13L);

    assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
  }

  @Test
  void theFirstFailureOfAListStopsTheRestOfTheList() {
    when(client.findById(1L)).thenThrow(new UserServiceUnavailableException());

    Map<Long, UserLookup> results =
      resolver.lookup(List.of(1L, 2L, 3L));

    assertAll(
      () -> assertEquals(3, results.size()),
      () -> assertTrue(results.values().stream().noneMatch(UserLookup::available)),
      () -> verify(client).findById(1L),
      () -> verifyNoMoreInteractions(client));
  }

  @Test
  void everyDistinctOwnerIsAskedOnceInTheOrderOfFirstAppearance() {
    when(client.findById(1L)).thenReturn(Optional.of(ANNA));
    when(client.findById(2L)).thenReturn(Optional.empty());

    Map<Long, UserLookup> results =
      resolver.lookup(List.of(1L, 1L, 2L));

    assertAll(
      () -> assertEquals(List.of(1L, 2L),
        List.copyOf(results.keySet())),
      () -> verify(client, times(1)).findById(1L),
      () -> verify(client, times(1)).findById(2L));
  }

  @Test
  void anEmptyListCostsNothing() {
    assertAll(
      () -> assertTrue(resolver.lookup(List.of()).isEmpty()),
      () -> verifyNoInteractions(client));
  }

  @Test
  void aBugOfTheClientIsNotHiddenAsAMissingUser() {
    when(client.findById(1L)).thenThrow(new IllegalStateException("bug"));

    assertThrows(IllegalStateException.class, () -> resolver.lookup(1L));
  }
}
